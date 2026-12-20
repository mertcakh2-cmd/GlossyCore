package org.lwjgl.openal;

import org.lwjgl.LWJGLException;

/** Sound is not bridged yet: Minecraft sees "no OpenAL" and runs silently. */
public final class AL {
    private AL() { }

    public static void create(String arguments, int frequency, int refresh, boolean synchronised) throws LWJGLException {
        throw new LWJGLException("OpenAL is not available yet in Glossy Core");
    }

    public static void create(String arguments, int frequency, int refresh, boolean synchronised, boolean openDevice) throws LWJGLException {
        throw new LWJGLException("OpenAL is not available yet in Glossy Core");
    }

    public static void create() throws LWJGLException {
        throw new LWJGLException("OpenAL is not available yet in Glossy Core");
    }

    public static boolean isCreated() { return false; }
    public static void destroy() { }
}
