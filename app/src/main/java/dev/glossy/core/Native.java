package dev.glossy.core;

import android.view.Surface;

final class Native {
    static { System.loadLibrary("glossycore"); }

    static native String run(String base, String order, String jdk, String jar, String mainClass,
                             String logFile, String tmp, String outFile, int heapMb);

    static native void glStart(Surface surface, String gl4esPath);
    static native void glStop();
    static native String glInfo();

    private Native() { }
}
