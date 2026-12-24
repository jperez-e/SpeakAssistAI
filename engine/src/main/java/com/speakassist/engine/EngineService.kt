package com.speakassist.engine

import android.app.Service
import android.content.Intent
import android.os.Debug
import android.os.IBinder
import android.os.Process
import android.os.SharedMemory
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Proceso ":engine": el único que carga código nativo de IA. Si falla, Android lo cierra a él y la interfaz sigue viva.
 * Al arrancar no carga nada; todo ocurre bajo petición explícita y queda anotado en [Journal].
 */
class EngineService : Service() {
    private enum class Kind { VAD, ASR, LLM }
    private class Item(val kind: Kind, val ptr: Long)

    private val items = ConcurrentHashMap<Long, Item>()
    /** Identificadores propios: un puntero de un proceso anterior nunca se acepta como válido. */
    private val ids = AtomicLong(System.nanoTime() and 0xFFFFFFFFFFFL shl 8)
    private var info: String? = null

    override fun onCreate() { super.onCreate(); Journal.open(this, engine = true) }
    override fun onBind(intent: Intent?): IBinder = binder

    /** Sin clientes no hay nada que conservar: salir devuelve de inmediato toda la memoria de los modelos. */
    override fun onDestroy() {
        super.onDestroy()
        Journal.note("Proceso de IA cerrado de forma ordenada")
        Runtime.getRuntime().halt(0)
    }

    private fun ptr(h: Long, kind: Kind): Long = (items[h] ?: throw IllegalStateException("El motor ya no está cargado")).also { check(it.kind == kind) }.ptr

    private fun put(kind: Kind, ptr: Long): Long { if (ptr == 0L) return 0; val id = ids.incrementAndGet(); items[id] = Item(kind, ptr); return id }

    /** Binder solo transporta algunos tipos de excepción: el resto se convierte conservando el mensaje. */
    private inline fun <T> safe(block: () -> T): T = try { block() } catch (e: IllegalStateException) { throw e } catch (e: Throwable) { throw IllegalStateException("${e.javaClass.simpleName}: ${e.message}") }

    private val binder = object : INativeEngine.Stub() {
        override fun pid() = Process.myPid()
        override fun pssKb() = Debug.getPss()
        override fun quit() = this@EngineService.onDestroy()

        @Synchronized override fun init(): String = safe {
            info?.let { return it }
            Journal.stage("Cargar bibliotecas nativas (libspeakassist, llama, whisper, ggml)") { System.loadLibrary("speakassist") }
            Journal.stage("Instalar el registro de fallos nativos") { NativeLib.nStart(File(noBackupFilesDir, CRASH_FILE).path.toByteArray()) }
            val caps = NativeLib.nCaps()
            val dir = File(applicationInfo.nativeLibraryDir)
            val version = packageManager.getPackageInfo(packageName, 0).longVersionCode.toString()
            // En x86_64 (emulador) hay una sola biblioteca de CPU.
            val name = if (File(dir, CpuVariant.BASE.file).exists()) CpuVariant.choose(caps[0], caps[1], BlockedVariants(noBackupFilesDir, version).read()).file else "libggml-cpu.so"
            Journal.stage("$VARIANT_STAGE$name (hwcap=${caps[0].toString(16)}, hwcap2=${caps[1].toString(16)})") {
                check(NativeLib.nLoadBackend(File(dir, name).path.toByteArray()) > 0) { "No se pudo cargar la biblioteca de cálculo $name" }
            }
            "Biblioteca $name | ${Journal.stage("Consultar las funciones de la CPU") { NativeLib.nSystemInfo() }}".also { info = it }
        }

        override fun vadLoad(path: String) = safe { init(); put(Kind.VAD, Journal.stage("Cargar detector de voz (${File(path).name})") { NativeLib.nVadLoad(path.toByteArray()) }) }
        override fun vadReset(h: Long) = safe { NativeLib.nVadReset(ptr(h, Kind.VAD)) }
        private var vadTried = false
        override fun vadProcess(h: Long, pcm: FloatArray): Float = safe {
            // 31 bloques por segundo: solo se anota el primero.
            if (vadTried) NativeLib.nVadProcess(ptr(h, Kind.VAD), pcm)
            else Journal.stage("Primera inferencia del detector de voz") { NativeLib.nVadProcess(ptr(h, Kind.VAD), pcm) }.also { vadTried = true }
        }

        override fun asrLoad(path: String) = safe { init(); put(Kind.ASR, Journal.stage("Cargar Whisper (${File(path).name})") { NativeLib.nAsrLoad(path.toByteArray()) }) }
        override fun asrTranscribe(h: Long, pcm: SharedMemory, samples: Int, lang: String, threads: Int, audioCtx: Int, prompt: String, maxTokens: Int): ByteArray? = safe {
            val audio = FloatArray(samples)
            pcm.use { m -> val b = m.mapReadOnly(); try { b.order(ByteOrder.nativeOrder()).asFloatBuffer().get(audio) } finally { SharedMemory.unmap(b) } }
            Journal.stage("Inferencia de Whisper ($threads hilos, contexto $audioCtx)", durable = false) {
                NativeLib.nAsrTranscribe(ptr(h, Kind.ASR), audio, lang.toByteArray(), threads, audioCtx, prompt.toByteArray(), maxTokens)
            }
        }

        override fun llmLoad(path: String, nCtx: Int, threads: Int, batchThreads: Int) = safe {
            init(); put(Kind.LLM, Journal.stage("Cargar modelo conversacional (${File(path).name}, $threads hilos)") { NativeLib.nLlmLoad(path.toByteArray(), nCtx, threads, batchThreads) })
        }
        override fun llmThreads(h: Long, threads: Int, batchThreads: Int) = safe { NativeLib.nLlmThreads(ptr(h, Kind.LLM), threads, batchThreads) }
        override fun llmGenerate(h: Long, segs: Array<String>, trusted: BooleanArray, nPrefix: Int, grammar: String, maxTokens: Int, temp: Float, seed: Int, cb: IPieces): DoubleArray? = safe {
            Journal.stage(if (maxTokens == 0) "Preparar instrucciones del modelo conversacional" else "Inferencia del modelo conversacional", durable = maxTokens == 0) {
                NativeLib.nLlmGenerate(ptr(h, Kind.LLM), Array(segs.size) { segs[it].toByteArray() }, trusted, nPrefix, grammar.toByteArray(), maxTokens, temp, seed) { b ->
                    runCatching { cb.onPiece(b) }.isSuccess
                }
            }
        }

        override fun cancel(h: Long, v: Boolean) = safe {
            val i = items[h] ?: return
            when (i.kind) { Kind.ASR -> NativeLib.nAsrCancel(i.ptr, v); Kind.LLM -> NativeLib.nLlmCancel(i.ptr, v); Kind.VAD -> Unit }
        }
        override fun free(h: Long) = safe {
            val i = items.remove(h) ?: return
            Journal.stage("Liberar ${i.kind}", durable = false) { when (i.kind) { Kind.ASR -> NativeLib.nAsrFree(i.ptr); Kind.LLM -> NativeLib.nLlmFree(i.ptr); Kind.VAD -> NativeLib.nVadFree(i.ptr) } }
        }
    }

    companion object {
        const val CRASH_FILE = "senal-nativa.txt"
        const val VARIANT_STAGE = "Cargar variante de CPU "
    }
}
