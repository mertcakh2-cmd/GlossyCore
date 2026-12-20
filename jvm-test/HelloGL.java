import dev.glossy.GlossyNative;
public class HelloGL {
    static final int COLOR_BUFFER = 0x4000, DEPTH_BUFFER = 0x0100, DEPTH_TEST = 0x0B71;
    static final int QUADS = 7, MODELVIEW = 0x1700, PROJECTION = 0x1701, COMPILE = 0x1300;

    static void quad(float r, float g, float b, float... v) {
        GlossyNative.color3(r, g, b);
        for (int i = 0; i < 12; i += 3) GlossyNative.vertex3(v[i], v[i + 1], v[i + 2]);
    }

    static void cube() {
        GlossyNative.begin(QUADS);
        quad(1f, .3f, .3f, -1, -1, 1, 1, -1, 1, 1, 1, 1, -1, 1, 1);
        quad(.3f, 1f, .3f, -1, -1, -1, -1, 1, -1, 1, 1, -1, 1, -1, -1);
        quad(.3f, .3f, 1f, -1, 1, -1, -1, 1, 1, 1, 1, 1, 1, 1, -1);
        quad(1f, 1f, .3f, -1, -1, -1, 1, -1, -1, 1, -1, 1, -1, -1, 1);
        quad(1f, .3f, 1f, 1, -1, -1, 1, 1, -1, 1, 1, 1, 1, -1, 1);
        quad(.3f, 1f, 1f, -1, -1, -1, -1, -1, 1, -1, 1, 1, -1, 1, -1);
        GlossyNative.end();
    }

    public static void main(String[] args) {
        GlossyNative.log("Java " + System.getProperty("java.version") + " is running INSIDE the app");
        if (!GlossyNative.open()) {
            GlossyNative.log("open() failed: " + GlossyNative.lastError());
            return;
        }
        GlossyNative.log("GL (from Java): " + GlossyNative.glString(0x1F02));
        int list = GlossyNative.genLists(1);
        GlossyNative.newList(list, COMPILE);
        cube();
        GlossyNative.endList();
        GlossyNative.log("Drag with your finger to rotate the cube");

        float rx = 25f, ry = 35f;
        boolean drag = false;
        int dragId = -1, lx = 0, ly = 0;
        int[] ev = new int[4];
        long t0 = System.nanoTime();
        int frames = 0;
        long total = 0;

        while (GlossyNative.running()) {
            while (GlossyNative.poll(ev)) {
                if (ev[0] == 0 && !drag) { drag = true; dragId = ev[1]; lx = ev[2]; ly = ev[3]; }
                else if (ev[0] == 2 && drag && ev[1] == dragId) {
                    ry += (ev[2] - lx) * 0.4f;
                    rx += (ev[3] - ly) * 0.4f;
                    lx = ev[2];
                    ly = ev[3];
                } else if ((ev[0] == 1 || ev[0] == 3) && drag && ev[1] == dragId) drag = false;
            }
            if (!drag) ry += 0.8f;

            int w = GlossyNative.width();
            int h = Math.max(1, GlossyNative.height());
            float asp = (float) w / h;
            GlossyNative.viewport(0, 0, w, h);
            GlossyNative.clearColor(0.04f, 0.10f, 0.17f, 1f);
            GlossyNative.clear(COLOR_BUFFER | DEPTH_BUFFER);
            GlossyNative.enable(DEPTH_TEST);
            GlossyNative.matrixMode(PROJECTION);
            GlossyNative.loadIdentity();
            GlossyNative.frustum(-asp * 0.1, asp * 0.1, -0.1, 0.1, 0.1, 100.0);
            GlossyNative.matrixMode(MODELVIEW);
            GlossyNative.loadIdentity();
            GlossyNative.translate(0f, 0f, -5f);
            GlossyNative.rotate(rx, 1f, 0f, 0f);
            GlossyNative.rotate(ry, 0f, 1f, 0f);
            GlossyNative.callList(list);
            GlossyNative.swap();

            frames++;
            total++;
            long now = System.nanoTime();
            if (now - t0 >= 500000000L) {
                GlossyNative.fps(frames * 1e9f / (now - t0));
                frames = 0;
                t0 = now;
            }
        }
        GlossyNative.close();
        GlossyNative.log("window closed after " + total + " frames");
    }
}
