package com.speakassist.ai.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.speakassist.ai.data.AppSettings
import com.speakassist.ai.data.voice
import com.speakassist.core.Language
import com.speakassist.core.SpeakResult
import com.speakassist.core.SpeechSynthesizer
import com.speakassist.core.Wav
import com.speakassist.core.WavAudio
import com.speakassist.engine.Journal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class VoiceInfo(val id: String, val locale: String, val quality: Int)

/**
 * Voz del sistema, solo sin conexión. Se sintetiza a memoria y se reproduce con AudioTrack para poder elegir la salida
 * y comprobar por dónde suena realmente antes de emitir la primera palabra.
 */
class SystemSpeech(private val context: Context, private val router: AudioRouter, private val settings: () -> AppSettings) : SpeechSynthesizer {
    private var tts: TextToSpeech? = null
    private val initLock = Mutex()
    private val synthLock = Mutex()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val dir = File(context.cacheDir, "tts").apply { deleteRecursively(); mkdirs() }
    @Volatile var lastRoute: String? = null
        private set

    /** Audio reciente en memoria: repetir una frase no vuelve a sintetizarla. */
    private val cache = object : LinkedHashMap<String, WavAudio>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, WavAudio>) = size > 16
    }

    suspend fun ready(): TextToSpeech? = initLock.withLock {
        tts ?: Journal.stage("Conectar con la síntesis de voz del sistema") { withContext(Dispatchers.Main) {
            val done = CompletableDeferred<Int>()
            val t = TextToSpeech(context) { done.complete(it) }
            if (withTimeoutOrNull(10_000) { done.await() } != TextToSpeech.SUCCESS) { t.shutdown(); return@withContext null }
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { pending.remove(id)?.complete(true) }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { pending.remove(id)?.complete(false) }
                override fun onError(id: String?, code: Int) { pending.remove(id)?.complete(false) }
                override fun onStop(id: String?, interrupted: Boolean) { pending.remove(id)?.complete(false) }
            })
            tts = t
            t
        } }
    }

    suspend fun engineName(): String? = ready()?.defaultEngine

    /** Voces instaladas que no necesitan red. */
    suspend fun offlineVoices(language: Language): List<VoiceInfo> = offline(language).map { VoiceInfo(it.name, it.locale.toLanguageTag(), it.quality) }

    /**
     * Voces instaladas de cualquier idioma. Si Android cerró el servicio de voz, durante unos segundos la lista llega vacía
     * o con todas sin instalar: se espera y, si no vuelve, se conecta de nuevo.
     */
    private suspend fun voices(): List<Voice> {
        repeat(2) { attempt ->
            val t = ready() ?: return emptyList()
            repeat(8) {
                val v = withContext(Dispatchers.IO) { runCatching { t.voices }.getOrNull().orEmpty() }
                    .filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                if (v.isNotEmpty()) return v
                delay(250)
            }
            if (attempt == 0) initLock.withLock { if (tts === t) { tts = null; runCatching { t.shutdown() } } }
        }
        return emptyList()
    }

    private suspend fun offline(language: Language): List<Voice> {
        return voices()
            .filter { it.locale.language == language.code }
            .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name })
    }

    private suspend fun pick(language: Language): Voice? {
        val s = settings()
        val all = offline(language)
        val chosen = s.voice(language)
        all.firstOrNull { it.name == chosen }?.let { return it }
        val tag = if (language == Language.EN) s.accent.tag else language.voice
        return all.firstOrNull { it.locale.toLanguageTag() == tag } ?: all.firstOrNull()
    }

    /** Sintetiza sin reproducir. Devuelve null si no hay voz local para el idioma. */
    suspend fun synthesize(text: String, language: Language): WavAudio? {
        val voice = pick(language) ?: return null
        val t = ready() ?: return null
        val rate = settings().speechRate
        val key = "${voice.name}|$rate|$text"
        synchronized(cache) { cache[key] }?.let { return it }
        return synthLock.withLock {
            val id = UUID.randomUUID().toString()
            val file = File(dir, "$id.wav")
            val done = CompletableDeferred<Boolean>()
            pending[id] = done
            try {
                t.voice = voice
                t.setSpeechRate(rate)
                check(t.synthesizeToFile(text, Bundle(), file, id) == TextToSpeech.SUCCESS) { "El motor de voz rechazó la frase" }
                check(withTimeoutOrNull(15_000) { done.await() } == true) { "El motor de voz no respondió" }
                withContext(Dispatchers.IO) { Wav.parse(file.readBytes()) }.also { synchronized(cache) { cache[key] = it } }
            } finally {
                pending.remove(id)
                if (!done.isCompleted) t.stop()
                file.delete()
            }
        }
    }

    override fun mayLeakToMicrophone(): Boolean = router.privateOutput() == null

    override suspend fun speak(text: String, language: Language, onStart: () -> Unit): SpeakResult {
        val begin = System.nanoTime()
        val out = router.privateOutput()
        if (out == null && !settings().allowSpeaker) return SpeakResult.NoPrivateOutput
        val audio = synthesize(text, language)
            ?: return SpeakResult.Unavailable("No hay voz sin conexión para ${language.label.lowercase(Locale.ROOT)}. Instálala en los ajustes de texto a voz de Android.")
        return withContext(Dispatchers.IO) { play(audio, out, begin, onStart) }
    }

    /** Reproduce un audio ya preparado por la misma ruta comprobada (diagnóstico). */
    suspend fun playTest(audio: WavAudio): SpeakResult {
        val out = router.privateOutput()
        if (out == null && !settings().allowSpeaker) return SpeakResult.NoPrivateOutput
        return withContext(Dispatchers.IO) { play(audio, out, System.nanoTime()) {} }
    }

    private suspend fun play(audio: WavAudio, out: AudioDeviceInfo?, begin: Long, onStart: () -> Unit): SpeakResult {
        val attrs = AudioAttributes.Builder()
            .setUsage(if (router.communicationActive) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
        val rate = audio.sampleRate
        val block = rate / 50
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder().setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, rate / 5)).setTransferMode(AudioTrack.MODE_STREAM).build()
        val requirePrivate = !settings().allowSpeaker
        try {
            router.manager.requestAudioFocus(focus)
            if (out != null) track.preferredDevice = out
            track.play()
            // Silencio inicial: despierta el enlace Bluetooth y da tiempo a conocer la salida real.
            var leadMs = 0
            val silence = ShortArray(block)
            while (leadMs < LEAD_MS || (track.routedDevice == null && leadMs < 600)) {
                currentCoroutineContext().ensureActive()
                track.write(silence, 0, block); leadMs += 20
            }
            if (requirePrivate && !router.isPrivate(track.routedDevice)) return SpeakResult.NoPrivateOutput
            lastRoute = track.routedDevice?.let { AudioRouter.label(it) }?.let { "${it.typeName} · ${it.name}" }
            onStart()
            val firstMs = (System.nanoTime() - begin) / 1_000_000
            val pcm = ShortArray(audio.samples.size) { (audio.samples[it] * 32767).toInt().coerceIn(-32768, 32767).toShort() }
            var p = 0
            while (p < pcm.size) {
                currentCoroutineContext().ensureActive()
                // Si los auriculares se desconectan a mitad de frase, se corta antes de sonar por el altavoz.
                if (requirePrivate && !router.isPrivate(track.routedDevice)) return SpeakResult.NoPrivateOutput
                val n = track.write(pcm, p, minOf(block, pcm.size - p))
                if (n <= 0) throw IllegalStateException("La salida de audio se interrumpió ($n)")
                p += n
            }
            track.stop()
            val total = (leadMs * rate / 1000) + pcm.size
            var waited = 0
            while ((track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < total && waited < 1_500) { delay(20); waited += 20 }
            return SpeakResult.Played(firstMs)
        } finally {
            runCatching { track.pause(); track.flush() }
            track.release()
            router.manager.abandonAudioFocusRequest(focus)
        }
    }

    fun clear() = synchronized(cache) { cache.clear() }

    private companion object { const val LEAD_MS = 120 }
}
