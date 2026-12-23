#include "jni_util.h"
#include "ggml-backend.h"
#include "llama.h"
#include "whisper.h"
#include <mutex>

static void log_cb(ggml_log_level level, const char * text, void *) {
    // Solo avisos y errores: los registros detallados podrían incluir contenido.
    if (level == GGML_LOG_LEVEL_ERROR) LOGE("%s", text);
    else if (level == GGML_LOG_LEVEL_WARN) __android_log_print(ANDROID_LOG_WARN, SA_TAG, "%s", text);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_speakassist_engine_NativeLib_nInit(JNIEnv * env, jclass, jstring dir) {
    static std::once_flag once;
    const char * d = env->GetStringUTFChars(dir, nullptr);
    std::string path = d ? d : "";
    env->ReleaseStringUTFChars(dir, d);
    std::call_once(once, [&] {
        ggml_log_set(log_cb, nullptr);
        llama_log_set(log_cb, nullptr);
        whisper_log_set(log_cb, nullptr);
        ggml_backend_load_all_from_path(path.c_str());
        llama_backend_init();
    });
    return (jint) ggml_backend_dev_count();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_speakassist_engine_NativeLib_nSystemInfo(JNIEnv * env, jclass) {
    std::string s;
    for (size_t i = 0; i < ggml_backend_reg_count(); i++) {
        ggml_backend_reg_t reg = ggml_backend_reg_get(i);
        s += ggml_backend_reg_name(reg);
        s += ": ";
        auto get = (ggml_backend_get_features_t) ggml_backend_reg_get_proc_address(reg, "ggml_backend_get_features");
        if (get) for (auto * f = get(reg); f && f->name; f++) { s += f->name; s += "="; s += f->value; s += " "; }
    }
    s += "| llama.cpp " + std::string(llama_version()) + " | whisper.cpp " + whisper_version();
    return env->NewStringUTF(s.c_str());
}
