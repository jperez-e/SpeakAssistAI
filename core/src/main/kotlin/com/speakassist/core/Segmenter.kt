package com.speakassist.core

data class SegmenterConfig(
    val startThreshold: Float = 0.5f,
    val endThreshold: Float = 0.35f,
    /** Bloques consecutivos con voz para confirmar el inicio. */
    val startFrames: Int = 3,
    /** Silencio que da por terminada la intervención. */
    val endSilenceMs: Int = 640,
    val preRollMs: Int = 320,
    val minSpeechMs: Int = 250,
    /** Límite duro: acota memoria y latencia. */
    val maxSpeechMs: Int = 20_000,
)

sealed interface SegmentEvent {
    data object SpeechStarted : SegmentEvent
    data class SpeechEnded(val pcm: FloatArray, val truncated: Boolean) : SegmentEvent
    /** Ruido demasiado breve para ser habla. */
    data object Discarded : SegmentEvent
}

/** Convierte probabilidades del VAD en intervenciones con histéresis, pre-roll y tamaño acotado. */
class Segmenter(private val cfg: SegmenterConfig = SegmenterConfig()) {
    private val preRoll = ArrayDeque<FloatArray>()
    private val speech = ArrayList<FloatArray>()
    private var run = 0
    private var silence = 0
    private var voiced = 0
    var speaking = false
        private set

    private val preRollFrames = framesOf(cfg.preRollMs)
    private val endFrames = framesOf(cfg.endSilenceMs)
    private val minFrames = framesOf(cfg.minSpeechMs)
    private val maxFrames = framesOf(cfg.maxSpeechMs)

    fun push(frame: FloatArray, probability: Float): SegmentEvent? {
        if (!speaking) {
            preRoll.addLast(frame)
            while (preRoll.size > preRollFrames + cfg.startFrames) preRoll.removeFirst()
            run = if (probability >= cfg.startThreshold) run + 1 else 0
            if (run < cfg.startFrames) return null
            speaking = true
            speech.clear(); speech.addAll(preRoll); preRoll.clear()
            voiced = run; silence = 0; run = 0
            return SegmentEvent.SpeechStarted
        }
        speech.add(frame)
        if (probability >= cfg.endThreshold) { silence = 0; voiced++ } else silence++
        if (silence >= endFrames) return finish(false)
        if (speech.size >= maxFrames) return finish(true)
        return null
    }

    /** Audio acumulado de la intervención en curso (para transcripción parcial). */
    fun current(): FloatArray = join(speech)
    val currentMs: Int get() = speech.size * FRAME * 1000 / SAMPLE_RATE

    fun reset() {
        speaking = false; run = 0; silence = 0; voiced = 0
        speech.clear(); preRoll.clear()
    }

    private fun finish(truncated: Boolean): SegmentEvent {
        // Se conserva algo de silencio final: ayuda a Whisper a cerrar la frase.
        val drop = (silence - framesOf(200)).coerceAtLeast(0)
        val pcm = join(speech.subList(0, speech.size - drop))
        val enough = voiced >= minFrames
        reset()
        return if (enough) SegmentEvent.SpeechEnded(pcm, truncated) else SegmentEvent.Discarded
    }

    private fun framesOf(ms: Int) = (ms * SAMPLE_RATE / 1000 / FRAME).coerceAtLeast(1)

    private fun join(parts: List<FloatArray>): FloatArray {
        val out = FloatArray(parts.sumOf { it.size })
        var p = 0
        for (f in parts) { f.copyInto(out, p); p += f.size }
        return out
    }
}
