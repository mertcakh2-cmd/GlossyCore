package dev.glossy.core;

final class Native {
    static { System.loadLibrary("glossycore"); }

    static native String run(String base, String order, String jdk, String jar, String mainClass,
                             String logFile, String tmp, String outFile, int heapMb);

    private Native() { }
}
