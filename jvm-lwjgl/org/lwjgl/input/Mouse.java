package org.lwjgl.input;

import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Display;

import java.util.ArrayDeque;

/** Glossy replacement for Mouse: the first finger acts as the mouse (button 0). */
public class Mouse {
    private static final class Ev { int button, state, dx, dy, dwheel, x, y; long nanos; }

    private static final ArrayDeque<Ev> queue = new ArrayDeque<Ev>();
    private static Ev cur = new Ev();
    private static final boolean[] down = new boolean[16];
    private static boolean created, grabbed;
    private static int x, y, accDx, accDy, accWheel, primary = -1;

    private Mouse() { }

    public static void create() throws LWJGLException { created = true; }
    public static boolean isCreated() { return created; }
    public static void destroy() { created = false; queue.clear(); }
    public static void poll() { }

    public static boolean next() {
        Ev e = queue.poll();
        if (e == null) return false;
        cur = e;
        return true;
    }

    public static int getEventButton() { return cur.button; }
    public static boolean getEventButtonState() { return cur.state != 0; }
    public static int getEventDX() { return cur.dx; }
    public static int getEventDY() { return cur.dy; }
    public static int getEventDWheel() { return cur.dwheel; }
    public static int getEventX() { return cur.x; }
    public static int getEventY() { return cur.y; }
    public static long getEventNanoseconds() { return cur.nanos; }

    public static int getX() { return x; }
    public static int getY() { return y; }
    public static int getDX() { int v = accDx; accDx = 0; return v; }
    public static int getDY() { int v = accDy; accDy = 0; return v; }
    public static int getDWheel() { int v = accWheel; accWheel = 0; return v; }
    public static boolean isButtonDown(int b) { return b >= 0 && b < down.length && down[b]; }
    public static int getButtonCount() { return 3; }
    public static boolean hasWheel() { return true; }
    public static boolean isGrabbed() { return grabbed; }
    public static void setGrabbed(boolean g) { grabbed = g; }
    public static void setCursorPosition(int nx, int ny) { x = nx; y = ny; }
    public static boolean isInsideWindow() { return true; }
    public static void setClipMouseCoordinatesToWindow(boolean b) { }
    public static Cursor setNativeCursor(Cursor c) throws LWJGLException { return null; }
    public static Cursor getNativeCursor() { return null; }
    public static String getButtonName(int b) { return "BUTTON" + b; }

    public static int getButtonIndex(String name) {
        try { return Integer.parseInt(name.replace("BUTTON", "")); } catch (Exception e) { return -1; }
    }

    private static void push(int button, int state, int dx, int dy, int ex, int ey) {
        if (queue.size() > 512) queue.poll();
        Ev e = new Ev();
        e.button = button; e.state = state; e.dx = dx; e.dy = dy; e.x = ex; e.y = ey; e.nanos = System.nanoTime();
        queue.add(e);
    }

    /** Called by Display.processMessages for every touch event (type 0 down, 1 up, 2 move, 3 cancel). */
    public static void touch(int type, int id, int px, int py) {
        int fy = Display.getHeight() - 1 - py;
        if (type == 0 && primary < 0) {
            primary = id; x = px; y = fy; down[0] = true;
            push(0, 1, 0, 0, px, fy);
        } else if (type == 2 && id == primary) {
            int ddx = px - x, ddy = fy - y;
            if (ddx != 0 || ddy != 0) {
                x = px; y = fy; accDx += ddx; accDy += ddy;
                push(-1, 0, ddx, ddy, px, fy);
            }
        } else if ((type == 1 || type == 3) && id == primary) {
            primary = -1; down[0] = false;
            push(0, 0, 0, 0, x, y);
        }
    }
}
