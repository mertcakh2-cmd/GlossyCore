package dev.glossy.core;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Copies the Java libraries from the APK into the runtime folder on every launch (always up to date). */
final class Jars {
    private static final String[] LWJGL = {"glossy-lwjgl.jar", "lwjgl.jar", "lwjgl_util.jar"};
    private static final String HELLO = "hello.jar";

    private Jars() { }

    private static void copy(Context c, String name, File dest) throws IOException {
        try (InputStream in = c.getAssets().open(name); OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        }
    }

    /** Returns {classpath of our LWJGL layer, path of the test jar}. Our jar comes first so it overrides the real LWJGL classes. */
    static String[] refresh(Context c, File home) throws IOException {
        File d = new File(home, "jars");
        d.mkdirs();
        StringBuilder cp = new StringBuilder();
        for (String n : LWJGL) {
            File f = new File(d, n);
            copy(c, n, f);
            if (cp.length() > 0) cp.append(':');
            cp.append(f.getPath());
        }
        File hello = new File(d, HELLO);
        copy(c, HELLO, hello);
        return new String[]{cp.toString(), hello.getPath()};
    }
}
