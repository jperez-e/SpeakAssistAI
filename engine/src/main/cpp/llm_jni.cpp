#include "jni_util.h"
#include "llama.h"
#include "ggml.h"
#include <atomic>
#include <algorithm>
#include <memory>
#include <vector>

// Secuencia 0: generación en curso. Secuencias 1..N: prefijos (instrucciones y ejemplos de cada tarea) ya evaluados.
// Copiar k->0 evita reevaluar el prefijo y funciona también con arquitecturas híbridas/recurrentes,
// donde no se puede recortar una secuencia por la mitad.
namespace {
struct Llm {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    llama_batch_ext * batch = nullptr;
    int n_batch = 256;
    struct Slot { std::vector<llama_token> tokens; uint64_t used = 0; };
    Slot slots[4];
    uint64_t clock = 0;
    void clear() { llama_memory_clear(llama_get_memory(ctx), false); for (auto & s : slots) s = Slot(); }
    std::atomic<bool> cancel{false};
};
bool llm_abort(void * p) { return static_cast<Llm *>(p)->cancel.load(); }

std::vector<llama_token> tokenize(const llama_vocab * v, const std::string & s, bool special) {
    if (s.empty()) return {};
    std::vector<llama_token> out(s.size() + 8);
    int n = llama_tokenize(v, s.data(), (int) s.size(), out.data(), (int) out.size(), false, special);
    if (n < 0) {
        out.resize((size_t) -n);
        n = llama_tokenize(v, s.data(), (int) s.size(), out.data(), (int) out.size(), false, special);
    }
    if (n < 0) throw std::runtime_error("Error al tokenizar");
    out.resize((size_t) n);
    return out;
}

// 0 = bien, 2 = cancelado, otro = error.
int eval(Llm * m, const std::vector<llama_token> & t, int pos) {
    for (size_t i = 0; i < t.size(); i += (size_t) m->n_batch) {
        const size_t n = std::min(t.size() - i, (size_t) m->n_batch);
        llama_batch_ext_clear(m->batch);
        for (size_t k = 0; k < n; k++) {
            const int32_t idx = llama_batch_ext_add_token(m->batch, 0, t[i + k]);
            if (idx < 0) return -1;
            const llama_pos p = pos + (int) (i + k);
            llama_batch_ext_set_pos(m->batch, idx, &p);
            llama_batch_ext_set_output_logits(m->batch, idx, i + k + 1 == t.size());
        }
        const int rc = llama_process(m->ctx, LLAMA_PROCESS_TYPE_DECODE, m->batch);
        if (m->cancel.load()) return 2;
        if (rc != 0) return rc;
    }
    return 0;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_speakassist_engine_NativeLib_nLlmLoad(JNIEnv * env, jclass, jbyteArray jpath, jint nCtx, jint threads, jint batchThreads) {
    const std::string path = bytes_to_string(env, jpath);
    try {
        auto m = std::make_unique<Llm>();
        auto mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        m->model = llama_model_load_from_file(path.c_str(), mp);
        if (!m->model) return 0;
        auto cp = llama_context_default_params();
        cp.n_ctx = (uint32_t) nCtx;
        cp.n_batch = (uint32_t) m->n_batch;
        cp.n_ubatch = (uint32_t) m->n_batch;
        cp.n_seq_max = 5;
        cp.kv_unified = true;
        cp.n_threads = threads;
        cp.n_threads_batch = batchThreads;
        cp.no_perf = true;
        cp.abort_callback = llm_abort;
        cp.abort_callback_data = m.get();
        m->ctx = llama_init_from_model(m->model, cp);
        if (!m->ctx) { llama_model_free(m->model); return 0; }
        m->batch = llama_batch_ext_init(m->ctx);
        return reinterpret_cast<jlong>(m.release());
    } catch (const std::exception & e) { throw_java(env, e.what()); return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_speakassist_engine_NativeLib_nLlmFree(JNIEnv *, jclass, jlong h) {
    auto * m = reinterpret_cast<Llm *>(h);
    if (!m) return;
    llama_batch_ext_free(m->batch);
    llama_free(m->ctx);
    llama_model_free(m->model);
    delete m;
}

extern "C" JNIEXPORT void JNICALL
Java_com_speakassist_engine_NativeLib_nLlmCancel(JNIEnv *, jclass, jlong h, jboolean v) {
    if (h) reinterpret_cast<Llm *>(h)->cancel = v;
}

extern "C" JNIEXPORT void JNICALL
Java_com_speakassist_engine_NativeLib_nLlmThreads(JNIEnv *, jclass, jlong h, jint t, jint tb) {
    if (h) llama_set_n_threads(reinterpret_cast<Llm *>(h)->ctx, t, tb);
}

// segs[i] se tokeniza interpretando tokens de control solo si trusted[i]: el texto de terceros nunca
// puede cerrar su turno ni abrir uno de sistema. Los nPrefix primeros segmentos forman el prefijo en caché.
// Devuelve [tokensPrompt, tokensEnCaché, msPrompt, msPrimerToken, tokensGenerados, msGeneración, motivo]
// motivo: 0 fin natural, 1 límite de tokens, 2 cancelado, 3 detenido por el receptor.
extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_speakassist_engine_NativeLib_nLlmGenerate(JNIEnv * env, jclass, jlong h, jobjectArray segs, jbooleanArray trusted,
        jint nPrefix, jbyteArray jgrammar, jint maxTokens, jfloat temp, jint seed, jobject cb) {
    auto * m = reinterpret_cast<Llm *>(h);
    if (!m) { throw_java(env, "LLM no cargado"); return nullptr; }
    jclass cbCls = env->GetObjectClass(cb);
    jmethodID onPiece = env->GetMethodID(cbCls, "onPiece", "([B)Z");
    if (!onPiece) return nullptr;
    const std::string grammar = bytes_to_string(env, jgrammar);
    const llama_vocab * vocab = llama_model_get_vocab(m->model);
    auto mem = llama_get_memory(m->ctx);
    const int64_t t0 = ggml_time_us();
    int64_t tPrompt = t0, tFirst = 0;
    int nPrompt = 0, nCached = 0, nGen = 0, reason = 1;

    try {
        std::vector<llama_token> prefix, rest;
        if (llama_vocab_get_add_bos(vocab)) prefix.push_back(llama_vocab_bos(vocab));
        const jsize ns = env->GetArrayLength(segs);
        std::vector<jboolean> tr((size_t) ns);
        env->GetBooleanArrayRegion(trusted, 0, ns, tr.data());
        for (jsize i = 0; i < ns; i++) {
            auto jb = (jbyteArray) env->GetObjectArrayElement(segs, i);
            const auto tk = tokenize(vocab, bytes_to_string(env, jb), tr[(size_t) i]);
            env->DeleteLocalRef(jb);
            auto & dst = i < nPrefix ? prefix : rest;
            dst.insert(dst.end(), tk.begin(), tk.end());
        }
        nPrompt = (int) (prefix.size() + rest.size());
        // Las celdas del prefijo se comparten entre secuencias (KV unificado).
        if (nPrompt + maxTokens + 8 > (int) llama_n_ctx(m->ctx)) throw std::runtime_error("El contexto excede la ventana del modelo");

        llama_memory_seq_rm(mem, 0, -1, -1);
        int rc = 0;
        int slot = -1;
        // Los demás prefijos ocupan la misma ventana: se descartan los menos usados hasta que quepa esta petición.
        const auto makeRoom = [&](int keep) {
            for (;;) {
                size_t held = 0;
                int oldest = -1;
                for (int k = 0; k < 4; k++) {
                    if (k == keep || m->slots[k].tokens.empty()) continue;
                    held += m->slots[k].tokens.size();
                    if (oldest < 0 || m->slots[k].used < m->slots[oldest].used) oldest = k;
                }
                if (oldest < 0 || held + (size_t) (nPrompt + maxTokens + 8) <= (size_t) llama_n_ctx(m->ctx)) return;
                llama_memory_seq_rm(mem, oldest + 1, -1, -1);
                m->slots[oldest] = Llm::Slot();
            }
        };
        for (int k = 0; k < 4 && !prefix.empty(); k++) if (m->slots[k].tokens == prefix) slot = k;
        if (slot >= 0) {
            makeRoom(slot);
            llama_memory_seq_cp(mem, slot + 1, 0, -1, -1);
            nCached = (int) prefix.size();
        } else {
            slot = 0;
            makeRoom(-1);
            for (int k = 1; k < 4; k++) if (m->slots[k].used < m->slots[slot].used) slot = k;
            llama_memory_seq_rm(mem, slot + 1, -1, -1);
            m->slots[slot] = Llm::Slot();
            rc = eval(m, prefix, 0);
            if (rc == 0) {
                llama_memory_seq_cp(mem, 0, slot + 1, -1, -1);
                m->slots[slot].tokens = prefix;
            }
        }
        m->slots[slot].used = ++m->clock;
        if (rc == 0) rc = eval(m, rest, (int) prefix.size());
        tPrompt = ggml_time_us();
        if (rc == 2) reason = 2;
        else if (rc != 0) { m->clear(); throw std::runtime_error("Error de inferencia al evaluar el contexto"); }

        if (reason != 2 && maxTokens > 0) {
            std::unique_ptr<llama_sampler, void (*)(llama_sampler *)> smpl(
                llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
            if (!grammar.empty()) {
                auto * g = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
                if (!g) throw std::runtime_error("Gramática no válida");
                llama_sampler_chain_add(smpl.get(), g);
            }
            if (temp <= 0) llama_sampler_chain_add(smpl.get(), llama_sampler_init_greedy());
            else {
                llama_sampler_chain_add(smpl.get(), llama_sampler_init_top_k(40));
                llama_sampler_chain_add(smpl.get(), llama_sampler_init_top_p(0.9f, 1));
                llama_sampler_chain_add(smpl.get(), llama_sampler_init_temp(temp));
                llama_sampler_chain_add(smpl.get(), llama_sampler_init_dist((uint32_t) seed));
            }
            int pos = nPrompt;
            while (nGen < maxTokens) {
                if (m->cancel.load()) { reason = 2; break; }
                const llama_token tok = llama_sampler_sample(smpl.get(), m->ctx, -1);
                if (nGen == 0) tFirst = ggml_time_us();
                if (llama_vocab_is_eog(vocab, tok)) { reason = 0; break; }
                nGen++;
                char buf[256];
                const int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, false);
                if (n > 0) {
                    jbyteArray piece = string_to_bytes(env, std::string(buf, (size_t) n));
                    const jboolean go = env->CallBooleanMethod(cb, onPiece, piece);
                    env->DeleteLocalRef(piece);
                    if (env->ExceptionCheck()) return nullptr;
                    if (!go) { reason = 3; break; }
                }
                rc = eval(m, {tok}, pos++);
                if (rc == 2) { reason = 2; break; }
                if (rc != 0) throw std::runtime_error("Error de inferencia al generar");
            }
        }
    } catch (const std::exception & e) { throw_java(env, e.what()); return nullptr; }

    const int64_t tEnd = ggml_time_us();
    const double r[7] = {(double) nPrompt, (double) nCached, (tPrompt - t0) / 1000.0,
                         tFirst ? (tFirst - t0) / 1000.0 : 0.0, (double) nGen, (tEnd - tPrompt) / 1000.0, (double) reason};
    jdoubleArray out = env->NewDoubleArray(7);
    env->SetDoubleArrayRegion(out, 0, 7, r);
    return out;
}
