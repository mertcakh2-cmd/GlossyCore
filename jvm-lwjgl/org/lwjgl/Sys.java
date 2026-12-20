package org.lwjgl;

/** Glossy replacement for org.lwjgl.Sys (no native library needed). */
public final class Sys {
    private static final long START = System.nanoTime();

    private Sys() { }

    public static void initialize() { }
    public static String getVersion() { return "2.9.3-glossy"; }
    public static boolean is64Bit() { return true; }
    public static long getTimerResolution() { return 1000L; }
    public static long getTime() { return (System.nanoTime() - START) / 1000000L; }
    public static long getNanoTime() { return System.nanoTime() - START; }
    public static void alert(String title, String message) { System.err.println("[ALERT] " + title + ": " + message); }
    public static boolean openURL(String url) { return false; }
    public static String getClipboard() { return ""; }
}
