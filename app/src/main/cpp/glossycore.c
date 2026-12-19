#include <jni.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdarg.h>
#include <unistd.h>
#include <fcntl.h>

typedef jint (*create_vm_fn)(JavaVM **, void **, void *);

static char g_msg[16384];
static size_t g_len = 0;
static int g_created = 0;

static void say(const char *fmt, ...) {
    va_list ap;
    if (g_len >= sizeof(g_msg) - 1) return;
    va_start(ap, fmt);
    int n = vsnprintf(g_msg + g_len, sizeof(g_msg) - g_len, fmt, ap);
    va_end(ap);
    if (n > 0) g_len += (size_t) n;
    if (g_len >= sizeof(g_msg)) g_len = sizeof(g_msg) - 1;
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

static void do_run(const char *base, const char *order, const char *jdk, const char *jar,
                   const char *mainClass, const char *logf, const char *tmp, const char *outf, int heapMb) {
    g_len = 0;
    g_msg[0] = 0;

    if (g_created) {
        say("A JVM was already created in this app process. HotSpot allows one per process - restart the app to test again.\n");
        return;
    }

    int fd = open(logf, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) { dup2(fd, 1); dup2(fd, 2); close(fd); }
    setenv("HOME", base, 1);
    setenv("TMPDIR", tmp, 1);
    setenv("JAVA_HOME", jdk, 1);

    FILE *f = fopen(order, "r");
    if (!f) {
        say("no load order file: %s\n", order);
    } else {
        char line[1024];
        while (fgets(line, sizeof line, f)) {
            size_t n = strlen(line);
            while (n && (line[n - 1] == '\n' || line[n - 1] == '\r')) line[--n] = 0;
            if (!n) continue;
            char path[2048];
            snprintf(path, sizeof path, "%s/%s", base, line);
            void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
            if (h) say("ok   %s\n", line); else say("FAIL %s -> %s\n", line, dlerror());
        }
        fclose(f);
    }

    char jvmpath[2048];
    snprintf(jvmpath, sizeof jvmpath, "%s/lib/server/libjvm.so", jdk);
    void *jh = dlopen(jvmpath, RTLD_NOW | RTLD_LOCAL);
    if (!jh) { say("dlopen libjvm.so failed: %s\n", dlerror()); return; }
    say("libjvm.so loaded\n");
    create_vm_fn create_vm = (create_vm_fn) dlsym(jh, "JNI_CreateJavaVM");
    if (!create_vm) { say("JNI_CreateJavaVM not found in libjvm.so\n"); return; }

    char o_cp[2300], o_home[2300], o_xmx[64], o_tmp[2300], o_out[2300], o_err[2300];
    snprintf(o_cp, sizeof o_cp, "-Djava.class.path=%s", jar);
    snprintf(o_home, sizeof o_home, "-Djava.home=%s", jdk);
    snprintf(o_xmx, sizeof o_xmx, "-Xmx%dm", heapMb);
    snprintf(o_tmp, sizeof o_tmp, "-Djava.io.tmpdir=%s", tmp);
    snprintf(o_out, sizeof o_out, "-Dglossy.out=%s", outf);
    snprintf(o_err, sizeof o_err, "-XX:ErrorFile=%s/hs_err.log", tmp);

    JavaVMOption opts[12];
    int n = 0;
    opts[n++].optionString = o_cp;
    opts[n++].optionString = o_home;
    opts[n++].optionString = o_xmx;
    opts[n++].optionString = o_tmp;
    opts[n++].optionString = o_out;
    opts[n++].optionString = o_err;
    opts[n++].optionString = (char *) "-Xshare:off";
    opts[n++].optionString = (char *) "-XX:+UseSerialGC";
    opts[n++].optionString = (char *) "-Xrs";

    JavaVMInitArgs args;
    memset(&args, 0, sizeof args);
    args.version = JNI_VERSION_1_8;
    args.nOptions = n;
    args.options = opts;
    args.ignoreUnrecognized = JNI_FALSE;

    JavaVM *vm = NULL;
    JNIEnv *jenv = NULL;
    jint rc = create_vm(&vm, (void **) &jenv, &args);
    say("JNI_CreateJavaVM -> %d (%s)\n", (int) rc, rc_name(rc));
    if (rc != 0) return;
    g_created = 1;

    jclass cls = (*jenv)->FindClass(jenv, mainClass);
    if (!cls) { say("class %s not found\n", mainClass); (*jenv)->ExceptionDescribe(jenv); return; }
    jmethodID mid = (*jenv)->GetStaticMethodID(jenv, cls, "main", "([Ljava/lang/String;)V");
    if (!mid) { say("main() not found\n"); return; }
    jclass str = (*jenv)->FindClass(jenv, "java/lang/String");
    jobjectArray arr = (*jenv)->NewObjectArray(jenv, 0, str, NULL);
    (*jenv)->CallStaticVoidMethod(jenv, cls, mid, arr);
    if ((*jenv)->ExceptionCheck(jenv)) {
        (*jenv)->ExceptionDescribe(jenv);
        say("Java threw an exception (see log)\n");
    } else {
        say("main() returned normally\n");
    }
    say("The JVM stays alive in this process.\n");
}

JNIEXPORT jstring JNICALL
Java_dev_glossy_core_Native_run(JNIEnv *env, jclass cls, jstring jbase, jstring jorder, jstring jjdk,
                                jstring jjar, jstring jmain, jstring jlog, jstring jtmp, jstring jout, jint heapMb) {
    const char *base = (*env)->GetStringUTFChars(env, jbase, NULL);
    const char *order = (*env)->GetStringUTFChars(env, jorder, NULL);
    const char *jdk = (*env)->GetStringUTFChars(env, jjdk, NULL);
    const char *jar = (*env)->GetStringUTFChars(env, jjar, NULL);
    const char *mainClass = (*env)->GetStringUTFChars(env, jmain, NULL);
    const char *logf = (*env)->GetStringUTFChars(env, jlog, NULL);
    const char *tmp = (*env)->GetStringUTFChars(env, jtmp, NULL);
    const char *outf = (*env)->GetStringUTFChars(env, jout, NULL);

    do_run(base, order, jdk, jar, mainClass, logf, tmp, outf, (int) heapMb);

    (*env)->ReleaseStringUTFChars(env, jbase, base);
    (*env)->ReleaseStringUTFChars(env, jorder, order);
    (*env)->ReleaseStringUTFChars(env, jjdk, jdk);
    (*env)->ReleaseStringUTFChars(env, jjar, jar);
    (*env)->ReleaseStringUTFChars(env, jmain, mainClass);
    (*env)->ReleaseStringUTFChars(env, jlog, logf);
    (*env)->ReleaseStringUTFChars(env, jtmp, tmp);
    (*env)->ReleaseStringUTFChars(env, jout, outf);
    return (*env)->NewStringUTF(env, g_msg);
}
