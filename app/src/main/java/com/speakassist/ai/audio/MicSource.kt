package com.speakassist.ai.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import com.speakassist.ai.data.MicChoice
import com.speakassist.core.AudioSource
import com.speakassist.core.Framer
import com.speakassist.core.Resampler
import com.speakassist.core.SAMPLE_RATE
import com.speakassist.engine.Journal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** Ruta real informada por el sistema mientras se graba. */
data class MicStatus(val device: String, val sampleRate: Int, val source: String, val effects: List<String>, val notice: String?, val silenced: Boolean)

class MicSource(
    private val context: Context,
    private val router: AudioRouter,
    private val choice: () -> MicChoice,
    private val effectsEnabled: () -> Boolean,
) : AudioSource {
    val status = MutableStateFlow<MicStatus?>(null)

    override fun frames(): Flow<FloatArray> = flow {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException("Falta el permiso de micrófono")
        val c = choice()
        val route = Journal.stage("Preparar la ruta de audio (${c.name})") { router.acquire(c) }
        var effects: List<AudioEffect> = emptyList()
        var rec: AudioRecord? = null
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                val id = rec?.audioSessionId ?: return
                // El sistema entrega silencio durante llamadas o si otra app tiene prioridad.
                configs.firstOrNull { it.clientAudioSessionId == id }?.let { c -> status.value = status.value?.copy(silenced = c.isClientSilenced) }
            }
        }
        try {
            val source = if (route.communication) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            val r = Journal.stage("Abrir el micrófono") { open(source) }
            rec = r
            route.device?.let { r.preferredDevice = it }
            if (effectsEnabled()) effects = Journal.stage("Activar efectos de audio") { attachEffects(r.audioSessionId) }
            router.manager.registerAudioRecordingCallback(callback, null)
            Journal.stage("Iniciar la grabación") { r.startRecording() }
            check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "El micrófono está ocupado por otra aplicación" }

            val chunk = ShortArray(r.sampleRate / 50)
            val resampler = Resampler(r.sampleRate, SAMPLE_RATE)
            val framer = Framer()
            var reported = false
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = r.read(chunk, 0, chunk.size)
                if (n < 0) throw IllegalStateException(if (n == AudioRecord.ERROR_DEAD_OBJECT) "El dispositivo de audio se desconectó" else "Error de lectura del micrófono ($n)")
                if (!reported) {
                    reported = true
                    Journal.note("Micrófono activo: primer bloque de audio recibido")
                    status.value = MicStatus(
                        r.routedDevice?.let { AudioRouter.label(it) }?.let { "${it.typeName} · ${it.name}" } ?: "Desconocido", r.sampleRate,
                        if (route.communication) "VOICE_COMMUNICATION" else "VOICE_RECOGNITION", effects.map { it.descriptor.name }, route.fallback, false,
                    )
                }
                framer.push(resampler.process(FloatArray(n) { chunk[it] / 32768f })) { emit(it) }
            }
        } finally {
            router.manager.unregisterAudioRecordingCallback(callback)
            effects.forEach { runCatching { it.release() } }
            rec?.let { runCatching { it.stop() }; it.release() }
            router.release()
            status.value = null
        }
    }.flowOn(Dispatchers.IO)

    @SuppressLint("MissingPermission")
    private fun open(source: Int): AudioRecord {
        for (rate in intArrayOf(SAMPLE_RATE, 48_000, 44_100)) {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val r = AudioRecord.Builder().setAudioSource(source)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(maxOf(min * 2, rate / 2)).build()
            if (r.state == AudioRecord.STATE_INITIALIZED) return r
            r.release()
        }
        throw IllegalStateException("El micrófono no se pudo inicializar")
    }

    private fun attachEffects(session: Int): List<AudioEffect> = keepWorking(
        listOf(
            { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session) else null },
            { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session) else null },
            { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session) else null },
        ),
        enable = { it.enabled = true; it.enabled }, release = { it.release() },
    )
}

/** Conserva los efectos que se crean y se activan de verdad; libera los demás. Un efecto que falla nunca impide grabar. */
internal fun <T : Any> keepWorking(create: List<() -> T?>, enable: (T) -> Boolean, release: (T) -> Unit): List<T> = create.mapNotNull { make ->
    val e = runCatching(make).getOrNull() ?: return@mapNotNull null
    if (runCatching { enable(e) }.getOrDefault(false)) e else { runCatching { release(e) }; null }
}
