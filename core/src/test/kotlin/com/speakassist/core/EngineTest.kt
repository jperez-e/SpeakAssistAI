package com.speakassist.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EngineTest {
    /** El valor de las muestras actúa como probabilidad del VAD. */
    private class FakeMic : AudioSource {
        val frames = Channel<Float>(Channel.UNLIMITED)
        var open = 0; var opened = 0
        var error: Throwable? = null
        override fun frames(): Flow<FloatArray> = flow {
            error?.let { throw it }
            open++; opened++
            try { for (v in frames) { emit(FloatArray(FRAME) { v }); delay(32) } } finally { open-- }
        }
        fun say() { repeat(5) { frames.trySend(0f) }; repeat(30) { frames.trySend(0.9f) }; repeat(25) { frames.trySend(0f) } }
        fun silence(n: Int) = repeat(n) { frames.trySend(0f) }
    }

    private class FakeVad : VoiceActivityDetector { override fun probability(frame: FloatArray) = frame[0]; override fun reset() = Unit }

    private class FakeAsr(vararg val script: Pair<String, Language>) : SpeechRecognizer {
        var calls = 0; var fail = false; var hang = false
        override suspend fun transcribe(pcm: FloatArray, language: Language?, prompt: String, partial: Boolean, candidates: Set<Language>): Transcript {
            if (hang) awaitCancellation()
            if (fail) throw IllegalStateException("roto")
            delay(200)
            val (t, l) = if (partial) "parcial" to Language.EN else script[calls++.coerceAtMost(script.lastIndex)]
            return Transcript(t, l, 0.9f, 0f, 200)
        }
    }

    private class FakeLlm(val output: (LlmRequest) -> String = ::answer) : LanguageModel {
        override val template = ChatTemplate.CHATML
        val requests = ArrayList<LlmRequest>(); var cancelled = 0; var stepMs = 5L
        override suspend fun generate(request: LlmRequest, onText: (String) -> Unit): LlmStats {
            requests += request
            val o = output(request)
            try { for (i in 1..o.length) { delay(stepMs); onText(o.take(i)) } } catch (e: kotlinx.coroutines.CancellationException) { cancelled++; throw e }
            return LlmStats(10, 5, 1.0, 1.0, o.length, 100.0, LlmStats.Stop.END)
        }
    }

    private class FakeTts(var leak: Boolean = false, var result: SpeakResult = SpeakResult.Played(50)) : SpeechSynthesizer {
        val spoken = ArrayList<String>(); var active = 0; var durationMs = 1_000L
        override suspend fun speak(text: String, language: Language, onStart: () -> Unit): SpeakResult {
            if (result !is SpeakResult.Played) return result
            spoken += text; active++
            try { onStart(); delay(durationMs) } finally { active-- }
            return result
        }
        override fun mayLeakToMicrophone() = leak
    }

    private class Rig(val scope: CoroutineScope, val mic: FakeMic, val asr: FakeAsr, val llm: FakeLlm?, val tts: FakeTts, val engine: ConversationEngine, val metrics: Metrics) { val v get() = engine.view.value }

    private fun TestScope.rig(asr: FakeAsr, llm: FakeLlm? = FakeLlm(), tts: FakeTts = FakeTts(), config: SessionConfig = SessionConfig(partialTranscripts = false, alternatives = false), listener: SessionListener = object : SessionListener {}): Rig {
        val mic = FakeMic(); val m = Metrics()
        val sc = CoroutineScope(coroutineContext + Job())
        return Rig(sc, mic, asr, llm, tts, ConversationEngine(sc, mic, FakeVad(), asr, llm, tts, config, m, listener) { testScheduler.currentTime }, m)
    }

    private fun engineTest(r: TestScope.() -> Rig, body: suspend TestScope.(Rig) -> Unit) = runTest {
        val rig = r()
        try { body(rig) } finally { rig.engine.stop(); rig.scope.cancel() }
    }

    @Test fun `ruta completa de la pregunta a la voz`() = engineTest({ rig(FakeAsr("What do you do for a living?" to Language.EN), config = SessionConfig(profile = UserProfile(authorizedFacts = "Job: IT support"), partialTranscripts = false, alternatives = false)) }) { r ->
        r.engine.start(); r.mic.silence(2); advanceTimeBy(100)
        assertEquals(SessionState.LISTENING, r.v.state); assertTrue(r.v.microphoneOpen)
        r.mic.say(); r.mic.silence(300); advanceTimeBy(4_500)
        val t = r.v.turns.single()
        assertEquals("What do you do for a living?", t.text); assertEquals("¿A qué te dedicas?", t.translation)
        assertEquals("I work in IT support.", r.v.suggestion!!.text); assertEquals("Trabajo en soporte técnico.", r.v.suggestion!!.meaning)
        assertEquals(listOf("I work in IT support."), r.tts.spoken)
        assertEquals(UtteranceKind.QUESTION, r.v.kind)
        advanceTimeBy(1_500); assertEquals(SessionState.LISTENING, r.v.state)
        assertTrue(r.metrics.summary().map { it.stage }.containsAll(listOf(Stage.ASR, Stage.REPLY, Stage.END_TO_END, Stage.TO_SPEECH)))
        r.engine.repeatLast(); runCurrent(); assertEquals(2, r.tts.spoken.size)
    }

    @Test fun `la voz empieza antes de terminar la generación`() {
        val llm = FakeLlm().apply { stepMs = 30 }
        engineTest({ rig(FakeAsr("Is the office far from here?" to Language.EN), llm) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(200)
            while (r.tts.spoken.isEmpty()) advanceTimeBy(20)
            assertEquals("", r.v.suggestion!!.meaning)
        }
    }

    @Test fun `repetir la sugerencia no genera otra y cuenta como práctica`() {
        val practiced = ArrayList<String>()
        engineTest({ rig(FakeAsr("Is the office far from here?" to Language.EN, "I work in IT support" to Language.EN), listener = object : SessionListener { override fun onPhrasePracticed(text: String, meaning: String) { practiced += text } }) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(100); advanceTimeBy(6_000)
            r.mic.say(); r.mic.silence(50); advanceTimeBy(5_000)
            assertEquals(1, r.llm!!.requests.count { it.task == LlmTask.REPLY })
            assertEquals(Speaker.USER, r.v.turns.last().speaker)
            assertEquals(listOf("I work in IT support."), practiced)
        }
    }

    @Test fun `una intervención nueva cancela la sugerencia obsoleta`() {
        val llm = FakeLlm().apply { stepMs = 100 }
        engineTest({ rig(FakeAsr("Is the office far from here?" to Language.EN, "Actually, what is the best team?" to Language.EN), llm) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.say(); r.mic.silence(400); advanceTimeBy(12_000)
            assertEquals(1, r.llm!!.cancelled); assertEquals(1L, r.metrics.cancelledSuggestions)
            assertEquals(1, r.tts.spoken.size)
        }
    }

    @Test fun `con altavoz se ignora el micrófono mientras suena la voz`() = engineTest({ rig(FakeAsr("Is the office far from here?" to Language.EN), tts = FakeTts(leak = true).apply { durationMs = 10_000 }) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(5); while (r.tts.spoken.isEmpty()) advanceTimeBy(50)
        r.mic.say(); advanceTimeBy(5_000)
        assertEquals(1, r.asr.calls)
    }

    @Test fun `finalizar cierra micrófono, voz e inferencia al instante y borra el texto`() {
        val llm = FakeLlm().apply { stepMs = 500 }
        engineTest({ rig(FakeAsr("Is the office far from here?" to Language.EN), llm) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(200); advanceTimeBy(4_000)
            assertEquals(1, r.mic.open)
            r.engine.stop(); runCurrent()
            assertEquals(0, r.mic.open); assertEquals(1, llm.cancelled); assertEquals(0, r.tts.active)
            assertEquals(SessionView(state = SessionState.FINISHED), r.v)
            r.engine.resume(); r.engine.start(); runCurrent(); assertEquals(0, r.mic.open)
        }
    }

    @Test fun `pausar cierra el micrófono y reanudar lo abre`() = engineTest({ rig(FakeAsr("x" to Language.EN)) }) { r ->
        r.engine.start(); r.mic.silence(500); advanceTimeBy(500)
        r.engine.pause(); runCurrent(); assertEquals(0, r.mic.open); assertEquals(SessionState.PAUSED, r.v.state); assertFalse(r.v.microphoneOpen)
        r.engine.resume(); advanceTimeBy(100); assertEquals(1, r.mic.open); assertEquals(SessionState.LISTENING, r.v.state)
    }

    @Test fun `cambiar de dispositivo reabre la captura sin perder el contexto`() = engineTest({ rig(FakeAsr("Is the office far from here?" to Language.EN)) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(500); advanceTimeBy(8_000)
        r.engine.reconnect("Auriculares desconectados"); advanceTimeBy(200)
        assertEquals(2, r.mic.opened); assertEquals(1, r.mic.open); assertEquals(1, r.v.turns.size); assertEquals(SessionState.LISTENING, r.v.state)
    }

    @Test fun `un fallo del micrófono es recuperable`() = engineTest({ rig(FakeAsr("x" to Language.EN)) }) { r ->
        r.mic.error = SecurityException("Falta el permiso de micrófono")
        r.engine.start(); runCurrent()
        assertEquals(SessionState.RECOVERABLE_ERROR, r.v.state); assertEquals("Falta el permiso de micrófono", r.v.notice)
        r.mic.error = null; r.engine.resume(); r.mic.silence(5); advanceTimeBy(100); assertEquals(SessionState.LISTENING, r.v.state)
    }

    @Test fun `un error de reconocimiento no cierra la sesión pero tres seguidos sí detienen la escucha`() = engineTest({ rig(FakeAsr("x" to Language.EN).apply { fail = true }) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(5); advanceTimeBy(3_000)
        assertTrue(r.v.state.active); assertTrue(r.v.notice!!.isNotEmpty())
        repeat(2) { r.mic.say() }; r.mic.silence(5); advanceTimeBy(6_000)
        assertEquals(SessionState.RECOVERABLE_ERROR, r.v.state); assertEquals(0, r.mic.open)
    }

    @Test fun `un reconocimiento colgado vence por tiempo`() = engineTest({ rig(FakeAsr("x" to Language.EN).apply { hang = true }) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(2_000); advanceTimeBy(24_000)
        assertEquals("El reconocimiento tardó demasiado.", r.v.notice); assertTrue(r.v.state.active)
    }

    @Test fun `una pregunta delicada no la contesta la app`() {
        val llm = FakeLlm { "¿Firma este contrato?" }
        engineTest({ rig(FakeAsr("Will you sign this contract?" to Language.EN), llm) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(200); advanceTimeBy(5_000)
            assertTrue(r.v.suggestion!!.requiresDecision)
            assertFalse(llm.requests.single().task == LlmTask.REPLY)
        }
    }

    @Test fun `un dato personal que falta se deja en blanco en vez de inventarlo`() {
        val llm = FakeLlm { "¿De dónde eres?" }
        engineTest({ rig(FakeAsr("Where are you from?" to Language.EN), llm) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(200); advanceTimeBy(5_000)
            assertEquals("I'm from ___.", r.v.suggestion!!.text); assertEquals("¿De dónde eres?", r.v.turns.single().translation)
            assertTrue(llm.requests.none { it.task == LlmTask.REPLY }); assertTrue(r.tts.spoken.isEmpty())
        }
    }

    @Test fun `una invitación ofrece aceptar o rechazar sin decidir`() {
        val llm = FakeLlm { "¿Puedes venir a mi fiesta?" }
        engineTest({ rig(FakeAsr("Can you come to my party on Saturday?" to Language.EN), llm) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(200); advanceTimeBy(5_000)
            assertTrue(r.v.suggestion!!.requiresDecision)
            assertEquals(listOf(Suggestion.Style.ACCEPT, Suggestion.Style.DECLINE), r.v.alternatives.map { it.style })
        }
    }

    @Test fun `una pregunta de sí o no sobre mí muestra ambas opciones sin leer ninguna`() = engineTest({ rig(FakeAsr("Do you like football?" to Language.EN)) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(200); advanceTimeBy(5_000)
        assertEquals("Yes, I do.", r.v.suggestion!!.text); assertEquals("No, I don't.", r.v.alternatives.single().text); assertTrue(r.tts.spoken.isEmpty())
    }

    @Test fun `un compromiso generado por el modelo no se lee sin que el usuario lo elija`() =
        engineTest({ rig(FakeAsr("My printer stopped working this morning" to Language.EN), llm = FakeLlm { if (it.task == LlmTask.REPLY) "How about I call you?" else "x" }) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(200); advanceTimeBy(5_000)
            assertTrue(r.v.suggestion!!.choice); assertTrue(r.tts.spoken.isEmpty()); assertEquals(QuickReplies.deferral, r.v.alternatives.first())
            r.engine.speakSuggestion(r.v.suggestion!!); advanceTimeBy(1_000)
            assertEquals(1, r.tts.spoken.size)
        }

    @Test fun `en aprendizaje corrige lo que digo yo`() = engineTest({ rig(FakeAsr("Yesterday I go to the store" to Language.EN), config = SessionConfig(mode = SessionMode.LEARNING, partialTranscripts = false)) }) { r ->
        r.engine.start(); r.engine.markNextAsUser(true); r.mic.say(); r.mic.silence(200); advanceTimeBy(5_000)
        assertEquals("Yesterday I went to the store." to "Fíjate en: went", r.v.correction); assertFalse(r.v.nextIsUser); assertNull(r.v.suggestion)
    }

    @Test fun `hablar en español en copiloto produce la frase en inglés`() {
        val llm = FakeLlm { "I need help with my computer." }
        engineTest({ rig(FakeAsr("Necesito ayuda con mi computadora" to Language.ES), llm) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(200); advanceTimeBy(5_000)
            assertEquals("I need help with my computer.", r.v.suggestion!!.text); assertEquals(Speaker.USER, r.v.turns.single().speaker)
            assertEquals(listOf("I need help with my computer."), r.tts.spoken)
        }
    }

    @Test fun `el intérprete lee la traducción y no sugiere`() {
        val llm = FakeLlm { "Mi impresora no funciona." }
        engineTest({ rig(FakeAsr("My printer is not working" to Language.EN), llm, config = SessionConfig(mode = SessionMode.INTERPRETER, partialTranscripts = false)) }) { r ->
            r.engine.start(); r.mic.say(); r.mic.silence(200); advanceTimeBy(4_000)
            assertNull(r.v.suggestion); assertEquals(listOf("Mi impresora no funciona."), r.tts.spoken)
        }
    }

    @Test fun `sin modelo de lenguaje siguen la transcripción y las frases frecuentes`() = engineTest({ rig(FakeAsr("How are you?" to Language.EN, "Is the office far from here?" to Language.EN), null) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(100); advanceTimeBy(5_000)
        assertEquals("I'm doing well, thank you. And you?", r.v.suggestion!!.text)
        r.mic.say(); r.mic.silence(50); advanceTimeBy(4_000)
        assertEquals(2, r.v.turns.size); assertNull(r.v.suggestion); assertTrue("modelo" in r.v.notice!!)
    }

    @Test fun `sin auriculares avisa y no suena`() = engineTest({ rig(FakeAsr("How are you?" to Language.EN), tts = FakeTts(result = SpeakResult.NoPrivateOutput)) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(100); advanceTimeBy(4_000)
        assertTrue("auriculares" in r.v.notice!!); assertTrue(r.tts.spoken.isEmpty()); assertTrue(r.v.state.active)
    }

    @Test fun `pulsar para escuchar solo procesa lo pulsado`() = engineTest({ rig(FakeAsr("How are you?" to Language.EN), config = SessionConfig(pushToTalk = true, partialTranscripts = false)) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(1_000); advanceTimeBy(3_000); assertEquals(0, r.asr.calls)
        r.engine.setTalking(true); advanceTimeBy(1_000); assertEquals(SessionState.VOICE_DETECTED, r.v.state)
        r.engine.setTalking(false); advanceTimeBy(1_000); assertEquals(1, r.asr.calls)
    }

    @Test fun `los niveles sin ayuda no sugieren salvo petición`() = engineTest({ rig(FakeAsr("Is the office far from here?" to Language.EN), config = SessionConfig(assist = AssistLevel.INDEPENDENT, partialTranscripts = false, alternatives = false)) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(500); advanceTimeBy(4_000)
        assertNull(r.v.suggestion); assertTrue(r.llm!!.requests.isEmpty())
        r.engine.requestSuggestion(); advanceTimeBy(2_000); assertEquals("I work in IT support.", r.v.suggestion!!.text)
    }

    @Test fun `mantiene contexto acotado y ofrece alternativas`() = engineTest({ rig(FakeAsr("This office is quite big" to Language.EN, "Which team is your favorite?" to Language.EN), config = SessionConfig(partialTranscripts = false)) }) { r ->
        r.engine.start(); r.mic.say(); r.mic.silence(150); advanceTimeBy(8_000)
        assertEquals(listOf(Suggestion.Style.SHORT, Suggestion.Style.PROFESSIONAL), r.v.alternatives.map { it.style })
        r.mic.say(); r.mic.silence(50); advanceTimeBy(3_000)
        assertTrue(r.llm!!.requests.last { it.task == LlmTask.REPLY }.rest.any { it.text == "This office is quite big" })
    }

    @Test fun `sesión simulada de 60 minutos sin acumular turnos ni tareas`() {
        val asr = FakeAsr(*Array(8) { "Question number $it about work?" to Language.EN })
        engineTest({ rig(asr) }) { r ->
            r.engine.start()
            repeat(360) { r.mic.say(); r.mic.silence(250); advanceTimeBy(10_000) }
            assertTrue(asr.calls >= 350); assertTrue(r.v.turns.size <= 60); assertTrue(r.v.state.active)
            assertTrue(r.scope.coroutineContext[Job]!!.children.count() < 8)
        }
    }

    private companion object {
        fun answer(r: LlmRequest): String {
            val last = r.rest.last { !it.trusted }.text
            return when (r.task) {
                LlmTask.REPLY -> if ("two to four" in last) "Support." else if ("professional" in last) "I provide technical support." else "I work in IT support."
                LlmTask.TO_NATIVE -> if ("I work in IT" in last) "Trabajo en soporte técnico." else "¿A qué te dedicas?"
                LlmTask.TO_TARGET -> "I need help with my computer."
                LlmTask.CORRECT -> "Yesterday I went to the store."
            }
        }
    }
}
