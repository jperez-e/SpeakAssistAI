#pragma once
#include <jni.h>
#include <android/log.h>
#include <string>
#include <stdexcept>

#define SA_TAG "SpeakAssistNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, SA_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, SA_TAG, __VA_ARGS__)

// Los textos cruzan JNI como byte[] UTF-8: NewStringUTF usa UTF-8 "modificado" y falla con emojis.
inline std::string bytes_to_string(JNIEnv * env, jbyteArray a) {
    if (!a) return {};
    const jsize n = env->GetArrayLength(a);
    std::string s((size_t) n, '\0');
    if (n > 0) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

inline jbyteArray string_to_bytes(JNIEnv * env, const std::string & s) {
    jbyteArray a = env->NewByteArray((jsize) s.size());
    if (a) env->SetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

inline void throw_java(JNIEnv * env, const char * msg) {
    if (env->ExceptionCheck()) return;
    jclass c = env->FindClass("java/lang/IllegalStateException");
    if (c) env->ThrowNew(c, msg);
}
