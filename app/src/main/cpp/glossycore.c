#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdarg.h>
#include <unistd.h>
#include <fcntl.h>
#include "glossy.h"

typedef jint (*create_vm_fn)(JavaVM **, void **, void *);

typedef struct {
    char base[1024], order[1024], jdk[1024], logf[1024], tmp[1024], outf[1024];
    char jar[32768];
    char opts[8192];
    int heap;
} Config;

typedef struct {
    char main_class[256];
    char args[16384];
    int done;
    char result[16384];
} Job;

static Config cfg;
static Job *g_job = NULL;
static int g_thread_started = 0;
static pthread_mutex_t jm = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t jcv = PTHREAD_COND_INITIALIZER;
static pthread_cond_t jdone = PTHREAD_COND_INITIALIZER;
static JavaVM *g_vm = NULL;
static JNIEnv *g_env = NULL;
static int g_vm_failed = 0;

static void say(Job *j, const char *fmt, ...) {
    size_t n = strlen(j->result);
    va_list ap;
    if (n >= sizeof j->result - 1) return;
    va_start(ap, fmt);
    vsnprintf(j->result + n, sizeof j->result - n, fmt, ap);
    va_end(ap);
}

static const char *rc_name(jint rc) {
    switch (rc) {
        case 0: return "JNI_OK";
        case -1: return "JNI_ERR";
        case -2: return "JNI_EDETACHED";
        case -3: return "JNI_EVERSION";
        case -4: return "JNI_ENOMEM";
        case -5: return "JNI_EEXIST";
        case -6: return "JNI_EINVAL";
        default: return "?";
    }
}

static int ensure_vm(Job *j) {
    static char o_cp[33000], o_home[2300], o_xmx[64], o_tmp[2300], o_out[2300], o_err[2300], optbuf[8192];
    FILE *f;
    char line[1024], path[2300], jvmpath[2300];
    JavaVMOption opts[56];
    JavaVMInitArgs args;
    void *jh;
    create_vm_fn create_vm;
    jint rc;
    int n, fd;
    size_t len;
    char *tok, *save = NULL;

    if (g_env) return 1;
    if (g_vm_failed) { say(j, "JVM creation failed earlier in this process - restart the app.\n"); return 0; }

    fd = open(cfg.logf, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) { dup2(fd, 1); dup2(fd, 2); close(fd); }
    setenv("HOME", cfg.base, 1);
    setenv("TMPDIR", cfg.tmp, 1);
    setenv("JAVA_HOME", cfg.jdk, 1);

    f = fopen(cfg.order, "r");
    if (!f) {
        say(j, "no load order file: %s\n", cfg.order);
    } else {
        while (fgets(line, sizeof line, f)) {
            len = strlen(line);
            while (len && (line[len - 1] == '\n' || line[len - 1] == '\r')) line[--len] = 0;
            if (!len) continue;
            snprintf(path, sizeof path, "%s/%s", cfg.base, line);
            if (dlopen(path, RTLD_NOW | RTLD_LOCAL)) say(j, "ok   %s\n", line);
            else say(j, "FAIL %s -> %s\n", line, dlerror());
        }
        fclose(f);
    }

    snprintf(jvmpath, sizeof jvmpath, "%s/lib/server/libjvm.so", cfg.jdk);
    jh = dlopen(jvmpath, RTLD_NOW | RTLD_LOCAL);
    if (!jh) { say(j, "dlopen libjvm.so failed: %s\n", dlerror()); g_vm_failed = 1; return 0; }
    say(j, "libjvm.so loaded\n");
    create_vm = (create_vm_fn) dlsym(jh, "JNI_CreateJavaVM");
    if (!create_vm) { say(j, "JNI_CreateJavaVM not found\n"); g_vm_failed = 1; return 0; }

    snprintf(o_cp, sizeof o_cp, "-Djava.class.path=%s", cfg.jar);
    snprintf(o_home, sizeof o_home, "-Djava.home=%s", cfg.jdk);
    snprintf(o_xmx, sizeof o_xmx, "-Xmx%dm", cfg.heap);
    snprintf(o_tmp, sizeof o_tmp, "-Djava.io.tmpdir=%s", cfg.tmp);
    snprintf(o_out, sizeof o_out, "-Dglossy.out=%s", cfg.outf);
    snprintf(o_err, sizeof o_err, "-XX:ErrorFile=%s/hs_err.log", cfg.tmp);

    memset(opts, 0, sizeof opts);
    n = 0;
    opts[n++].optionString = o_cp;
    opts[n++].optionString = o_home;
    opts[n++].optionString = o_xmx;
    opts[n++].optionString = o_tmp;
    opts[n++].optionString = o_out;
    opts[n++].optionString = o_err;
    opts[n++].optionString = (char *) "-Xshare:off";
    opts[n++].optionString = (char *) "-XX:+UseSerialGC";
    opts[n++].optionString = (char *) "-Xrs";
    snprintf(optbuf, sizeof optbuf, "%s", cfg.opts);
    for (tok = strtok_r(optbuf, "\n", &save); tok && n < 54; tok = strtok_r(NULL, "\n", &save)) {
        if (*tok) opts[n++].optionString = tok;
    }

    memset(&args, 0, sizeof args);
    args.version = 0x00010008;
    args.nOptions = n;
    args.options = opts;
    args.ignoreUnrecognized = JNI_FALSE;

    rc = create_vm(&g_vm, (void **) &g_env, &args);
    say(j, "JNI_CreateJavaVM -> %d (%s), %d options\n", (int) rc, rc_name(rc), n);
    if (rc != 0) { g_env = NULL; g_vm_failed = 1; return 0; }
    return 1;
}

