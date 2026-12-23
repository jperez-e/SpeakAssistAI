package com.speakassist.ai

import android.Manifest
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.speakassist.ai.data.LearningDb
import com.speakassist.ai.diag.Outcome
import com.speakassist.ai.session.SessionService
import com.speakassist.core.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Requiere un dispositivo o emulador. Las pruebas con IA se omiten si no hay modelos instalados. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val app: App get() = ApplicationProvider.getApplicationContext<Context>().app

    @Before fun grant() {
        val i = InstrumentationRegistry.getInstrumentation()
        i.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        val installed = ModelCatalog.all.filter { app.models.isInstalled(it) }
        fun pick(k: ModelKind, current: String) = (installed.firstOrNull { it.id == current } ?: installed.firstOrNull { it.kind == k && it.recommended } ?: installed.firstOrNull { it.kind == k })?.id ?: current
        app.settings.update { it.copy(captureConsent = true, speechModel = pick(ModelKind.SPEECH, it.speechModel), languageModel = pick(ModelKind.LANGUAGE, it.languageModel)) }
    }

    @Test fun aprendizajePersisteYSeBorra() {
        val db = LearningDb(app, null)
        db.savePhrase("Could you help me?", "¿Me ayudas?", practiced = true)
        db.savePhrase("could you help me", "duplicada", practiced = true)
        val p = db.phrases().single()
        assertEquals(2, p.practiced)
        db.review(p, Recall.GOOD)
        assertTrue(db.due().isEmpty())
        assertEquals(1, db.progress().reviews)
        db.eraseAll()
        assertEquals(0, db.progress().phrases)
    }

    @Test fun exportacionGeneraLosCuatroArchivosSinDatosPersonales() = runBlocking {
        app.settings.update { it.copy(profile = it.profile.copy(name = "NombreSecreto", authorizedFacts = "DatoSecreto")) }
        val files = app.diagnostics.export()
        app.settings.update { it.copy(profile = com.speakassist.core.UserProfile()) }
        assertEquals(listOf("Diagnostico-Dispositivo.json", "Resultados-Pruebas.json", "Benchmark-Rendimiento.csv", "Registro-Errores.txt"), files.map { it.name })
        files.forEach { f -> assertTrue(f.length() > 0); assertFalse(f.name, "Secreto" in f.readText()) }
    }

    @Test fun diagnosticoCompleto() = runBlocking {
        app.diagnostics.runTests()
        withTimeout(600_000) { app.diagnostics.running.first { it != null }; app.diagnostics.running.first { it == null } }
        val r = app.diagnostics.state.value.tests
        r.forEach { println("DIAG ${it.outcome} ${it.id} ${it.ms}ms ${it.detail}") }
        assertEquals(emptyList<String>(), r.filter { it.outcome == Outcome.FAIL }
            // El emulador no trae voz española sin conexión: es una carencia del sistema, no de la app.
            .filterNot { it.id == "tts_es" && app.speech.offlineVoices(Language.ES).isEmpty() }.map { "${it.id}: ${it.detail}" })
    }

    /** Conversación con audio externo en no_backup/wav (no se incluye en el repositorio); se omite si falta. */
    @Test fun conversacionBilingueConAudio() = runBlocking {
        val dir = java.io.File(app.noBackupFilesDir, "wav")
        assumeTrue(java.io.File(dir, "en2.wav").exists())
        val e = checkNotNull(app.hub.acquire(app.settings.current)) { "Motores no disponibles" }
        val feed = kotlinx.coroutines.channels.Channel<FloatArray>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val source = AudioSource { kotlinx.coroutines.flow.flow { while (true) { emit(feed.tryReceive().getOrNull() ?: FloatArray(FRAME)); kotlinx.coroutines.delay(32) } } }
        val mute = object : SpeechSynthesizer {
            override suspend fun speak(text: String, language: Language, onStart: () -> Unit): SpeakResult { println("WAV voz: $text"); onStart(); return SpeakResult.Played(0) }
            override fun mayLeakToMicrophone() = false
        }
        val metrics = Metrics()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default + kotlinx.coroutines.SupervisorJob())
        val engine = ConversationEngine(scope, source, e.vad, e.asr, e.llm, mute, SessionConfig(mode = SessionMode.COPILOT, profile = UserProfile(profession = "IT support", shareProfession = true), alternatives = false), metrics)
        engine.start()
        val expected = listOf(Triple("en2", Language.EN, "computer morning"), Triple("es2", Language.ES, "computadora enciende"), Triple("en1", Language.EN, "living"))
        for (x in expected) {
            val before = engine.view.value.turns.size
            val b = java.io.File(dir, "${x.first}.wav").readBytes()
            val pcm = FloatArray((b.size - 46) / 2) { k -> ((b[46 + 2 * k + 1].toInt() shl 8) or (b[46 + 2 * k].toInt() and 255)) / 32768f }
            (pcm + FloatArray(SAMPLE_RATE)).toList().chunked(FRAME).filter { it.size == FRAME }.forEach { feed.trySend(it.toFloatArray()) }
            val v = withTimeout(120_000) { engine.view.first { v -> x.third.substringAfterLast(' ') in v.turns.lastOrNull()?.text.orEmpty().lowercase() && v.suggestion?.meaning?.isNotEmpty() == true } }.let {
                // Una pausa entre frases crea varios turnos: se espera a que la vista deje de cambiar.
                var last = it
                while (true) { kotlinx.coroutines.delay(4_000); val now = engine.view.value; if (now.turns == last.turns && now.suggestion == last.suggestion) break; last = now }
                last
            }
            val t = v.turns.last()
            println("WAV ${x.first} [${t.language}] ${t.text} => ${t.translation} || ${v.suggestion?.text} = ${v.suggestion?.meaning}")
            val heard = v.turns.drop(before)
            assertTrue(heard.all { it.language == x.second })
            x.third.split(' ').forEach { w -> assertTrue(w, heard.any { w in it.text.lowercase() }) }
            assertTrue(t.translation.isNotEmpty())
        }
        println("WAV " + metrics.summary().joinToString { "${it.stage}=${it.p50}ms" })
        engine.stop(); scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        assertFalse(engine.view.value.microphoneOpen)
    }

    @Test fun sesionRealAbreYCierraElMicrofono() = runBlocking {
        assumeTrue(app.models.isInstalled(ModelCatalog.byId(app.settings.current.speechModel)!!))
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { SessionService.start(app) }
            val engine = withTimeout(120_000) { app.session.engine.first { it != null }!! }
            withTimeout(30_000) { engine.view.first { it.state == SessionState.LISTENING && it.microphoneOpen } }
            assertEquals(1, app.router.manager.activeRecordingConfigurations.size)
            engine.pause()
            withTimeout(5_000) { while (app.router.manager.activeRecordingConfigurations.isNotEmpty()) kotlinx.coroutines.delay(50) }
            engine.resume()
            withTimeout(10_000) { engine.view.first { it.microphoneOpen } }
            SessionService.stop(app)
            withTimeout(5_000) { while (app.router.manager.activeRecordingConfigurations.isNotEmpty()) kotlinx.coroutines.delay(50) }
        }
        assertFalse(app.session.running)
        assertTrue(app.session.reports().isNotEmpty())
    }
}
