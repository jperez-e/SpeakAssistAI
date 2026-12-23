package com.speakassist.ai

import android.Manifest
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.speakassist.ai.data.LearningDb
import com.speakassist.ai.diag.Outcome
import com.speakassist.ai.session.SessionService
import com.speakassist.core.Recall
import com.speakassist.core.SessionState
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
        app.settings.update { it.copy(captureConsent = true) }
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
        assertEquals(emptyList<String>(), r.filter { it.outcome == Outcome.FAIL }.map { "${it.id}: ${it.detail}" })
    }

    @Test fun sesionRealAbreYCierraElMicrofono() = runBlocking {
        assumeTrue(app.models.isInstalled(com.speakassist.core.ModelCatalog.byId(app.settings.current.speechModel)!!))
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
