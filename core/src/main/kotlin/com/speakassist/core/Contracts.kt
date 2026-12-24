package com.speakassist.core

import kotlinx.coroutines.flow.Flow

const val SAMPLE_RATE = 16_000
/** Tamaño de bloque que exige Silero VAD a 16 kHz (32 ms). */
const val FRAME = 512

/** Fuente de audio mono a 16 kHz en bloques de [FRAME] muestras. Recolectar abre el micrófono; cancelar lo cierra. */
fun interface AudioSource { fun frames(): Flow<FloatArray> }

interface VoiceActivityDetector {
    fun probability(frame: FloatArray): Float
    fun reset()
}

data class Transcript(
    val text: String,
    val language: Language?,
    /** Probabilidad media de los tokens. Es un indicio del motor, no una medida de exactitud. */
    val tokenConfidence: Float,
    val noSpeech: Float,
    val processingMs: Long,
)

interface SpeechRecognizer {
    /** [language] nulo = detección automática, limitada a [candidates] si no está vacío. Cancelable. */
    suspend fun transcribe(pcm: FloatArray, language: Language?, prompt: String = "", partial: Boolean = false, candidates: Set<Language> = emptySet()): Transcript
}

/** Fragmento de un prompt. [trusted] = false impide que el texto se interprete como token de control. */
data class PromptPart(val text: String, val trusted: Boolean)

enum class LlmTask { TO_NATIVE, TO_TARGET, REPLY, CORRECT }

data class LlmRequest(
    val task: LlmTask,
    val prefix: List<PromptPart>,
    val rest: List<PromptPart>,
    val grammar: String,
    val maxTokens: Int,
    val temperature: Float = 0f,
)

data class LlmStats(
    val promptTokens: Int, val cachedTokens: Int, val promptMs: Double, val firstTokenMs: Double,
    val generatedTokens: Int, val generationMs: Double, val stop: Stop,
) {
    enum class Stop { END, LIMIT, CANCELLED, RECEIVER }
    val tokensPerSecond: Double get() = if (generationMs > 0) generatedTokens * 1000.0 / generationMs else 0.0
}

interface LanguageModel {
    val template: ChatTemplate
    /** [onText] recibe todo el texto acumulado hasta el momento. Cancelable. */
    suspend fun generate(request: LlmRequest, onText: (String) -> Unit): LlmStats
}

sealed interface SpeakResult {
    data class Played(val firstAudioMs: Long) : SpeakResult
    /** No hay auriculares: no se reproduce por el altavoz sin permiso. */
    data object NoPrivateOutput : SpeakResult
    data class Unavailable(val reason: String) : SpeakResult
}

interface SpeechSynthesizer {
    /** Suspende hasta terminar la reproducción; cancelar la detiene de inmediato. */
    suspend fun speak(text: String, language: Language, onStart: () -> Unit = {}): SpeakResult
    /** true si lo reproducido puede volver a entrar por el micrófono (altavoz). */
    fun mayLeakToMicrophone(): Boolean
}
