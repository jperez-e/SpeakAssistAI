package com.speakassist.ai

import android.app.Application
import android.content.Context
import com.speakassist.ai.audio.AudioRouter
import com.speakassist.ai.audio.MicSource
import com.speakassist.ai.audio.SystemSpeech
import com.speakassist.ai.data.LearningDb
import com.speakassist.ai.data.SettingsStore
import com.speakassist.ai.diag.CrashReports
import com.speakassist.ai.diag.DeviceProbe
import com.speakassist.ai.diag.Diagnostics
import com.speakassist.ai.diag.ErrorLog
import com.speakassist.ai.models.ModelStore
import com.speakassist.ai.session.DownloadService
import com.speakassist.ai.session.EngineHub
import com.speakassist.ai.session.SessionController
import com.speakassist.engine.BlockedVariants
import com.speakassist.engine.EngineClient
import com.speakassist.engine.Journal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import android.content.Intent

/** Contenedor de dependencias explícito: el grafo es pequeño y no justifica Hilt (ver docs/DECISIONES.md). */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var log: ErrorLog private set
    val settings by lazy { SettingsStore(this) }
    val db by lazy { LearningDb(this) }
    val router by lazy { AudioRouter(this) }
    val mic by lazy { MicSource(this, router, { settings.current.mic }, { settings.current.audioEffects }) }
    val speech by lazy { SystemSpeech(this, router) { settings.current } }
    val crashes by lazy { CrashReports(this) }
    val probe by lazy { DeviceProbe(this) }
    val models by lazy {
        ModelStore(
            File(noBackupFilesDir, "models"), scope,
            onActive = { if (it) runCatching { startForegroundService(Intent(this, DownloadService::class.java)) }.onFailure { e -> log.add("servicio de descarga", e) } },
            onError = { c, e -> log.add(c, e) },
        )
    }
    val hub by lazy { EngineHub(this, models) }
    val session by lazy { SessionController(this, settings, router, mic, speech, hub, db, log, probe) }
    val practice by lazy { com.speakassist.ai.session.Practice(this) }
    val diagnostics by lazy { Diagnostics(this) }

    override fun onCreate() {
        super.onCreate()
        log = ErrorLog(this).also { it.installCrashHandler() }
        isMain = getProcessName() == packageName
        // El proceso de IA no necesita nada más: EngineService abre su propio diario.
        if (!isMain) return
        Journal.open(this, engine = false)
        EngineClient.explain = { explain(it) }
        EngineClient.onCrash = ::engineCrashed
        scope.launch(Dispatchers.IO) { runCatching { crashes.collect() }.onFailure { log.add("historial de cierres", it) } }
    }

    private var isMain = false
    private val blocked by lazy { BlockedVariants(noBackupFilesDir, BuildConfig.VERSION_CODE.toString()) }

    private fun explain(pid: Int): String {
        val r = crashes.engineDied(pid)
        val signal = r.trace.firstOrNull()?.let { " ${it.substringBefore(", código")}." }.orEmpty()
        return "El proceso de IA se cerró durante: ${r.stage ?: "una operación no registrada"}.$signal La aplicación sigue funcionando y guardó el diagnóstico."
    }

    /** Se retira la variante de CPU que falló y se completa el informe cuando Android publica el suyo. */
    private fun engineCrashed(pid: Int) {
        val r = crashes.engineDied(pid)
        log.add("proceso de IA", IllegalStateException("${r.reason}; etapa: ${r.stage}"))
        hub.status.value = "El proceso de IA se cerró"
        scope.launch(Dispatchers.IO) {
            if (crashes.hadSignal(pid)) crashes.variantOf(pid)?.let(blocked::add)
            session.engineLost(explain(pid))
            repeat(6) { delay(1_500); crashes.collect() }
            if (crashes.hadSignal(pid)) crashes.variantOf(pid)?.let(blocked::add)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (isMain && level >= TRIM_MEMORY_BACKGROUND && !hub.inUse) scope.launch { hub.release() }
    }

    /** Borra perfil, aprendizaje, historial, informes y registros. Los modelos se conservan. */
    fun eraseUserData() {
        db.eraseAll(); settings.erase(); session.clearReports(); log.clear(); crashes.clear(); diagnostics.clear(); speech.clear()
    }
}

val Context.app: App get() = applicationContext as App
