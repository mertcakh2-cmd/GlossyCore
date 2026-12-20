#ifndef GLOSSY_H
#define GLOSSY_H
#include <jni.h>
int glossy_register_natives(JNIEnv *env);
int glossy_register_gl(JNIEnv *env);
int glossy_register_gl_extra(JNIEnv *env);
void *glossy_gl_sym(const char *name);
#endif
