package dev.glossy.core;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Installs the bundled Android OpenJDK and runs Java with it. */
final class JavaRuntime {
    interface Log { void log(String s); }

    private static final String MARKER = ".installed-1";

    final Context ctx;
    final File home, usr, tmp;

    JavaRuntime(Context c) {
        ctx = c;
        home = new File(c.getFilesDir(), "glossy");
        usr = new File(home, "usr");
        tmp = new File(home, "tmp");
    }

    File jdk() {
        File[] l = new File(usr, "lib/jvm").listFiles();
        if (l != null) for (File f : l) if (f.isDirectory() && f.getName().startsWith("java-")) return f;
        return null;
    }

    boolean installed() { return new File(home, MARKER).exists() && jdk() != null; }

    private static void deleteRec(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File c : k) deleteRec(c);
        f.delete();
    }

    private void copyAsset(String name, File dest) throws IOException {
        try (InputStream in = ctx.getAssets().open(name); OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        }
    }

    void install(Log log) throws IOException {
        long t0 = System.currentTimeMillis();
        log.log("Installing runtime (first time only, about a minute)…");
        deleteRec(home);
        home.mkdirs();
        tmp.mkdirs();
        String base = home.getCanonicalPath() + "/";
        int n = 0;
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(ctx.getAssets().open("runtime.zip"), 1 << 16))) {
            ZipEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = zin.getNextEntry()) != null) {
                File out = new File(home, e.getName());
                if (!out.getCanonicalPath().startsWith(base)) continue;
                if (e.isDirectory()) { out.mkdirs(); continue; }
                if (out.getParentFile() != null) out.getParentFile().mkdirs();
                try (OutputStream os = new FileOutputStream(out)) {
                    int r;
                    while ((r = zin.read(buf)) > 0) os.write(buf, 0, r);
                }
                out.setReadable(true, false);
                out.setExecutable(true, false);
                if (++n % 500 == 0) log.log("  " + n + " files…");
            }
        }
        copyAsset("hello.jar", new File(home, "hello.jar"));
        new File(home, MARKER).createNewFile();
        log.log("Runtime installed: " + n + " files in " + (System.currentTimeMillis() - t0) / 1000 + " s");
        File j = jdk();
        log.log("Java home: " + (j == null ? "NOT FOUND" : j.getPath()));
    }

    /** Test A: run Java as a separate process. */
    String runProcess(List<String> args) throws Exception {
        File jdk = jdk();
        if (jdk == null) return "runtime not installed\n";
        List<String> cmd = new ArrayList<>();
        cmd.add(new File(jdk, "bin/java").getPath());
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        Map<String, String> env = pb.environment();
        env.put("LD_LIBRARY_PATH", usr + "/lib:" + jdk + "/lib:" + jdk + "/lib/server");
        env.put("JAVA_HOME", jdk.getPath());
        env.put("HOME", home.getPath());
        env.put("TMPDIR", tmp.getPath());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); sb.append("[timeout]\n"); }
        else sb.append("[exit code ").append(p.exitValue()).append("]\n");
        return sb.toString();
    }

    /** Test B: create the JVM inside this app process. */
    String runInProcess() throws Exception {
        File jdk = jdk();
        if (jdk == null) return "runtime not installed\n";
        File marker = new File(home, "inproc.marker");
        marker.createNewFile();
        Native.jvmUsed = true;
        String r = Native.run(home.getPath(), new File(home, "load_order.txt").getPath(), jdk.getPath(),
                new File(home, "hello.jar").getPath(), "HelloGlossy",
                new File(home, "inproc.log").getPath(), tmp.getPath(), new File(home, "inproc.out").getPath(), 256, "", "");
        marker.delete();
        return r;
    }

    static String tail(File f, int lines) {
        if (!f.exists()) return "(missing: " + f.getName() + ")\n";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f)))) {
            List<String> all = new ArrayList<>();
            String l;
            while ((l = r.readLine()) != null) all.add(l);
            StringBuilder sb = new StringBuilder();
            for (int i = Math.max(0, all.size() - lines); i < all.size(); i++) sb.append(all.get(i)).append('\n');
            return sb.toString();
        } catch (IOException e) { return "(unreadable: " + e.getMessage() + ")\n"; }
    }
}
