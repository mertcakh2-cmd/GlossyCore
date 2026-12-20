import dev.glossy.GlossyNative;
import org.lwjgl.BufferUtils;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.PixelFormat;
import org.lwjgl.util.glu.GLU;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/** Uses LWJGL 2 exactly like Minecraft does: Display, GL11/GL15, BufferUtils, GLU, Mouse. */
public class Lwjgl2Test {
    static void log(String s) { GlossyNative.log(s); }

    static void check(String what) {
        int e = GL11.glGetError();
        log((e == 0 ? "ok    " : "FAIL  ") + what + (e == 0 ? "" : "  glError=0x" + Integer.toHexString(e)));
    }

    static void quad(float... v) {
        GL11.glTexCoord2f(0, 0); GL11.glVertex3f(v[0], v[1], v[2]);
        GL11.glTexCoord2f(1, 0); GL11.glVertex3f(v[3], v[4], v[5]);
        GL11.glTexCoord2f(1, 1); GL11.glVertex3f(v[6], v[7], v[8]);
        GL11.glTexCoord2f(0, 1); GL11.glVertex3f(v[9], v[10], v[11]);
    }

    static void cube() {
        GL11.glBegin(GL11.GL_QUADS);
        quad(-1, -1, 1, 1, -1, 1, 1, 1, 1, -1, 1, 1);
        quad(-1, -1, -1, -1, 1, -1, 1, 1, -1, 1, -1, -1);
        quad(-1, 1, -1, -1, 1, 1, 1, 1, 1, 1, 1, -1);
        quad(-1, -1, -1, 1, -1, -1, 1, -1, 1, -1, -1, 1);
        quad(1, -1, -1, 1, 1, -1, 1, 1, 1, 1, -1, 1);
        quad(-1, -1, -1, -1, -1, 1, -1, 1, 1, -1, 1, -1);
        GL11.glEnd();
    }

    public static void main(String[] args) throws Exception {
        log("LWJGL2-style test, Java " + System.getProperty("java.version"));
        Display.setDisplayMode(new DisplayMode(1280, 720));
        Display.setTitle("Glossy LWJGL2 test");
        Display.create(new PixelFormat().withDepthBits(24));
        ContextCapabilities cc = GLContext.getCapabilities();
        log("caps: GL15=" + cc.OpenGL15 + " GL20=" + cc.OpenGL20 + " GL21=" + cc.OpenGL21
                + " FBO(ARB)=" + cc.GL_ARB_framebuffer_object + " multitex=" + cc.GL_ARB_multitexture);
        log("GL_VERSION  : " + GL11.glGetString(GL11.GL_VERSION));
        log("GL_RENDERER : " + GL11.glGetString(GL11.GL_RENDERER));
        log("max texture : " + GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE));
        check("state queries");

        ByteBuffer pix = BufferUtils.createByteBuffer(64 * 64 * 4);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                boolean on = ((x / 8) + (y / 8)) % 2 == 0;
                pix.put((byte) (on ? 255 : 70)).put((byte) (on ? 220 : 90)).put((byte) (on ? 120 : 200)).put((byte) 255);
            }
        }
        pix.flip();
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, 64, 64, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pix);
        check("texture upload (id " + tex + ")");

        FloatBuffer tri = BufferUtils.createFloatBuffer(9);
        tri.put(new float[]{0f, 0.7f, 0f, -0.7f, -0.6f, 0f, 0.7f, -0.6f, 0f});
        tri.flip();
        int vbo = GL15.glGenBuffers();
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, tri, GL15.GL_STATIC_DRAW);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        check("vertex buffer (id " + vbo + ")");

        int list = GL11.glGenLists(1);
        GL11.glNewList(list, GL11.GL_COMPILE);
        cube();
        GL11.glEndList();
        check("display list");
        log("Drag with your finger to rotate the cube");

        float rx = 20f, ry = 30f;
        boolean first = true;
        int frames = 0;
        long t0 = System.nanoTime();
        while (!Display.isCloseRequested()) {
            while (Mouse.next()) {
                if (Mouse.getEventButton() == -1 && Mouse.isButtonDown(0)) {
                    ry += Mouse.getEventDX() * 0.4f;
                    rx -= Mouse.getEventDY() * 0.4f;
                }
            }
            int w = Display.getWidth(), h = Math.max(1, Display.getHeight());
            GL11.glViewport(0, 0, w, h);
            GL11.glClearColor(0.04f, 0.10f, 0.17f, 1f);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glLoadIdentity();
            GLU.gluPerspective(60f, (float) w / h, 0.1f, 100f);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glLoadIdentity();
            GL11.glTranslatef(0f, 0f, -4f);
            GL11.glRotatef(rx, 1f, 0f, 0f);
            GL11.glRotatef(ry, 0f, 1f, 0f);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            GL11.glColor3f(1f, 1f, 1f);
            GL11.glCallList(list);

            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glLoadIdentity();
            GL11.glTranslatef(-2.2f, 1.3f, -5f);
            GL11.glColor3f(1f, 0.8f, 0.2f);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY);
            GL11.glVertexPointer(3, GL11.GL_FLOAT, 0, 0L);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);

            if (first) { first = false; check("first frame (cube + VBO triangle)"); log("rendering..."); }
            Display.update();
            Display.sync(60);
            frames++;
            long now = System.nanoTime();
            if (now - t0 >= 500000000L) {
                GlossyNative.fps(frames * 1e9f / (now - t0));
                frames = 0;
                t0 = now;
            }
        }
        Display.destroy();
        log("test finished");
    }
}
