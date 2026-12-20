package org.lwjgl.opengl;

import dev.glossy.GlossyNative;
import org.lwjgl.LWJGLException;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.nio.ByteBuffer;

/** Glossy replacement for org.lwjgl.opengl.Display: the "window" is the Android surface owned by the native bridge. */
public final class Display {
    private static boolean created, fullscreen, resizable, resized;
    private static DisplayMode mode = new DisplayMode(854, 480);
    private static String title = "Display";
    private static int w, h;
    private static long lastSync = System.nanoTime();

    private Display() { }

    public static void create() throws LWJGLException { create(new PixelFormat(), null); }
    public static void create(PixelFormat pf) throws LWJGLException { create(pf, null); }

    public static void create(PixelFormat pf, ContextAttribs attribs) throws LWJGLException {
        if (created) throw new IllegalStateException("Only one LWJGL context may be instantiated at any one time.");
        if (!GlossyNative.open()) throw new LWJGLException("Glossy: " + GlossyNative.lastError());
        created = true;
        w = GlossyNative.width();
        h = GlossyNative.height();
        resized = false;
        GLContext.create();
        Mouse.create();
        Keyboard.create();
        GlossyNative.log("Display created " + w + "x" + h);
    }

    public static void destroy() {
        if (!created) return;
        created = false;
        GLContext.destroy();
        GlossyNative.close();
    }

    public static boolean isCreated() { return created; }
    public static boolean isActive() { return true; }
    public static boolean isVisible() { return true; }
    public static boolean isDirty() { return false; }
    public static boolean isCloseRequested() { return !GlossyNative.running(); }

    public static boolean wasResized() {
        boolean r = resized;
        resized = false;
        return r;
    }

    public static void update() { update(true); }

    public static void update(boolean processMessages) {
        if (!created) throw new IllegalStateException("Display not created");
        GlossyNative.swap();
        if (processMessages) processMessages();
    }

    public static void processMessages() {
        int[] ev = new int[4];
        while (GlossyNative.poll(ev)) {
            int t = ev[0];
            if (t <= 3) Mouse.touch(t, ev[1], ev[2], ev[3]);
            else if (t == 10 || t == 11) Keyboard.key(ev[1], t == 10, (char) ev[2]);
            else if (t == 12 || t == 13) Mouse.button(ev[1], t == 12);
            else if (t == 14) Mouse.wheel(ev[1]);
        }
        int nw = GlossyNative.width(), nh = GlossyNative.height();
        if (nw != w || nh != h) { w = nw; h = nh; resized = true; }
    }

    public static void sync(int fps) {
        if (fps <= 0) return;
        long frame = 1000000000L / fps;
        long next = lastSync + frame;
        long now = System.nanoTime();
        while (now < next) {
            long d = next - now;
            try { Thread.sleep(d / 1000000L, (int) (d % 1000000L)); } catch (InterruptedException ignored) { }
            now = System.nanoTime();
        }
        lastSync = Math.max(now, next);
    }

    public static int getWidth() { return created ? w : mode.getWidth(); }
    public static int getHeight() { return created ? h : mode.getHeight(); }
    public static int getX() { return 0; }
    public static int getY() { return 0; }
    public static void setLocation(int x, int y) { }

    public static DisplayMode getDisplayMode() { return created ? new DisplayMode(w, h) : mode; }
    public static DisplayMode getDesktopDisplayMode() { return created ? new DisplayMode(w, h) : mode; }
    public static DisplayMode[] getAvailableDisplayModes() throws LWJGLException { return new DisplayMode[]{getDesktopDisplayMode()}; }
    public static void setDisplayMode(DisplayMode m) throws LWJGLException { mode = m; }
    public static void setDisplayModeAndFullscreen(DisplayMode m) throws LWJGLException { mode = m; fullscreen = true; }
    public static void setFullscreen(boolean f) throws LWJGLException { fullscreen = f; }
    public static boolean isFullscreen() { return fullscreen; }
    public static void setVSyncEnabled(boolean b) { }
    public static void setSwapInterval(int i) { }
    public static void setResizable(boolean r) { resizable = r; }
    public static boolean isResizable() { return resizable; }
    public static void setTitle(String t) { title = t; }
    public static String getTitle() { return title; }
    public static int setIcon(ByteBuffer[] icons) { return 0; }
    public static void setInitialBackground(float r, float g, float b) { }
    public static void releaseContext() throws LWJGLException { }
    public static void makeCurrent() throws LWJGLException { }
    public static String getAdapter() { return "Glossy"; }
    public static String getVersion() { return "Glossy EGL/gl4es"; }
}
