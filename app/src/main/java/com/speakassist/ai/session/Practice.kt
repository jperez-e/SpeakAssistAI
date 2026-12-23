package com.speakassist.ai.session

import com.speakassist.ai.App
import com.speakassist.core.FRAME
import com.speakassist.core.SAMPLE_RATE
import com.speakassist.core.TextTools
import com.speakassist.core.TranscriptFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

data class PracticeView(val recording: Boolean = false, val working: Boolean = false, val target: String = "", val heard: String? = null, val matches: List<TextTools.WordMatch> = emptyList(), val message: String? = null)

/** Modo pronunciación: graba una frase, la reconoce y la compara palabra por palabra. */
class Practice(private val app: App) {
    val view = MutableStateFlow(PracticeView())
    private var job: Job? = null
    @Volatile private var stopRequested = false

    fun reset() { if (job?.isActive != true) view.value = PracticeView() }

    fun record(target: String) {
        if (job?.isActive == true || app.session.running || app.diagnostics.running.value != null) return
        stopRequested = false
        job = app.scope.launch {
            val started = System.currentTimeMillis()
            app.hub.inUse = true
            try {
                val frames = ArrayList<FloatArray>()
                app.mic.frames().takeWhile { !stopRequested && frames.size < MAX_FRAMES }.collect {
                    if (frames.isEmpty()) view.value = PracticeView(recording = true, target = target)
                    frames.add(it)
                }
                view.value = PracticeView(working = true, target = target)
                if (frames.size * FRAME < SAMPLE_RATE / 3) { view.value = PracticeView(target = target, message = "Mantén pulsado el botón mientras hablas."); return@launch }
                val s = app.settings.current
                val pcm = FloatArray(frames.size * FRAME) { frames[it / FRAME][it % FRAME] }
                val t = app.hub.acquire(s, needLlm = false).asr.transcribe(pcm, s.profile.target)
                val heard = TranscriptFilter.clean(t.text)
                if (!TranscriptFilter.isUsable(t.copy(text = heard))) { view.value = PracticeView(target = target, message = "No pude reconocer la frase. Inténtalo más cerca del micrófono."); return@launch }
                val m = TextTools.compare(target, heard)
                view.value = PracticeView(target = target, heard = heard, matches = m)
                if (s.saveLearning) { app.db.recordWords(m); app.db.recordPractice(System.currentTimeMillis() - started) }
            } catch (e: CancellationException) {
                view.value = PracticeView(); throw e
            } catch (e: Throwable) {
                app.log.add("práctica", e); view.value = PracticeView(target = target, message = e.message)
            } finally { app.hub.inUse = false }
        }
    }

    fun finishRecording() { stopRequested = true }
    fun cancel() { stopRequested = true; if (view.value.recording) job?.cancel() }

    private companion object { const val MAX_FRAMES = 15 * SAMPLE_RATE / FRAME }
}
