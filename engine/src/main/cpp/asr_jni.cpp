#include "jni_util.h"
#include "whisper.h"
#include <atomic>
#include <algorithm>
#include <cstdio>
#include <vector>

namespace {
struct Asr {
    whisper_context * ctx = nullptr;
    std::atomic<bool> cancel{false};
};
struct Vad { whisper_vad_context * ctx = nullptr; };
bool abort_cb(void * p) { return static_cast<Asr *>(p)->cancel.load(); }

// El idioma más probable entre los de la conversación ("es,pt"): sin este límite, dos lenguas parecidas acaban en una tercera.
int pick_language(whisper_context * ctx, whisper_full_params p, const std::vector<float> & pcm, const std::string & codes, int threads) {
    // whisper_lang_auto_detect usa el audio_ctx de la llamada anterior (30 s en la primera). Esta pasada calcula el
    // espectrograma, fija el de esta frase y se detiene antes de codificar.
    p.language = "en";
    p.encoder_begin_callback = [](whisper_context *, whisper_state *, void *) { return false; };
    whisper_full(ctx, p, pcm.data(), (int) pcm.size());
    std::vector<float> probs((size_t) whisper_lang_max_id() + 1, 0.0f);
    if (whisper_lang_auto_detect(ctx, 0, threads, probs.data()) < 0) return -1;
    int best = -1;
    for (size_t at = 0; at < codes.size();) {
        const size_t end = std::min(codes.find(',', at), codes.size());
        const int id = whisper_lang_id(codes.substr(at, end - at).c_str());
        if (id >= 0 && (best < 0 || probs[(size_t) id] > probs[(size_t) best])) best = id;
        at = end + 1;
    }
    return best;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_speakassist_engine_NativeLib_nAsrLoad(JNIEnv * env, jclass, jbyteArray jpath) {
    const std::string path = bytes_to_string(env, jpath);
    auto p = whisper_context_default_params();
    p.use_gpu = false;
    try {
        whisper_context * ctx = whisper_init_from_file_with_params(path.c_str(), p);
        if (!ctx) return 0;
        auto * a = new Asr();
        a->ctx = ctx;
        return reinterpret_cast<jlong>(a);
    } catch (const std::exception & e) { throw_java(env, e.what()); return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_speakassist_engine_NativeLib_nAsrFree(JNIEnv *, jclass, jlong h) {
    auto * a = reinterpret_cast<Asr *>(h);
    if (!a) return;
    whisper_free(a->ctx);
    delete a;
}

extern "C" JNIEXPORT void JNICALL
Java_com_speakassist_engine_NativeLib_nAsrCancel(JNIEnv *, jclass, jlong h, jboolean v) {
    if (h) reinterpret_cast<Asr *>(h)->cancel = v;
}

// Devuelve "idioma\nprobMediaTokens\nprobSinVoz\nt0ms\nt1ms\ntexto" o null si se canceló.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_speakassist_engine_NativeLib_nAsrTranscribe(JNIEnv * env, jclass, jlong h, jfloatArray jpcm, jbyteArray jlang,
                                                     jint threads, jint audioCtx, jbyteArray jprompt, jint maxTokens) {
    auto * a = reinterpret_cast<Asr *>(h);
    if (!a) { throw_java(env, "ASR no cargado"); return nullptr; }
    std::string lang = bytes_to_string(env, jlang);
    const std::string prompt = bytes_to_string(env, jprompt);
    std::vector<float> pcm((size_t) env->GetArrayLength(jpcm));
    env->GetFloatArrayRegion(jpcm, 0, (jsize) pcm.size(), pcm.data());

    auto p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.no_context = true;
    p.single_segment = false;
    p.print_progress = p.print_realtime = p.print_timestamps = p.print_special = false;
    p.language = lang.c_str();
    p.audio_ctx = audioCtx;
    p.max_tokens = maxTokens;
    p.suppress_blank = true;
    p.suppress_nst = true;
    p.greedy.best_of = 1;
    p.temperature_inc = 0.0f;   // sin reintentos: acotan la latencia; la calidad se filtra en Kotlin
    if (!prompt.empty()) p.initial_prompt = prompt.c_str();
    p.abort_callback = abort_cb;
    p.abort_callback_user_data = a;

    try {
        if (lang.find(',') != std::string::npos) {
            const int id = pick_language(a->ctx, p, pcm, lang, threads);
            if (a->cancel.load()) return nullptr;
            lang = id >= 0 ? whisper_lang_str(id) : "auto";
            p.language = lang.c_str();
        }
        const int rc = whisper_full(a->ctx, p, pcm.data(), (int) pcm.size());
        if (a->cancel.load()) return nullptr;
        if (rc != 0) { throw_java(env, "whisper_full devolvió un error"); return nullptr; }
        std::string text;
        double sum = 0; int cnt = 0; float nsp = 0;
        const int n = whisper_full_n_segments(a->ctx);
        const int eot = whisper_token_eot(a->ctx);
        for (int i = 0; i < n; i++) {
            text += whisper_full_get_segment_text(a->ctx, i);
            nsp = std::max(nsp, whisper_full_get_segment_no_speech_prob(a->ctx, i));
            for (int t = 0; t < whisper_full_n_tokens(a->ctx, i); t++) {
                if (whisper_full_get_token_id(a->ctx, i, t) >= eot) continue;
                sum += whisper_full_get_token_p(a->ctx, i, t); cnt++;
            }
        }
        const long long t0 = n ? whisper_full_get_segment_t0(a->ctx, 0) * 10 : 0;
        const long long t1 = n ? whisper_full_get_segment_t1(a->ctx, n - 1) * 10 : 0;
        const char * l = whisper_lang_str(whisper_full_lang_id(a->ctx));
        char head[128];
        std::snprintf(head, sizeof(head), "%s\n%d\n%d\n%lld\n%lld\n", l ? l : "", cnt ? (int) (1000 * sum / cnt) : 0, (int) (1000 * nsp), t0, t1);
        return string_to_bytes(env, head + text);
    } catch (const std::exception & e) { throw_java(env, e.what()); return nullptr; }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_speakassist_engine_NativeLib_nVadLoad(JNIEnv * env, jclass, jbyteArray jpath) {
    const std::string path = bytes_to_string(env, jpath);
    auto p = whisper_vad_default_context_params();
    p.n_threads = 1;
    p.use_gpu = false;
    try {
        auto * ctx = whisper_vad_init_from_file_with_params(path.c_str(), p);
        return ctx ? reinterpret_cast<jlong>(new Vad{ctx}) : 0;
    } catch (const std::exception & e) { throw_java(env, e.what()); return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_speakassist_engine_NativeLib_nVadFree(JNIEnv *, jclass, jlong h) {
    auto * v = reinterpret_cast<Vad *>(h);
    if (!v) return;
    whisper_vad_free(v->ctx);
    delete v;
}

extern "C" JNIEXPORT void JNICALL
Java_com_speakassist_engine_NativeLib_nVadReset(JNIEnv *, jclass, jlong h) {
    if (h) whisper_vad_reset_state(reinterpret_cast<Vad *>(h)->ctx);
}

// Probabilidad de voz del bloque (512 muestras a 16 kHz), conservando el estado del LSTM.
extern "C" JNIEXPORT jfloat JNICALL
Java_com_speakassist_engine_NativeLib_nVadProcess(JNIEnv * env, jclass, jlong h, jfloatArray jpcm) {
    auto * v = reinterpret_cast<Vad *>(h);
    if (!v) { throw_java(env, "VAD no cargado"); return 0; }
    std::vector<float> pcm((size_t) env->GetArrayLength(jpcm));
    env->GetFloatArrayRegion(jpcm, 0, (jsize) pcm.size(), pcm.data());
    if (!whisper_vad_detect_speech_no_reset(v->ctx, pcm.data(), (int) pcm.size())) return -1.0f;
    const int n = whisper_vad_n_probs(v->ctx);
    const float * pr = whisper_vad_probs(v->ctx);
    float m = 0;
    for (int i = 0; i < n; i++) m = std::max(m, pr[i]);
    return m;
}