static jobjectArray make_args(JNIEnv *env, const char *s) {
    jclass str = (*env)->FindClass(env, "java/lang/String");
    char *c1 = strdup(s), *c2 = strdup(s), *tok, *save = NULL;
    int n = 0, i = 0;
    jobjectArray arr;
    for (tok = strtok_r(c1, "\n", &save); tok; tok = strtok_r(NULL, "\n", &save)) n++;
    arr = (*env)->NewObjectArray(env, n, str, NULL);
    save = NULL;
    for (tok = strtok_r(c2, "\n", &save); tok && i < n; tok = strtok_r(NULL, "\n", &save)) {
        jstring js = (*env)->NewStringUTF(env, tok);
        (*env)->SetObjectArrayElement(env, arr, i++, js);
        (*env)->DeleteLocalRef(env, js);
    }
    free(c1);
    free(c2);
    return arr;
}

static void run_job(Job *j) {
    JNIEnv *env;
    jclass nc, cls;
    jmethodID mid;
    jobjectArray arr;
    int reg;

    if (!ensure_vm(j)) return;
    env = g_env;

    nc = (*env)->FindClass(env, "dev/glossy/GlossyNative");
    if (nc) {
        reg = glossy_register_natives(env);
        say(j, "registered %d native methods\n", reg);
    } else {
        (*env)->ExceptionClear(env);
    }

    cls = (*env)->FindClass(env, j->main_class);
    if (!cls) { say(j, "class %s not found\n", j->main_class); (*env)->ExceptionDescribe(env); (*env)->ExceptionClear(env); return; }
    mid = (*env)->GetStaticMethodID(env, cls, "main", "([Ljava/lang/String;)V");
    if (!mid) { say(j, "main() not found\n"); (*env)->ExceptionClear(env); return; }
    arr = make_args(env, j->args);
    (*env)->CallStaticVoidMethod(env, cls, mid, arr);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
        say(j, "Java threw an exception (see inproc.log)\n");
    } else {
        say(j, "main() returned normally\n");
    }
}

static void *jvm_thread(void *arg) {
    Job *j;
    (void) arg;
    pthread_mutex_lock(&jm);
    for (;;) {
        while (!g_job) pthread_cond_wait(&jcv, &jm);
        j = g_job;
        pthread_mutex_unlock(&jm);
        run_job(j);
        pthread_mutex_lock(&jm);
        j->done = 1;
        g_job = NULL;
        pthread_cond_broadcast(&jdone);
    }
    return NULL;
}

static void copy(JNIEnv *env, jstring s, char *dst, size_t cap) {
    const char *u = s ? (*env)->GetStringUTFChars(env, s, NULL) : NULL;
    snprintf(dst, cap, "%s", u ? u : "");
    if (u) (*env)->ReleaseStringUTFChars(env, s, u);
}

JNIEXPORT jstring JNICALL
Java_dev_glossy_core_Native_run(JNIEnv *env, jclass cls, jstring jbase, jstring jorder, jstring jjdk,
                                jstring jjar, jstring jmain, jstring jlog, jstring jtmp, jstring jout,
                                jint heapMb, jstring jargs, jstring jopts) {
    Job *j = (Job *) calloc(1, sizeof(Job));
    jstring r;
    pthread_attr_t at;
    pthread_t t;

    copy(env, jmain, j->main_class, sizeof j->main_class);
    copy(env, jargs, j->args, sizeof j->args);
    pthread_mutex_lock(&jm);
    if (g_job) {
        pthread_mutex_unlock(&jm);
        free(j);
        return (*env)->NewStringUTF(env, "JVM is busy with another job\n");
    }
    copy(env, jbase, cfg.base, sizeof cfg.base);
    copy(env, jorder, cfg.order, sizeof cfg.order);
    copy(env, jjdk, cfg.jdk, sizeof cfg.jdk);
    copy(env, jjar, cfg.jar, sizeof cfg.jar);
    copy(env, jlog, cfg.logf, sizeof cfg.logf);
    copy(env, jtmp, cfg.tmp, sizeof cfg.tmp);
    copy(env, jout, cfg.outf, sizeof cfg.outf);
    copy(env, jopts, cfg.opts, sizeof cfg.opts);
    cfg.heap = (int) heapMb;
    if (!g_thread_started) {
        pthread_attr_init(&at);
        pthread_attr_setstacksize(&at, 8 * 1024 * 1024);
        pthread_create(&t, &at, jvm_thread, NULL);
        pthread_detach(t);
        g_thread_started = 1;
    }
    g_job = j;
    pthread_cond_signal(&jcv);
    while (!j->done) pthread_cond_wait(&jdone, &jm);
    pthread_mutex_unlock(&jm);
    r = (*env)->NewStringUTF(env, j->result);
    free(j);
    return r;
}
