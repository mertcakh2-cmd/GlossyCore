#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include "glossy.h"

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

typedef struct { int type, id, x, y; } Ev;

static void *g_g4 = NULL;
static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static char g_info[6000];
static char g_err[512];
static volatile float g_fps = 0.f;
static volatile int g_run = 0;
static volatile int g_ready = 0;
static volatile int g_ctx_active = 0;
static int g_used_once = 0;
static int g_started = 0;
static pthread_t g_thread;
static ANativeWindow *g_win = NULL;
static char g_libpath[1024];
static EGLDisplay g_dpy = EGL_NO_DISPLAY;
static EGLSurface g_surf = EGL_NO_SURFACE;
static EGLContext g_ctx = EGL_NO_CONTEXT;
static Ev g_q[256];
static int g_qh = 0, g_qt = 0;

/* where are we? (shown on screen and written on a native crash) */
static const char *volatile g_stage = "idle";
static char g_crash_path[512];
static struct sigaction g_old[32];
#define STAGE(s) do { g_stage = (s); } while (0)

static void crash_handler(int sig, siginfo_t *si, void *uc) {
    if (g_crash_path[0] && strcmp((const char *) g_stage, "idle") != 0) {
        char buf[300];
        int n, fd = open(g_crash_path, O_WRONLY | O_CREAT | O_APPEND, 0644);
        if (fd >= 0) {
            n = snprintf(buf, sizeof buf, "signal %d at address %p during stage: %s\n", sig, si ? si->si_addr : NULL, (const char *) g_stage);
            if (n > 0) { ssize_t r = write(fd, buf, (size_t) n); (void) r; }
            close(fd);
        }
    }
    if (sig > 0 && sig < 32) {
        if ((g_old[sig].sa_flags & SA_SIGINFO) && g_old[sig].sa_sigaction) { g_old[sig].sa_sigaction(sig, si, uc); return; }
        if (!(g_old[sig].sa_flags & SA_SIGINFO) && g_old[sig].sa_handler != SIG_DFL && g_old[sig].sa_handler != SIG_IGN && g_old[sig].sa_handler) {
            g_old[sig].sa_handler(sig);
            return;
        }
    }
    signal(sig, SIG_DFL);
}

static void install_crash_handler(const char *path) {
    static int done = 0;
    struct sigaction sa;
    int sigs[5] = { SIGSEGV, SIGABRT, SIGBUS, SIGILL, SIGFPE };
    int i;
    snprintf(g_crash_path, sizeof g_crash_path, "%s", path);
    if (done) return;
    done = 1;
    memset(&sa, 0, sizeof sa);
    sa.sa_sigaction = crash_handler;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigemptyset(&sa.sa_mask);
    for (i = 0; i < 5; i++) sigaction(sigs[i], &sa, &g_old[sigs[i]]);
}

static void info_add(const char *fmt, ...) {
    char line[512];
    size_t n;
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    LOGI("%s", line);
    pthread_mutex_lock(&g_mu);
    n = strlen(g_info);
    if (n + strlen(line) + 2 < sizeof g_info) { strcat(g_info, line); strcat(g_info, "\n"); }
    pthread_mutex_unlock(&g_mu);
}

