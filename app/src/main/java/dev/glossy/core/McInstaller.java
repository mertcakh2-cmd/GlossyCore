package dev.glossy.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/** Downloads Minecraft 1.12.2 (client jar, libraries without LWJGL, assets without sound files) from Mojang's servers. */
final class McInstaller {
    interface Log { void log(String s); }

    static final String VERSION = "1.12.2";
    static final String MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

    final File root;

    McInstaller(File home) { root = new File(home, "minecraft"); }

    File game() { return new File(root, "game"); }

    boolean ready() {
        return new File(root, "launch.json").exists() && new File(root, "versions/" + VERSION + "/" + VERSION + ".jar").exists();
    }

    static String readFile(File f) throws IOException {
        try (InputStream in = new FileInputStream(f); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString("UTF-8");
        }
    }

    static void writeFile(File f, String s) throws IOException {
        if (f.getParentFile() != null) f.getParentFile().mkdirs();
        try (OutputStream out = new FileOutputStream(f)) { out.write(s.getBytes("UTF-8")); }
    }

    static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "GlossyCore/0.5");
        if (c.getResponseCode() >= 400) throw new IOException("HTTP " + c.getResponseCode() + " for " + url);
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString("UTF-8");
        }
    }

    static void download(String url, File dest) throws IOException {
        if (dest.getParentFile() != null) dest.getParentFile().mkdirs();
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setRequestProperty("User-Agent", "GlossyCore/0.5");
                if (c.getResponseCode() >= 400) throw new IOException("HTTP " + c.getResponseCode() + " for " + url);
                File tmp = new File(dest.getPath() + ".part");
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                    byte[] b = new byte[1 << 15];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                }
                if (dest.exists()) dest.delete();
                if (!tmp.renameTo(dest)) throw new IOException("cannot rename " + tmp);
                return;
            } catch (IOException e) {
                last = e;
                try { Thread.sleep(500L * (attempt + 1)); } catch (InterruptedException ignored) { }
            }
        }
        throw last;
    }

    static boolean allowed(JSONArray rules) {
        if (rules == null) return true;
        boolean ok = false;
        for (int i = 0; i < rules.length(); i++) {
            JSONObject r = rules.optJSONObject(i);
            if (r == null) continue;
            boolean allow = "allow".equals(r.optString("action"));
            JSONObject os = r.optJSONObject("os");
            boolean applies = r.optJSONObject("features") == null && (os == null || "linux".equals(os.optString("name")));
            if (applies) ok = allow;
        }
        return ok;
    }

    private void parallel(List<String[]> items, final Log log, final String what) throws Exception {
        if (items.isEmpty()) return;
        ExecutorService ex = Executors.newFixedThreadPool(12);
        final AtomicInteger done = new AtomicInteger();
        final int total = items.size();
        List<Future<Void>> fs = new ArrayList<Future<Void>>();
        for (final String[] it : items) {
            fs.add(ex.submit(new Callable<Void>() {
                @Override public Void call() throws Exception {
                    download(it[0], new File(it[1]));
                    int d = done.incrementAndGet();
                    if (d % 40 == 0 || d == total) log.log(what + " " + d + "/" + total);
                    return null;
                }
            }));
        }
        try {
            for (Future<Void> f : fs) f.get();
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IOException(String.valueOf(e.getCause()));
        } finally {
            ex.shutdownNow();
        }
    }

    void install(Log log) throws Exception {
        long t0 = System.currentTimeMillis();
        root.mkdirs();
        log.log("Reading version list…");
        JSONArray vs = new JSONObject(get(MANIFEST)).getJSONArray("versions");
        String url = null;
        for (int i = 0; i < vs.length(); i++) {
            JSONObject o = vs.getJSONObject(i);
            if (VERSION.equals(o.getString("id"))) url = o.getString("url");
        }
        if (url == null) throw new IOException("Minecraft " + VERSION + " not found in the manifest");
        File vdir = new File(root, "versions/" + VERSION);
        File vjson = new File(vdir, VERSION + ".json");
        download(url, vjson);
        JSONObject v = new JSONObject(readFile(vjson));

        JSONObject client = v.getJSONObject("downloads").getJSONObject("client");
        File jar = new File(vdir, VERSION + ".jar");
        if (!jar.exists() || jar.length() != client.optLong("size", -1)) {
            log.log("Downloading the game (" + client.optLong("size", 0) / 1048576 + " MB)…");
            download(client.getString("url"), jar);
        }

        JSONArray libs = v.getJSONArray("libraries");
        List<String> cp = new ArrayList<String>();
        List<String[]> todo = new ArrayList<String[]>();
        int skipped = 0;
        for (int i = 0; i < libs.length(); i++) {
            JSONObject l = libs.getJSONObject(i);
            if (!allowed(l.optJSONArray("rules"))) continue;
            String name = l.getString("name");
            if (name.startsWith("org.lwjgl.lwjgl:") || name.startsWith("org.lwjgl:")) { skipped++; continue; }
            JSONObject dl = l.optJSONObject("downloads");
            JSONObject art = dl == null ? null : dl.optJSONObject("artifact");
            if (art == null) continue;
            File f = new File(root, "libraries/" + art.getString("path"));
            cp.add(f.getPath());
            String aurl = art.optString("url", "");
            if (!aurl.isEmpty() && (!f.exists() || f.length() != art.optLong("size", -1))) todo.add(new String[]{aurl, f.getPath()});
        }
        log.log("Libraries: " + cp.size() + " (LWJGL replaced by Glossy: " + skipped + " skipped), " + todo.size() + " to download");
        parallel(todo, log, "libraries");
        cp.add(jar.getPath());

        JSONObject ai = v.getJSONObject("assetIndex");
        String aid = ai.getString("id");
        File aidx = new File(root, "assets/indexes/" + aid + ".json");
        if (!aidx.exists()) download(ai.getString("url"), aidx);
        JSONObject objs = new JSONObject(readFile(aidx)).getJSONObject("objects");
        List<String[]> assets = new ArrayList<String[]>();
        int sounds = 0;
        Iterator<String> it = objs.keys();
        while (it.hasNext()) {
            String name = it.next();
            if (name.startsWith("minecraft/sounds/")) { sounds++; continue; }
            String hash = objs.getJSONObject(name).getString("hash");
            File f = new File(root, "assets/objects/" + hash.substring(0, 2) + "/" + hash);
            if (!f.exists()) assets.add(new String[]{"https://resources.download.minecraft.net/" + hash.substring(0, 2) + "/" + hash, f.getPath()});
        }
        log.log("Assets: " + assets.size() + " to download (" + sounds + " sound files skipped - sound is not bridged yet)");
        parallel(assets, log, "assets");

        JSONObject out = new JSONObject();
        out.put("mainClass", v.getString("mainClass"));
        out.put("minecraftArguments", v.optString("minecraftArguments", ""));
        out.put("assetIndex", aid);
        out.put("classpath", new JSONArray(cp));
        writeFile(new File(root, "launch.json"), out.toString());
        game().mkdirs();
        log.log("Minecraft " + VERSION + " ready in " + (System.currentTimeMillis() - t0) / 1000 + " s");
    }

    /** Returns {classpath, main class (JNI form), program arguments joined by newlines}. */
    String[] spec(String username, int w, int h) throws Exception {
        JSONObject l = new JSONObject(readFile(new File(root, "launch.json")));
        JSONArray cpa = l.getJSONArray("classpath");
        StringBuilder cp = new StringBuilder();
        for (int i = 0; i < cpa.length(); i++) {
            if (cp.length() > 0) cp.append(':');
            cp.append(cpa.getString(i));
        }
        String uuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes("UTF-8")).toString().replace("-", "");
        game().mkdirs();
        String t = l.getString("minecraftArguments");
        t = t.replace("${auth_player_name}", username)
                .replace("${version_name}", VERSION)
                .replace("${game_directory}", game().getPath())
                .replace("${assets_root}", new File(root, "assets").getPath())
                .replace("${assets_index_name}", l.getString("assetIndex"))
                .replace("${auth_uuid}", uuid)
                .replace("${auth_access_token}", "0")
                .replace("${user_type}", "legacy")
                .replace("${version_type}", "release")
                .replace("${user_properties}", "{}");
        StringBuilder args = new StringBuilder();
        for (String s : t.trim().split("\\s+")) {
            if (s.isEmpty()) continue;
            if (args.length() > 0) args.append('\n');
            args.append(s);
        }
        args.append("\n--width\n").append(w).append("\n--height\n").append(h);
        return new String[]{cp.toString(), l.getString("mainClass").replace('.', '/'), args.toString()};
    }
}
