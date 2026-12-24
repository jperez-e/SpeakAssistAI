#include "jni_util.h"
#include "ggml-backend.h"
#include "llama.h"
#include "whisper.h"
#include <android/set_abort_message.h>
#include <atomic>
#include <cstring>
#include <fcntl.h>
#include <mutex>
#include <signal.h>
#include <sys/auxv.h>
#include <sys/syscall.h>
#include <ucontext.h>
#include <unistd.h>

static void log_cb(ggml_log_level level, const char * text, void *) {
    // Solo avisos y errores: los registros detallados podrían incluir contenido.
    if (level == GGML_LOG_LEVEL_ERROR) LOGE("%s", text);
    else if (level == GGML_LOG_LEVEL_WARN) __android_log_print(ANDROID_LOG_WARN, SA_TAG, "%s", text);
}

// ---------- Registro de fallos nativos ----------
// Última red: deja constancia de la señal aunque Android no conserve el volcado. Solo usa llamadas al sistema.
static int g_crash_fd = -1;
static const int SIGNALS[] = { SIGSEGV, SIGILL, SIGABRT, SIGBUS, SIGFPE, SIGSYS, SIGTRAP };
static struct sigaction g_old[NSIG];

static char * put_hex(char * p, unsigned long long v) {
    char t[17]; int n = 0;
    do { t[n++] = "0123456789abcdef"[v & 15]; v >>= 4; } while (v);
    while (n) *p++ = t[--n];
    return p;
}

static void write_maps(uintptr_t pc, uintptr_t lr) {
    const int fd = open("/proc/self/maps", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return;
    static char buf[4096]; static char line[512];
    size_t len = 0; ssize_t n;
    while ((n = read(fd, buf, sizeof(buf))) > 0) for (ssize_t i = 0; i < n; i++) {
        if (len < sizeof(line) - 1) line[len++] = buf[i];
        if (buf[i] != '\n') continue;
        uintptr_t a = 0, b = 0; size_t k = 0;
        auto hex = [&](uintptr_t & v) { for (; k < len; k++) { const char c = line[k]; if (c >= '0' && c <= '9') v = v * 16 + (c - '0'); else if (c >= 'a' && c <= 'f') v = v * 16 + (c - 'a' + 10); else break; } };
        hex(a); k++; hex(b);
        if ((pc >= a && pc < b) || (lr >= a && lr < b)) { line[len - 1] = '\n'; (void) !write(g_crash_fd, line, len); }
        len = 0;
    }
    close(fd);
}

static void on_signal(int sig, siginfo_t * info, void * uc) {
    static std::atomic_flag once = ATOMIC_FLAG_INIT;
    if (!once.test_and_set() && g_crash_fd >= 0) {
        uintptr_t pc = 0, lr = 0;
#if defined(__aarch64__)
        const auto & m = static_cast<ucontext_t *>(uc)->uc_mcontext;
        pc = m.pc; lr = m.regs[30] & 0x00ffffffffffffffULL;
#elif defined(__x86_64__)
        pc = (uintptr_t) static_cast<ucontext_t *>(uc)->uc_mcontext.gregs[REG_RIP];
#endif
        char b[160]; char * p = b;
        const unsigned long long v[] = { (unsigned long long) getpid(), (unsigned long long) sig, (unsigned long long) (unsigned) info->si_code, (unsigned long long) info->si_addr, pc, lr };
        *p++ = '#';
        for (auto x : v) { *p++ = ' '; p = put_hex(p, x); }
        *p++ = '\n';
        (void) !write(g_crash_fd, b, (size_t) (p - b));
        write_maps(pc, lr);
    }
    // Se devuelve el control a Android, que genera su propio volcado.
    sigaction(sig, &g_old[sig], nullptr);
    if (info->si_code <= 0) syscall(SYS_rt_tgsigqueueinfo, getpid(), gettid(), sig, info);
}

static void on_abort(const char * msg) {
    LOGE("%s", msg);
    if (g_crash_fd >= 0) { (void) !write(g_crash_fd, "! ", 2); (void) !write(g_crash_fd, msg, strnlen(msg, 400)); (void) !write(g_crash_fd, "\n", 1); }
    android_set_abort_message(msg);
}

extern "C" JNIEXPORT void JNICALL
Java_com_speakassist_engine_NativeLib_nStart(JNIEnv * env, jclass, jbyteArray jcrash) {
    static std::once_flag once;
    const std::string path = bytes_to_string(env, jcrash);
    try {
        std::call_once(once, [&] {
            g_crash_fd = open(path.c_str(), O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0600);
            for (int s : SIGNALS) {
                struct sigaction sa {};
                sa.sa_sigaction = on_signal;
                sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
                sigaction(s, &sa, &g_old[s]);
            }
            ggml_set_abort_callback(on_abort);
            ggml_log_set(log_cb, nullptr);
            llama_log_set(log_cb, nullptr);
            whisper_log_set(log_cb, nullptr);
        });
    } catch (const std::exception & e) { throw_java(env, e.what()); }
}

// HWCAP y HWCAP2 del núcleo. No ejecuta instrucciones opcionales.
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_speakassist_engine_NativeLib_nCaps(JNIEnv * env, jclass) {
    const jlong v[2] = { (jlong) getauxval(AT_HWCAP), (jlong) getauxval(AT_HWCAP2) };
    jlongArray a = env->NewLongArray(2);
    if (a) env->SetLongArrayRegion(a, 0, 2, v);
    return a;
}

// Carga una única variante de CPU, ya elegida: ggml no prueba las demás.
extern "C" JNIEXPORT jint JNICALL
Java_com_speakassist_engine_NativeLib_nLoadBackend(JNIEnv * env, jclass, jbyteArray jpath) {
    const std::string path = bytes_to_string(env, jpath);
    try {
        if (!ggml_backend_load(path.c_str())) return 0;
        llama_backend_init();
        return (jint) ggml_backend_dev_count();
    } catch (const std::exception & e) { throw_java(env, e.what()); return 0; }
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