static void err_set(const char *fmt, ...) {
    char line[400];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    pthread_mutex_lock(&g_mu);
    snprintf(g_err, sizeof g_err, "%s", line);
    pthread_mutex_unlock(&g_mu);
    info_add("FAIL: %s", line);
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

static void close_gl(void) {
    g_ready = 0;
    if (g_dpy != EGL_NO_DISPLAY) {
        eglMakeCurrent(g_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_ctx != EGL_NO_CONTEXT) eglDestroyContext(g_dpy, g_ctx);
        if (g_surf != EGL_NO_SURFACE) eglDestroySurface(g_dpy, g_surf);
        eglTerminate(g_dpy);
    }
    g_dpy = EGL_NO_DISPLAY;
    g_surf = EGL_NO_SURFACE;
    g_ctx = EGL_NO_CONTEXT;
    g_ctx_active = 0;
    STAGE("idle");
}

/* Runs on the thread that will draw: EGL context + gl4es. */
static int open_gl(void) {
    EGLConfig cfg;
    EGLint fmt = 0, major = 0, minor = 0;
    EGLint ctxAttr[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
    void *es, *g4;
    void (*init_fn)(void);
    const GLubyte *(*ges)(GLenum);
    int miss = 0;

    if (g_used_once) { err_set("restart the app first - gl4es keeps per-process state"); return 0; }
    if (!g_win) { err_set("no surface attached"); return 0; }
    g_used_once = 1;
    g_ctx_active = 1;

    STAGE("eglInitialize");
    g_dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (g_dpy == EGL_NO_DISPLAY || !eglInitialize(g_dpy, &major, &minor)) { err_set("eglInitialize"); close_gl(); return 0; }
    info_add("EGL %d.%d ok", major, minor);
    STAGE("eglChooseConfig");
    if (!choose_config(g_dpy, 24, &cfg) && !choose_config(g_dpy, 16, &cfg)) { err_set("no EGL config"); close_gl(); return 0; }
    eglGetConfigAttrib(g_dpy, cfg, EGL_NATIVE_VISUAL_ID, &fmt);
    ANativeWindow_setBuffersGeometry(g_win, 0, 0, fmt);
    STAGE("eglCreateWindowSurface/eglCreateContext");
    g_surf = eglCreateWindowSurface(g_dpy, cfg, g_win, NULL);
    g_ctx = eglCreateContext(g_dpy, cfg, EGL_NO_CONTEXT, ctxAttr);
    if (g_surf == EGL_NO_SURFACE || g_ctx == EGL_NO_CONTEXT) { err_set("surface/context (egl 0x%x)", eglGetError()); close_gl(); return 0; }
    STAGE("eglMakeCurrent");
    if (!eglMakeCurrent(g_dpy, g_surf, g_surf, g_ctx)) { err_set("eglMakeCurrent (egl 0x%x)", eglGetError()); close_gl(); return 0; }
    info_add("GLES2 context current");

    STAGE("query real GPU");
    es = dlopen("libGLESv2.so", RTLD_NOW);
    if (es) {
        ges = (const GLubyte *(*)(GLenum)) dlsym(es, "glGetString");
        if (ges) {
            info_add("GPU     : %s", S(ges(GL_RENDERER)));
            info_add("GLES    : %s", S(ges(GL_VERSION)));
        }
    }

    STAGE("dlopen libgl4es.so");
    g4 = dlopen(g_libpath, RTLD_NOW | RTLD_GLOBAL);
    if (!g4) { err_set("dlopen gl4es: %s", dlerror()); close_gl(); return 0; }
    g_g4 = g4;
    info_add("gl4es library loaded");
    STAGE("initialize_gl4es");
    init_fn = (void (*)(void)) dlsym(g4, "initialize_gl4es");
    if (init_fn) { init_fn(); info_add("initialize_gl4es() called"); }
    else info_add("note: initialize_gl4es not exported");

    STAGE("resolve gl4es functions");
#define LOADF(ret, name, args) \
    p_##name = (ret (*) args) dlsym(g4, #name); \
    if (!p_##name) { info_add("missing: %s", #name); miss++; }
    GLFUNCS(LOADF)
    if (miss) { err_set("%d GL functions missing", miss); close_gl(); return 0; }

    STAGE("first gl4es call (glGetString)");
    info_add("gl4es VERSION : %s", S(p_glGetString(GL_VERSION)));
    info_add("gl4es RENDERER: %s", S(p_glGetString(GL_RENDERER)));
    g_ready = 1;
    STAGE("running");
    return 1;
}

static void attach(JNIEnv *env, jobject surface, jstring jlib) {
    const char *lib = (*env)->GetStringUTFChars(env, jlib, NULL);
    snprintf(g_libpath, sizeof g_libpath, "%s", lib);
    (*env)->ReleaseStringUTFChars(env, jlib, lib);
    pthread_mutex_lock(&g_mu);
    g_info[0] = 0;
    g_err[0] = 0;
    g_qh = g_qt = 0;
    pthread_mutex_unlock(&g_mu);
    g_fps = 0.f;
    if (g_win) { ANativeWindow_release(g_win); g_win = NULL; }
    g_win = ANativeWindow_fromSurface(env, surface);
    g_run = 1;
}

static void release_window(void) {
    if (g_win) { ANativeWindow_release(g_win); g_win = NULL; }
}

/* ---------------- Test C: native render thread ---------------- */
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
    int w, h, frames = 0, first = 1;
    float angle = 0.f, a;
    GLuint list;
    struct timespec t0, t1;
    double dt;
    (void) arg;

    if (open_gl()) {
        STAGE("build display list");
        list = p_glGenLists(1);
        p_glNewList(list, GL_COMPILE);
        cube();
        p_glEndList();
        w = ANativeWindow_getWidth(g_win);
        h = ANativeWindow_getHeight(g_win);
        if (h < 1) h = 1;
        info_add("surface %dx%d", w, h);
        clock_gettime(CLOCK_MONOTONIC, &t0);
        STAGE("render loop");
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
            eglSwapBuffers(g_dpy, g_surf);
            angle += 1.2f;
            frames++;
            clock_gettime(CLOCK_MONOTONIC, &t1);
            dt = (double) (t1.tv_sec - t0.tv_sec) + (double) (t1.tv_nsec - t0.tv_nsec) / 1e9;
            if (dt >= 0.5) { g_fps = (float) (frames / dt); frames = 0; t0 = t1; }
        }
    }
    close_gl();
    info_add("render thread finished");
    return NULL;
}

JNIEXPORT void JNICALL
Java_dev_glossy_core_Native_setCrashFile(JNIEnv *env, jclass cls, jstring jpath) {
    const char *p = (*env)->GetStringUTFChars(env, jpath, NULL);
    install_crash_handler(p);
    (*env)->ReleaseStringUTFChars(env, jpath, p);
}

JNIEXPORT void JNICALL
Java_dev_glossy_core_Native_glStart(JNIEnv *env, jclass cls, jobject surface, jstring jlib) {
    if (g_started) return;
    attach(env, surface, jlib);
    g_started = 1;
    pthread_create(&g_thread, NULL, render_main, NULL);
}

JNIEXPORT void JNICALL
Java_dev_glossy_core_Native_glStop(JNIEnv *env, jclass cls) {
    g_run = 0;
    if (g_started) { pthread_join(g_thread, NULL); g_started = 0; }
    release_window();
}

/* ---------------- Test D/E/F: the JVM drives the same bridge ---------------- */
JNIEXPORT void JNICALL
Java_dev_glossy_core_Native_glAttach(JNIEnv *env, jclass cls, jobject surface, jstring jlib) {
    attach(env, surface, jlib);
}

JNIEXPORT void JNICALL
Java_dev_glossy_core_Native_glDetach(JNIEnv *env, jclass cls) {
    int i;
    g_run = 0;
    for (i = 0; i < 150 && g_ctx_active; i++) usleep(20000);
    release_window();
}

JNIEXPORT void JNICALL
Java_dev_glossy_core_Native_pushTouch(JNIEnv *env, jclass cls, jint type, jint id, jint x, jint y) {
    int nt;
    pthread_mutex_lock(&g_mu);
    nt = (g_qt + 1) % 256;
    if (nt != g_qh) { g_q[g_qt].type = type; g_q[g_qt].id = id; g_q[g_qt].x = x; g_q[g_qt].y = y; g_qt = nt; }
    pthread_mutex_unlock(&g_mu);
}

JNIEXPORT jstring JNICALL
Java_dev_glossy_core_Native_glInfo(JNIEnv *env, jclass cls) {
    char out[7200];
    pthread_mutex_lock(&g_mu);
    snprintf(out, sizeof out, "%sStage: %s\nFPS: %.1f\n", g_info, (const char *) g_stage, (double) g_fps);
    pthread_mutex_unlock(&g_mu);
    return (*env)->NewStringUTF(env, out);
}

/* natives of the Java class dev.glossy.GlossyNative (registered by hand into the embedded JVM) */
#define NEED if (!g_ready) return

static jboolean n_open(JNIEnv *e, jclass c) { return open_gl() ? JNI_TRUE : JNI_FALSE; }
static jboolean n_running(JNIEnv *e, jclass c) { return g_run ? JNI_TRUE : JNI_FALSE; }
static void n_swap(JNIEnv *e, jclass c) { if (g_ready) eglSwapBuffers(g_dpy, g_surf); }
static void n_close(JNIEnv *e, jclass c) { close_gl(); }
static jint n_width(JNIEnv *e, jclass c) { return g_win ? ANativeWindow_getWidth(g_win) : 0; }
static jint n_height(JNIEnv *e, jclass c) { return g_win ? ANativeWindow_getHeight(g_win) : 0; }
static void n_fps(JNIEnv *e, jclass c, jfloat f) { g_fps = f; }
static jstring n_lastError(JNIEnv *e, jclass c) { return (*e)->NewStringUTF(e, g_err); }

static void n_log(JNIEnv *e, jclass c, jstring s) {
    const char *u = (*e)->GetStringUTFChars(e, s, NULL);
    if (u) { info_add("%s", u); (*e)->ReleaseStringUTFChars(e, s, u); }
}

static jboolean n_poll(JNIEnv *e, jclass c, jintArray arr) {
    Ev ev;
    jint v[4];
    int have = 0;
    pthread_mutex_lock(&g_mu);
    if (g_qh != g_qt) { ev = g_q[g_qh]; g_qh = (g_qh + 1) % 256; have = 1; }
    pthread_mutex_unlock(&g_mu);
    if (!have) return JNI_FALSE;
    v[0] = ev.type; v[1] = ev.id; v[2] = ev.x; v[3] = ev.y;
    (*e)->SetIntArrayRegion(e, arr, 0, 4, v);
    return JNI_TRUE;
}

static void n_clearColor(JNIEnv *e, jclass c, jfloat r, jfloat g, jfloat b, jfloat a) { NEED; p_glClearColor(r, g, b, a); }
static void n_clear(JNIEnv *e, jclass c, jint m) { NEED; p_glClear((GLbitfield) m); }
static void n_viewport(JNIEnv *e, jclass c, jint x, jint y, jint w, jint h) { NEED; p_glViewport(x, y, w, h); }
static void n_matrixMode(JNIEnv *e, jclass c, jint m) { NEED; p_glMatrixMode((GLenum) m); }
static void n_loadIdentity(JNIEnv *e, jclass c) { NEED; p_glLoadIdentity(); }
static void n_frustum(JNIEnv *e, jclass c, jdouble l, jdouble r, jdouble b, jdouble t, jdouble n, jdouble f) { NEED; p_glFrustum(l, r, b, t, n, f); }
static void n_translate(JNIEnv *e, jclass c, jfloat x, jfloat y, jfloat z) { NEED; p_glTranslatef(x, y, z); }
static void n_rotate(JNIEnv *e, jclass c, jfloat a, jfloat x, jfloat y, jfloat z) { NEED; p_glRotatef(a, x, y, z); }
static void n_enable(JNIEnv *e, jclass c, jint cap) { NEED; p_glEnable((GLenum) cap); }
static void n_begin(JNIEnv *e, jclass c, jint m) { NEED; p_glBegin((GLenum) m); }
static void n_end(JNIEnv *e, jclass c) { NEED; p_glEnd(); }
static void n_color3(JNIEnv *e, jclass c, jfloat r, jfloat g, jfloat b) { NEED; p_glColor3f(r, g, b); }
static void n_vertex3(JNIEnv *e, jclass c, jfloat x, jfloat y, jfloat z) { NEED; p_glVertex3f(x, y, z); }
static jint n_genLists(JNIEnv *e, jclass c, jint n) { if (!g_ready) return 0; return (jint) p_glGenLists(n); }
static void n_newList(JNIEnv *e, jclass c, jint l, jint m) { NEED; p_glNewList((GLuint) l, (GLenum) m); }
static void n_endList(JNIEnv *e, jclass c) { NEED; p_glEndList(); }
static void n_callList(JNIEnv *e, jclass c, jint l) { NEED; p_glCallList((GLuint) l); }
static jint n_getError(JNIEnv *e, jclass c) { if (!g_ready) return -1; return (jint) p_glGetError(); }
static jstring n_glString(JNIEnv *e, jclass c, jint name) {
    if (!g_ready) return (*e)->NewStringUTF(e, "");
    return (*e)->NewStringUTF(e, S(p_glGetString((GLenum) name)));
}

void *glossy_gl_sym(const char *name) {
    void *p;
    size_t n;
    char tmp[160];
    if (!g_g4) return NULL;
    p = dlsym(g_g4, name);
    if (p) return p;
    n = strlen(name);
    if (n > 3 && n < sizeof tmp && (strcmp(name + n - 3, "ARB") == 0 || strcmp(name + n - 3, "EXT") == 0)) {
        memcpy(tmp, name, n - 3);
        tmp[n - 3] = 0;
        return dlsym(g_g4, tmp);
    }
    return NULL;
}

static int register_core(JNIEnv *env) {
    static const JNINativeMethod m[] = {
        {"open", "()Z", (void *) n_open},
        {"running", "()Z", (void *) n_running},
        {"swap", "()V", (void *) n_swap},
        {"close", "()V", (void *) n_close},
        {"width", "()I", (void *) n_width},
        {"height", "()I", (void *) n_height},
        {"poll", "([I)Z", (void *) n_poll},
        {"log", "(Ljava/lang/String;)V", (void *) n_log},
        {"fps", "(F)V", (void *) n_fps},
        {"lastError", "()Ljava/lang/String;", (void *) n_lastError},
        {"clearColor", "(FFFF)V", (void *) n_clearColor},
        {"clear", "(I)V", (void *) n_clear},
        {"viewport", "(IIII)V", (void *) n_viewport},
        {"matrixMode", "(I)V", (void *) n_matrixMode},
        {"loadIdentity", "()V", (void *) n_loadIdentity},
        {"frustum", "(DDDDDD)V", (void *) n_frustum},
        {"translate", "(FFF)V", (void *) n_translate},
        {"rotate", "(FFFF)V", (void *) n_rotate},
        {"enable", "(I)V", (void *) n_enable},
        {"begin", "(I)V", (void *) n_begin},
        {"end", "()V", (void *) n_end},
        {"color3", "(FFF)V", (void *) n_color3},
        {"vertex3", "(FFF)V", (void *) n_vertex3},
        {"genLists", "(I)I", (void *) n_genLists},
        {"newList", "(II)V", (void *) n_newList},
        {"endList", "()V", (void *) n_endList},
        {"callList", "(I)V", (void *) n_callList},
        {"getError", "()I", (void *) n_getError},
        {"glString", "(I)Ljava/lang/String;", (void *) n_glString}
    };
    jclass cls = (*env)->FindClass(env, "dev/glossy/GlossyNative");
    int n = (int) (sizeof m / sizeof m[0]);
    if (!cls) { (*env)->ExceptionClear(env); return -1; }
    if ((*env)->RegisterNatives(env, cls, m, n) != 0) { (*env)->ExceptionClear(env); return -2; }
    return n;
}

int glossy_register_natives(JNIEnv *env) {
    int r = register_core(env);
    glossy_register_gl(env);
    glossy_register_gl_extra(env);
    return r;
}
