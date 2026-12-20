#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

#define TAG "GlossyGL"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

typedef unsigned int GLenum;
typedef unsigned int GLbitfield;
typedef unsigned int GLuint;
typedef int GLint;
typedef int GLsizei;
typedef float GLfloat;
typedef double GLdouble;
typedef unsigned char GLubyte;

#define GL_COLOR_BUFFER_BIT 0x4000
#define GL_DEPTH_BUFFER_BIT 0x0100
#define GL_DEPTH_TEST 0x0B71
#define GL_QUADS 0x0007
#define GL_TRIANGLES 0x0004
#define GL_MODELVIEW 0x1700
#define GL_PROJECTION 0x1701
#define GL_COMPILE 0x1300
#define GL_VENDOR 0x1F00
#define GL_RENDERER 0x1F01
#define GL_VERSION 0x1F02

#define GLFUNCS(X) \
    X(void, glClearColor, (GLfloat, GLfloat, GLfloat, GLfloat)) \
    X(void, glClear, (GLbitfield)) \
    X(void, glViewport, (GLint, GLint, GLsizei, GLsizei)) \
    X(void, glMatrixMode, (GLenum)) \
    X(void, glLoadIdentity, (void)) \
    X(void, glFrustum, (GLdouble, GLdouble, GLdouble, GLdouble, GLdouble, GLdouble)) \
    X(void, glTranslatef, (GLfloat, GLfloat, GLfloat)) \
    X(void, glRotatef, (GLfloat, GLfloat, GLfloat, GLfloat)) \
    X(void, glEnable, (GLenum)) \
    X(void, glBegin, (GLenum)) \
    X(void, glEnd, (void)) \
    X(void, glColor3f, (GLfloat, GLfloat, GLfloat)) \
    X(void, glVertex3f, (GLfloat, GLfloat, GLfloat)) \
    X(GLuint, glGenLists, (GLsizei)) \
    X(void, glNewList, (GLuint, GLenum)) \
    X(void, glEndList, (void)) \
    X(void, glCallList, (GLuint)) \
    X(const GLubyte *, glGetString, (GLenum)) \
    X(GLenum, glGetError, (void))

#define DECL(ret, name, args) static ret (*p_##name) args;
GLFUNCS(DECL)

static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static char g_info[6000];
static volatile float g_fps = 0.f;
static volatile int g_run = 0;
static int g_started = 0;
static pthread_t g_thread;
static ANativeWindow *g_win = NULL;
static char g_libpath[1024];

static void info_add(const char *fmt, ...) {
    char line[512];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    LOGI("%s", line);
    pthread_mutex_lock(&g_mu);
    size_t n = strlen(g_info);
    if (n + strlen(line) + 2 < sizeof g_info) { strcat(g_info, line); strcat(g_info, "\n"); }
    pthread_mutex_unlock(&g_mu);
}

static const char *S(const GLubyte *p) { return p ? (const char *) p : "(null)"; }

static int choose_config(EGLDisplay dpy, int depth, EGLConfig *out) {
    EGLint attr[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_DEPTH_SIZE, depth, EGL_NONE
    };
    EGLint n = 0;
    return eglChooseConfig(dpy, attr, out, 1, &n) && n > 0;
}

static void quad(float r, float g, float b,
                 float x0, float y0, float z0, float x1, float y1, float z1,
                 float x2, float y2, float z2, float x3, float y3, float z3) {
    p_glColor3f(r, g, b);
    p_glVertex3f(x0, y0, z0); p_glVertex3f(x1, y1, z1);
    p_glVertex3f(x2, y2, z2); p_glVertex3f(x3, y3, z3);
}

