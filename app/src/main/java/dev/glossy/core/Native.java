package dev.glossy.core;

import android.view.Surface;

final class Native {
    static { System.loadLibrary("glossycore"); }

    static native String run(String base, String order, String jdk, String jar, String mainClass,
                             String logFile, String tmp, String outFile, int heapMb);

    // Stage 2: native render thread
    static native void glStart(Surface surface, String gl4esPath);
    static native void glStop();

    // Stage 3: JVM draws through the bridge
    static native void glAttach(Surface surface, String gl4esPath);
    static native void glDetach();
    static native void pushTouch(int type, int id, int x, int y);

    static native String glInfo();

    private Native() { }
}
