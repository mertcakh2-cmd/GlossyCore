package org.lwjgl.input;

import org.lwjgl.LWJGLException;

import java.util.ArrayDeque;

/** Glossy replacement for Keyboard: events come from the on-screen controls (LWJGL scancodes). */
public class Keyboard {
    public static final int KEY_NONE = 0x00;
    public static final int KEY_ESCAPE = 0x01;
    public static final int KEY_1 = 0x02;
    public static final int KEY_Q = 0x10;
    public static final int KEY_W = 0x11;
    public static final int KEY_E = 0x12;
    public static final int KEY_T = 0x14;
    public static final int KEY_RETURN = 0x1C;
    public static final int KEY_LCONTROL = 0x1D;
    public static final int KEY_A = 0x1E;
    public static final int KEY_S = 0x1F;
    public static final int KEY_D = 0x20;
    public static final int KEY_LSHIFT = 0x2A;
    public static final int KEY_SPACE = 0x39;
    public static final int KEY_F5 = 0x3F;

    private static final class Ev { int key; boolean state; char ch; long nanos; }

    private static final String[] NAMES = new String[256];
    private static final ArrayDeque<Ev> queue = new ArrayDeque<Ev>();
    private static final boolean[] down = new boolean[256];
    private static Ev cur = new Ev();
    private static boolean created, repeat;

    static {
        String digits = "1234567890", r1 = "QWERTYUIOP", r2 = "ASDFGHJKL", r3 = "ZXCVBNM";
        for (int i = 0; i < digits.length(); i++) NAMES[0x02 + i] = digits.substring(i, i + 1);
        for (int i = 0; i < r1.length(); i++) NAMES[0x10 + i] = r1.substring(i, i + 1);
        for (int i = 0; i < r2.length(); i++) NAMES[0x1E + i] = r2.substring(i, i + 1);
        for (int i = 0; i < r3.length(); i++) NAMES[0x2C + i] = r3.substring(i, i + 1);
        for (int i = 0; i < 10; i++) NAMES[0x3B + i] = "F" + (i + 1);
        NAMES[0x57] = "F11"; NAMES[0x58] = "F12";
        NAMES[0x01] = "ESCAPE"; NAMES[0x0E] = "BACK"; NAMES[0x0F] = "TAB"; NAMES[0x1C] = "RETURN";
        NAMES[0x1D] = "LCONTROL"; NAMES[0x2A] = "LSHIFT"; NAMES[0x36] = "RSHIFT"; NAMES[0x38] = "LMENU";
        NAMES[0x39] = "SPACE"; NAMES[0x3A] = "CAPITAL"; NAMES[0xC8] = "UP"; NAMES[0xD0] = "DOWN";
        NAMES[0xCB] = "LEFT"; NAMES[0xCD] = "RIGHT"; NAMES[0xD3] = "DELETE";
    }

    private Keyboard() { }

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

    public static int getNumKeyboardEvents() { return queue.size(); }
    public static int getKeyCount() { return 256; }
    public static int getEventKey() { return cur.key; }
    public static boolean getEventKeyState() { return cur.state; }
    public static char getEventCharacter() { return cur.ch; }
    public static long getEventNanoseconds() { return cur.nanos; }
    public static boolean isRepeatEvent() { return false; }
    public static boolean isKeyDown(int key) { return key >= 0 && key < 256 && down[key]; }
    public static void enableRepeatEvents(boolean e) { repeat = e; }
    public static boolean areRepeatEventsEnabled() { return repeat; }

    public static String getKeyName(int key) {
        if (key <= 0 || key >= 256 || NAMES[key] == null) return key == 0 ? "NONE" : "KEY" + key;
        return NAMES[key];
    }

    public static int getKeyIndex(String name) {
        for (int i = 0; i < 256; i++) if (name.equals(NAMES[i])) return i;
        try { return Integer.parseInt(name.replace("KEY", "")); } catch (Exception e) { return 0; }
    }

    /** Called by Display.processMessages. */
    public static void key(int code, boolean state, char ch) {
        if (code < 0 || code > 255) return;
        down[code] = state;
        if (queue.size() > 512) queue.poll();
        Ev e = new Ev();
        e.key = code; e.state = state; e.ch = ch; e.nanos = System.nanoTime();
        queue.add(e);
    }
}
