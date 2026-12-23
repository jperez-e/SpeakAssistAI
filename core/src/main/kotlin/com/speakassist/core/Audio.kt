package com.speakassist.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Remuestreo lineal con promediado previo al reducir (antialias básico, suficiente para voz). Con estado entre bloques. */
class Resampler(private val from: Int, private val to: Int) {
    private var buffer = FloatArray(0)
    private var pos = 0.0

    fun process(input: FloatArray): FloatArray {
        if (from == to) return input
        val src = buffer + input
        val step = from.toDouble() / to
        val half = if (step > 1) step / 2 else 0.0
        val out = ArrayList<Float>((input.size / step).toInt() + 2)
        while (pos + half + 1 < src.size) {
            if (step > 1) {
                val a = (pos - half).toInt().coerceAtLeast(0)
                val b = (pos + half).toInt().coerceAtMost(src.size - 1)
                var s = 0f
                for (i in a..b) s += src[i]
                out.add(s / (b - a + 1))
            } else {
                val i = pos.toInt(); val f = (pos - i).toFloat()
                out.add(src[i] * (1 - f) + src[i + 1] * f)
            }
            pos += step
        }
        val keepFrom = (pos - half - 1).toInt().coerceIn(0, src.size)
        buffer = src.copyOfRange(keepFrom, src.size)
        pos -= keepFrom
        return out.toFloatArray()
    }
}

/** Agrupa muestras de longitud arbitraria en bloques exactos de [FRAME]. */
class Framer {
    private val buf = FloatArray(FRAME)
    private var n = 0
    inline fun push(samples: FloatArray, emit: (FloatArray) -> Unit) { for (s in samples) add(s)?.let(emit) }
    fun add(s: Float): FloatArray? {
        buf[n++] = s
        if (n < FRAME) return null
        n = 0
        return buf.copyOf()
    }
}

class WavAudio(val sampleRate: Int, val samples: FloatArray) {
    val durationMs: Long get() = samples.size * 1000L / sampleRate
    fun to16k(): FloatArray = if (sampleRate == SAMPLE_RATE) samples
        else Resampler(sampleRate, SAMPLE_RATE).process(samples + FloatArray(sampleRate / 50))
}

object Wav {
    /** Lee WAV PCM de 16 bits; mezcla a mono. */
    fun parse(bytes: ByteArray): WavAudio {
        require(bytes.size > 44 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "No es un archivo WAV" }
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var p = 12; var rate = 0; var channels = 1; var bits = 16
        while (p + 8 <= bytes.size) {
            val id = String(bytes, p, 4); val declared = b.getInt(p + 4); val body = p + 8
            if (id == "fmt ") { channels = b.getShort(body + 2).toInt(); rate = b.getInt(body + 4); bits = b.getShort(body + 14).toInt() }
            if (id == "data") {
                require(bits == 16 && rate > 0 && channels > 0) { "Formato WAV no compatible" }
                // Algunos motores TTS dejan un tamaño provisional en la cabecera.
                val size = if (declared <= 0 || declared > bytes.size - body) bytes.size - body else declared
                val n = size / (2 * channels)
                return WavAudio(rate, FloatArray(n) { i ->
                    var s = 0f
                    for (c in 0 until channels) s += b.getShort(body + 2 * (i * channels + c)) / 32768f
                    s / channels
                })
            }
            if (declared < 0) break
            p = body + declared + (declared and 1)
        }
        error("WAV sin datos de audio")
    }
}

/** Reúne bytes UTF-8 que pueden llegar partidos a mitad de carácter. */
class Utf8Accumulator {
    private val out = ByteArrayOutputStream()
    fun add(bytes: ByteArray): String {
        out.write(bytes, 0, bytes.size)
        val all = out.toByteArray()
        var end = all.size
        var i = end - 1; var back = 0
        while (i >= 0 && back < 3 && (all[i].toInt() and 0xC0) == 0x80) { i--; back++ }
        if (i >= 0) {
            val lead = all[i].toInt() and 0xFF
            val need = when { lead >= 0xF0 -> 4; lead >= 0xE0 -> 3; lead >= 0xC0 -> 2; else -> 1 }
            if (end - i < need) end = i
        }
        return String(all, 0, end, Charsets.UTF_8)
    }
}
