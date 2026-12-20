package org.lwjgl.input;

import org.lwjgl.LWJGLException;

/** Glossy replacement for Keyboard. Stage 4: no key source yet (on-screen keys come in a later stage). */
public class Keyboard {
    public static final int KEY_NONE = 0x00;
    public static final int KEY_ESCAPE = 0x01;
    public static final int KEY_RETURN = 0x1C;
    public static final int KEY_SPACE = 0x39;
    public static final int KEY_W = 0x11;
    public static final int KEY_A = 0x1E;
    public static final int KEY_S = 0x1F;
    public static final int KEY_D = 0x20;

    private static boolean created, repeat;

    private Keyboard() { }

    public static void create() throws LWJGLException { created = true; }
    public static boolean isCreated() { return created; }
    public static void destroy() { created = false; }
    public static void poll() { }
    public static boolean next() { return false; }
    public static int getNumKeyboardEvents() { return 0; }
    public static int getKeyCount() { return 256; }
    public static int getEventKey() { return 0; }
    public static boolean getEventKeyState() { return false; }
    public static char getEventCharacter() { return (char) 0; }
    public static long getEventNanoseconds() { return 0L; }
    public static boolean isRepeatEvent() { return false; }
    public static boolean isKeyDown(int key) { return false; }
    public static void enableRepeatEvents(boolean e) { repeat = e; }
    public static boolean areRepeatEventsEnabled() { return repeat; }
    public static String getKeyName(int key) { return "KEY" + key; }

    public static int getKeyIndex(String name) {
        try { return Integer.parseInt(name.replace("KEY", "")); } catch (Exception e) { return 0; }
    }
}
