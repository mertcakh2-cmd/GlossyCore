package org.lwjgl.opengl;

import org.lwjgl.LWJGLException;

/** Glossy replacement for GLContext: capabilities come from the gl4es version/extension strings. */
public final class GLContext {
    private static ContextCapabilities caps;

    private GLContext() { }

    public static ContextCapabilities getCapabilities() {
        if (caps == null) throw new RuntimeException("No OpenGL context found in the current thread.");
        return caps;
    }

    static void create() {
        ContextCapabilities c = new ContextCapabilities();
        c.populate(GL11.glGetString(0x1F02), GL11.glGetString(0x1F03));
        caps = c;
    }

    static void destroy() { caps = null; }

    public static void useContext(Object context) throws LWJGLException { }
    public static void useContext(Object context, boolean forwardCompatible) throws LWJGLException { }
    public static void loadOpenGLLibrary() throws LWJGLException { }
    public static void unloadOpenGLLibrary() { }
}
