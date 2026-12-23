package com.speakassist.engine

import android.content.Context
import com.speakassist.core.ChatTemplate
import com.speakassist.core.LanguageModel
import com.speakassist.core.Language
import com.speakassist.core.LlmRequest
import com.speakassist.core.LlmStats
import com.speakassist.core.SAMPLE_RATE
import com.speakassist.core.SpeechRecognizer
import com.speakassist.core.Transcript
import com.speakassist.core.Utf8Accumulator
import com.speakassist.core.VoiceActivityDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

/**
 * Un hilo dedicado por motor: los contextos nativos no admiten uso concurrente. La cancelación de la corrutina
 * activa una bandera nativa que interrumpe el cálculo en curso, y siempre se espera a que el nativo retorne
 * antes de liberar o reutilizar el contexto.
 */
abstract class NativeEngine internal constructor(name: String, protected var handle: Long, private val setCancel: (Long, Boolean) -> Unit, private val free: (Long) -> Unit) : Closeable {
    private val dispatcher = Executors.newSingleThreadExecutor { Thread(it, name) }.asCoroutineDispatcher()
    private val lock = Mutex()

    @OptIn(InternalCoroutinesApi::class)
    protected suspend fun <T> native(block: (Long) -> T): T = lock.withLock {
        val h = handle
        check(h != 0L) { "El motor ya se liberó" }
        setCancel(h, false)
        val watcher = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { if (it != null) setCancel(h, true) }
        try {
            withContext(dispatcher) { block(h) }
        } finally {
            watcher.dispose()
        }
    }

    override fun close() {
        val h = handle
        if (h == 0L) return
        setCancel(h, true)
        runBlocking { lock.withLock { withContext(dispatcher) { if (handle != 0L) { free(handle); handle = 0L } } } }
        dispatcher.close()
    }
}

class WhisperRecognizer private constructor(h: Long, @Volatile var threads: Int) :
    NativeEngine("whisper", h, NativeLib::nAsrCancel, NativeLib::nAsrFree), SpeechRecognizer {

    override suspend fun transcribe(pcm: FloatArray, language: Language?, prompt: String, partial: Boolean): Transcript {
        val start = System.nanoTime()
        // Whisper rechaza audios de menos de 1 s: se completa con silencio.
        val min = SAMPLE_RATE * 11 / 10
        val audio = if (pcm.size < min) pcm.copyOf(min) else pcm
        val raw = native { h ->
            NativeLib.nAsrTranscribe(h, audio, (language?.code ?: "auto").toByteArray(), threads, audioContext(audio.size), prompt.toByteArray(), maxTokens(pcm.size))
        }
        currentCoroutineContext().ensureActive()
        if (raw == null) throw CancellationException("Reconocimiento cancelado")
        val p = String(raw, Charsets.UTF_8).split('\n', limit = 6)
        return Transcript(p[5].trim(), Language.fromCode(p[0]), p[1].toInt() / 1000f, p[2].toInt() / 1000f, (System.nanoTime() - start) / 1_000_000)
    }

    companion object {
        /** El codificador procesa 30 s por defecto; se recorta a la duración real con margen (50 posiciones por segundo). */
        fun audioContext(samples: Int): Int {
            val needed = samples * 50 / SAMPLE_RATE + 128
            return ((needed + 63) / 64 * 64).coerceIn(512, 1500)
        }

        /** Nadie habla a más de unos 9 tokens por segundo: el límite corta los bucles antes de que cuesten segundos. */
        fun maxTokens(samples: Int): Int = (samples * 9 / SAMPLE_RATE + 14).coerceAtMost(200)

        fun load(context: Context, model: File, threads: Int): WhisperRecognizer {
            NativeLib.ensure(context)
            val h = NativeLib.nAsrLoad(model.absolutePath.toByteArray())
            check(h != 0L) { "El modelo de voz no se pudo cargar (archivo dañado o memoria insuficiente)" }
            return WhisperRecognizer(h, threads)
        }
    }
}

class LlamaModel private constructor(h: Long, override val template: ChatTemplate) :
    NativeEngine("llama", h, NativeLib::nLlmCancel, NativeLib::nLlmFree), LanguageModel {

    override suspend fun generate(request: LlmRequest, onText: (String) -> Unit): LlmStats {
        val segs = request.prefix + request.rest
        val acc = Utf8Accumulator()
        val r = native { h ->
            NativeLib.nLlmGenerate(
                h, Array(segs.size) { segs[it].text.toByteArray() }, BooleanArray(segs.size) { segs[it].trusted }, request.prefix.size,
                request.grammar.toByteArray(), request.maxTokens, request.temperature, 42,
            ) { bytes -> onText(acc.add(bytes)); true }
        }
        currentCoroutineContext().ensureActive()
        checkNotNull(r) { "La inferencia no devolvió resultados" }
        val stop = LlmStats.Stop.entries[r[6].toInt()]
        if (stop == LlmStats.Stop.CANCELLED) throw CancellationException("Generación cancelada")
        return LlmStats(r[0].toInt(), r[1].toInt(), r[2], r[3], r[4].toInt(), r[5], stop)
    }

    /** Evalúa el prefijo (instrucciones y perfil) para que la primera respuesta no pague ese coste. */
    suspend fun warmUp(request: LlmRequest) { generate(request.copy(rest = request.rest.take(1), maxTokens = 0)) {} }

    suspend fun setThreads(threads: Int, batchThreads: Int) = native { NativeLib.nLlmThreads(it, threads, batchThreads) }

    companion object {
        const val CONTEXT = 2048

        fun load(context: Context, model: File, template: ChatTemplate, threads: Int, batchThreads: Int): LlamaModel {
            NativeLib.ensure(context)
            val h = NativeLib.nLlmLoad(model.absolutePath.toByteArray(), CONTEXT, threads, batchThreads)
            check(h != 0L) { "El modelo de lenguaje no se pudo cargar (archivo dañado o memoria insuficiente)" }
            return LlamaModel(h, template)
        }
    }
}

/** Silero VAD incluido en el APK (885 KB, MIT). */
class SileroVad private constructor(private var handle: Long) : VoiceActivityDetector, Closeable {
    @Synchronized override fun probability(frame: FloatArray): Float {
        check(handle != 0L) { "El detector de voz ya se liberó" }
        return NativeLib.nVadProcess(handle, frame).also { check(it >= 0f) { "Falló el detector de voz" } }
    }

    @Synchronized override fun reset() { if (handle != 0L) NativeLib.nVadReset(handle) }
    @Synchronized override fun close() { if (handle != 0L) { NativeLib.nVadFree(handle); handle = 0L } }

    companion object {
        fun load(context: Context): SileroVad {
            NativeLib.ensure(context)
            val f = File(context.filesDir, "silero-v6.2.0.bin")
            if (!f.exists() || f.length() < 800_000) {
                val tmp = File(f.path + ".tmp")
                context.assets.open("silero-vad.bin").use { i -> tmp.outputStream().use { i.copyTo(it) } }
                check(tmp.renameTo(f)) { "No se pudo preparar el detector de voz" }
            }
            val h = NativeLib.nVadLoad(f.absolutePath.toByteArray())
            check(h != 0L) { "No se pudo cargar el detector de voz" }
            return SileroVad(h)
        }
    }
}
