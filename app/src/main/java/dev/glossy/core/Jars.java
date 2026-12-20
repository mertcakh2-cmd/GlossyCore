package dev.glossy.core;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Copies the Java libraries from the APK into the runtime folder on every launch (always up to date). */
final class Jars {
    static final String[] NAMES = {"glossy-lwjgl.jar", "lwjgl.jar", "lwjgl_util.jar", "hello.jar"};

    private Jars() { }

    static String refresh(Context c, File home) throws IOException {
        File d = new File(home, "jars");
        d.mkdirs();
        StringBuilder cp = new StringBuilder();
        for (String n : NAMES) {
            File f = new File(d, n);
            try (InputStream in = c.getAssets().open(n); OutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[1 << 16];
                int r;
                while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            }
            if (cp.length() > 0) cp.append(':');
            cp.append(f.getPath());
        }
        return cp.toString();
    }
}
