package dev.glossy;

/** Our own window + GL + input API. Methods are bound by the native bridge via RegisterNatives. */
public final class GlossyNative {
    public static native boolean open();
    public static native boolean running();
    public static native void swap();
    public static native void close();
    public static native int width();
    public static native int height();
    public static native boolean poll(int[] ev);
    public static native void log(String s);
    public static native void fps(float f);
    public static native String lastError();

    public static native void clearColor(float r, float g, float b, float a);
    public static native void clear(int mask);
    public static native void viewport(int x, int y, int w, int h);
    public static native void matrixMode(int m);
    public static native void loadIdentity();
    public static native void frustum(double l, double r, double b, double t, double n, double f);
    public static native void translate(float x, float y, float z);
    public static native void rotate(float a, float x, float y, float z);
    public static native void enable(int cap);
    public static native void begin(int mode);
    public static native void end();
    public static native void color3(float r, float g, float b);
    public static native void vertex3(float x, float y, float z);
    public static native int genLists(int n);
    public static native void newList(int list, int mode);
    public static native void endList();
    public static native void callList(int list);
    public static native int getError();
    public static native String glString(int name);

    private GlossyNative() { }
}