static void cube(void) {
    p_glBegin(GL_QUADS);
    quad(1, .3f, .3f, -1, -1, 1, 1, -1, 1, 1, 1, 1, -1, 1, 1);
    quad(.3f, 1, .3f, -1, -1, -1, -1, 1, -1, 1, 1, -1, 1, -1, -1);
    quad(.3f, .3f, 1, -1, 1, -1, -1, 1, 1, 1, 1, 1, 1, 1, -1);
    quad(1, 1, .3f, -1, -1, -1, 1, -1, -1, 1, -1, 1, -1, -1, 1);
    quad(1, .3f, 1, 1, -1, -1, 1, 1, -1, 1, 1, 1, 1, -1, 1);
    quad(.3f, 1, 1, -1, -1, -1, -1, -1, 1, -1, 1, 1, -1, 1, -1);
    p_glEnd();
}

static void *render_main(void *arg) {
    EGLDisplay dpy = EGL_NO_DISPLAY;
    EGLSurface surf = EGL_NO_SURFACE;
    EGLContext ctx = EGL_NO_CONTEXT;
    EGLConfig cfg;
    EGLint fmt = 0, major = 0, minor = 0;
    EGLint ctxAttr[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
    void *g4 = NULL, *es = NULL;
    void (*init_fn)(void) = NULL;
    const GLubyte *(*ges)(GLenum) = NULL;
    int miss = 0, w = 0, h = 0, frames = 0, first = 1;
    float angle = 0.f, a;
    GLuint list;
    struct timespec t0, t1;
    double dt;
    (void) arg;

    dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (dpy == EGL_NO_DISPLAY || !eglInitialize(dpy, &major, &minor)) { info_add("FAIL: eglInitialize"); goto done; }
    info_add("EGL %d.%d ok", major, minor);
    if (!choose_config(dpy, 24, &cfg) && !choose_config(dpy, 16, &cfg)) { info_add("FAIL: no EGL config"); goto done; }
    eglGetConfigAttrib(dpy, cfg, EGL_NATIVE_VISUAL_ID, &fmt);
    ANativeWindow_setBuffersGeometry(g_win, 0, 0, fmt);
    surf = eglCreateWindowSurface(dpy, cfg, g_win, NULL);
    ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctxAttr);
    if (surf == EGL_NO_SURFACE || ctx == EGL_NO_CONTEXT) { info_add("FAIL: surface/context (egl 0x%x)", eglGetError()); goto done; }
    if (!eglMakeCurrent(dpy, surf, surf, ctx)) { info_add("FAIL: eglMakeCurrent (egl 0x%x)", eglGetError()); goto done; }
    info_add("GLES2 context current");

    es = dlopen("libGLESv2.so", RTLD_NOW);
    if (es) {
        ges = (const GLubyte *(*)(GLenum)) dlsym(es, "glGetString");
        if (ges) {
            info_add("GPU     : %s", S(ges(GL_RENDERER)));
            info_add("GLES    : %s", S(ges(GL_VERSION)));
        }
    }

    g4 = dlopen(g_libpath, RTLD_NOW | RTLD_GLOBAL);
    if (!g4) { info_add("FAIL: dlopen gl4es: %s", dlerror()); goto done; }
    info_add("gl4es library loaded");
    init_fn = (void (*)(void)) dlsym(g4, "initialize_gl4es");
    if (init_fn) { init_fn(); info_add("initialize_gl4es() called"); }
    else info_add("note: initialize_gl4es not exported");

#define LOADF(ret, name, args) \
    p_##name = (ret (*) args) dlsym(g4, #name); \
    if (!p_##name) { info_add("missing: %s", #name); miss++; }
    GLFUNCS(LOADF)
    if (miss) { info_add("FAIL: %d GL functions missing", miss); goto done; }

    info_add("gl4es VERSION : %s", S(p_glGetString(GL_VERSION)));
    info_add("gl4es RENDERER: %s", S(p_glGetString(GL_RENDERER)));
    info_add("gl4es VENDOR  : %s", S(p_glGetString(GL_VENDOR)));

    list = p_glGenLists(1);
    p_glNewList(list, GL_COMPILE);
    cube();
    p_glEndList();
    info_add("display list %u built", list);

    w = ANativeWindow_getWidth(g_win);
    h = ANativeWindow_getHeight(g_win);
    if (h < 1) h = 1;
    info_add("surface %dx%d", w, h);
    clock_gettime(CLOCK_MONOTONIC, &t0);

    while (g_run) {
        p_glViewport(0, 0, w, h);
        p_glClearColor(0.04f, 0.10f, 0.17f, 1.f);
        p_glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        p_glEnable(GL_DEPTH_TEST);
        a = (float) w / (float) h;
        p_glMatrixMode(GL_PROJECTION);
        p_glLoadIdentity();
        p_glFrustum(-a * 0.1, a * 0.1, -0.1, 0.1, 0.1, 100.0);
        p_glMatrixMode(GL_MODELVIEW);
        p_glLoadIdentity();
        p_glTranslatef(0.f, 0.f, -5.f);
        p_glRotatef(angle, 1.f, 1.f, 0.f);
        p_glRotatef(angle * 0.5f, 0.f, 1.f, 0.f);
        p_glCallList(list);

        p_glLoadIdentity();
        p_glTranslatef(-2.6f, 1.5f, -5.f);
        p_glRotatef(-angle, 0.f, 0.f, 1.f);
        p_glBegin(GL_TRIANGLES);
        p_glColor3f(1.f, 0.f, 0.f); p_glVertex3f(0.f, 0.6f, 0.f);
        p_glColor3f(0.f, 1.f, 0.f); p_glVertex3f(-0.6f, -0.5f, 0.f);
        p_glColor3f(0.f, 0.f, 1.f); p_glVertex3f(0.6f, -0.5f, 0.f);
        p_glEnd();

        if (first) { first = 0; info_add("first frame glError = 0x%x", p_glGetError()); info_add("rendering..."); }
        eglSwapBuffers(dpy, surf);
        angle += 1.2f;
        frames++;
        clock_gettime(CLOCK_MONOTONIC, &t1);
        dt = (double) (t1.tv_sec - t0.tv_sec) + (double) (t1.tv_nsec - t0.tv_nsec) / 1e9;
        if (dt >= 0.5) { g_fps = (float) (frames / dt); frames = 0; t0 = t1; }
    }

done:
    if (dpy != EGL_NO_DISPLAY) {
        eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (ctx != EGL_NO_CONTEXT) eglDestroyContext(dpy, ctx);
        if (surf != EGL_NO_SURFACE) eglDestroySurface(dpy, surf);
        eglTerminate(dpy);
    }
    if (g_win) { ANativeWindow_release(g_win); g_win = NULL; }
    info_add("render thread finished");
    return NULL;
}

JNIEXPORT void JNICALL
Java_dev_glossy_core_Native_glStart(JNIEnv *env, jclass cls, jobject surface, jstring jlib) {
    if (g_started) return;
    const char *lib = (*env)->GetStringUTFChars(env, jlib, NULL);
    snprintf(g_libpath, sizeof g_libpath, "%s", lib);
    (*env)->ReleaseStringUTFChars(env, jlib, lib);
    pthread_mutex_lock(&g_mu);
    g_info[0] = 0;
    pthread_mutex_unlock(&g_mu);
    g_fps = 0.f;
    g_win = ANativeWindow_fromSurface(env, surface);
    g_run = 1;
    g_started = 1;
    pthread_create(&g_thread, NULL, render_main, NULL);
}

JNIEXPORT void JNICALL
Java_dev_glossy_core_Native_glStop(JNIEnv *env, jclass cls) {
    if (!g_started) return;
    g_run = 0;
    pthread_join(g_thread, NULL);
    g_started = 0;
}

JNIEXPORT jstring JNICALL
Java_dev_glossy_core_Native_glInfo(JNIEnv *env, jclass cls) {
    char out[7000];
    pthread_mutex_lock(&g_mu);
    snprintf(out, sizeof out, "%sFPS: %.1f\n", g_info, (double) g_fps);
    pthread_mutex_unlock(&g_mu);
    return (*env)->NewStringUTF(env, out);
}
