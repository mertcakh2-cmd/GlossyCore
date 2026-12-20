#include <jni.h>
#include <stdint.h>
#include <string.h>
#include "glossy.h"

static jstring x_getString(JNIEnv *e, jclass c, jint name) {
    static const unsigned char *(*fp)(unsigned int);
    const unsigned char *s;
    if (!fp) fp = (const unsigned char *(*)(unsigned int)) glossy_gl_sym("glGetString");
    if (!fp) return (*e)->NewStringUTF(e, "");
    s = fp((unsigned int) name);
    return (*e)->NewStringUTF(e, s ? (const char *) s : "");
}

static char *bufptr(JNIEnv *e, jobject b) { return b ? (char *) (*e)->GetDirectBufferAddress(e, b) : NULL; }

static void x_shaderSource(JNIEnv *e, jclass c, jint shader, jobject buf, jint len) {
    static void (*fp)(unsigned int, int, const char **, const int *);
    const char *arr[1];
    int l = len;
    char *p = bufptr(e, buf);
    if (!fp) fp = (void (*)(unsigned int, int, const char **, const int *)) glossy_gl_sym("glShaderSource");
    if (!fp || !p) return;
    arr[0] = p;
    fp((unsigned int) shader, 1, arr, &l);
}

static jint x_getUniformLocation(JNIEnv *e, jclass c, jint prog, jobject buf) {
    static int (*fp)(unsigned int, const char *);
    char *p = bufptr(e, buf);
    if (!fp) fp = (int (*)(unsigned int, const char *)) glossy_gl_sym("glGetUniformLocation");
    if (!fp || !p) return -1;
    return fp((unsigned int) prog, p);
}

static jint x_getAttribLocation(JNIEnv *e, jclass c, jint prog, jobject buf) {
    static int (*fp)(unsigned int, const char *);
    char *p = bufptr(e, buf);
    if (!fp) fp = (int (*)(unsigned int, const char *)) glossy_gl_sym("glGetAttribLocation");
    if (!fp || !p) return -1;
    return fp((unsigned int) prog, p);
}

static void x_bindAttribLocation(JNIEnv *e, jclass c, jint prog, jint idx, jobject buf) {
    static void (*fp)(unsigned int, unsigned int, const char *);
    char *p = bufptr(e, buf);
    if (!fp) fp = (void (*)(unsigned int, unsigned int, const char *)) glossy_gl_sym("glBindAttribLocation");
    if (!fp || !p) return;
    fp((unsigned int) prog, (unsigned int) idx, p);
}

static jint x_getInfoLog(JNIEnv *e, jclass c, jboolean program, jint obj, jobject buf, jint max) {
    static void (*fs)(unsigned int, int, int *, char *);
    static void (*fp)(unsigned int, int, int *, char *);
    int len = 0;
    char *p = bufptr(e, buf);
    if (!fs) fs = (void (*)(unsigned int, int, int *, char *)) glossy_gl_sym("glGetShaderInfoLog");
    if (!fp) fp = (void (*)(unsigned int, int, int *, char *)) glossy_gl_sym("glGetProgramInfoLog");
    if (!p) return 0;
    if (program) { if (!fp) return 0; fp((unsigned int) obj, max, &len, p); }
    else { if (!fs) return 0; fs((unsigned int) obj, max, &len, p); }
    return len;
}

int glossy_register_gl_extra(JNIEnv *env) {
    static const JNINativeMethod g11[] = {
        {"nGetString", "(I)Ljava/lang/String;", (void *) x_getString}
    };
    static const JNINativeMethod g20[] = {
        {"nShaderSource", "(ILjava/nio/ByteBuffer;I)V", (void *) x_shaderSource},
        {"nGetUniformLocation", "(ILjava/nio/ByteBuffer;)I", (void *) x_getUniformLocation},
        {"nGetAttribLocation", "(ILjava/nio/ByteBuffer;)I", (void *) x_getAttribLocation},
        {"nBindAttribLocation", "(IILjava/nio/ByteBuffer;)V", (void *) x_bindAttribLocation},
        {"nGetInfoLog", "(ZILjava/nio/ByteBuffer;I)I", (void *) x_getInfoLog}
    };
    jclass k;
    int n = 0;
    k = (*env)->FindClass(env, "org/lwjgl/opengl/GL11");
    if (k) { if ((*env)->RegisterNatives(env, k, g11, 1) == 0) n += 1; else (*env)->ExceptionClear(env); }
    else (*env)->ExceptionClear(env);
    k = (*env)->FindClass(env, "org/lwjgl/opengl/GL20");
    if (k) { if ((*env)->RegisterNatives(env, k, g20, 5) == 0) n += 5; else (*env)->ExceptionClear(env); }
    else (*env)->ExceptionClear(env);
    return n;
}
