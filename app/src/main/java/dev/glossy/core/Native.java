package dev.glossy.core;

import android.view.Surface;

final class Native {
    static { System.loadLibrary("glossycore"); }

    /** Set once any embedded JVM was started in this process (HotSpot allows only one per process). */
    static volatile boolean jvmUsed;

    static native String run(String base, String order, String jdk, String jar, String mainClass,
                             String logFile, String tmp, String outFile, int heapMb, String args, String opts);

    static native void glStart(Surface surface, String gl4esPath);
    static native void glStop();
    static native void glAttach(Surface surface, String gl4esPath);
    static native void glDetach();
    static native void pushTouch(int type, int id, int x, int y);
    static native String glInfo();
    static native void setCrashFile(String path);

    private Native() { }
}
