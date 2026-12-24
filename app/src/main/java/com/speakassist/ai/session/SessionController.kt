package com.speakassist.ai.session

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import com.speakassist.ai.audio.AudioRouter
import com.speakassist.ai.audio.MicSource
import com.speakassist.ai.audio.SystemSpeech
import com.speakassist.ai.data.LearningDb
import com.speakassist.ai.data.MicChoice
import com.speakassist.ai.data.SettingsStore
import com.speakassist.ai.diag.DeviceProbe
import com.speakassist.ai.diag.ErrorLog
import com.speakassist.core.ConversationEngine
import com.speakassist.core.Metrics
import com.speakassist.core.PerformanceProfile
import com.speakassist.core.SessionConfig
import com.speakassist.core.SessionListener
import com.speakassist.core.SessionState
import com.speakassist.core.SessionView
import com.speakassist.core.StageSummary
import com.speakassist.engine.EngineClient
import com.speakassist.engine.Journal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Resumen numérico de una sesión: permite validar sesiones de 30 y 60 minutos sin guardar contenido. */
@Serializable
data class SessionReport(
    val startedAt: Long, val minutes: Double, val mode: String, val speechModel: String, val languageModel: String, val performance: String, val microphone: String,
    val utterances: Int, val errors: Int, val droppedFrames: Long, val cancelledSuggestions: Long, val reconnections: Int,
    val batteryStart: Int, val batteryEnd: Int, val charging: Boolean, val maxTempC: Float?, val maxThermal: Int, val maxPssMb: Int, val tokensPerSecond: Double,
    val latencies: List<Latency>, val endedBy: String,
) {
    @Serializable data class Latency(val stage: String, val count: Int, val p50: Long, val p90: Long, val max: Long)
}

fun StageSummary.toLatency() = SessionReport.Latency(stage.name, count, p50, p90, max)

class SessionController(
    private val context: Context,
    private val settings: SettingsStore,
    private val router: AudioRouter,
    private val mic: MicSource,
    private val speech: SystemSpeech,
    private val hub: EngineHub,
    private val db: LearningDb,
    private val log: ErrorLog,
    private val probe: DeviceProbe,
) {
    private val idle = MutableStateFlow(SessionView())
    private val _engine = MutableStateFlow<ConversationEngine?>(null)
    val engine: StateFlow<ConversationEngine?> = _engine
    val view: StateFlow<SessionView> get() = _engine.value?.view ?: idle
    val running get() = _engine.value != null

    private var scope: CoroutineScope? = null
    private var startedAt = 0L
    private var errors = 0
    private var reconnections = 0
    private var maxTemp: Float? = null
    private var maxThermal = 0
    private var maxPss = 0
    private var battery0 = -1
    private var micName = ""
    private var metrics = Metrics()

    private val modeListener = AudioManager.OnModeChangedListener { mode ->
        // Llamada entrante o en curso: se cede el micrófono sin exigir permisos de telefonía.
        if (mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL) _engine.value?.pause()
    }
    private val thermalListener = PowerManager.OnThermalStatusChangedListener { s ->
        maxThermal = maxOf(maxThermal, s)
        val e = _engine.value ?: return@OnThermalStatusChangedListener
        e.setLightMode(s >= PowerManager.THERMAL_STATUS_MODERATE || settings.current.performance == PerformanceProfile.BATTERY)
        if (s >= PowerManager.THERMAL_STATUS_CRITICAL) e.pause()
    }

    @Synchronized
    fun begin() {
        if (running) return
        val s = settings.current
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = sc
        metrics = Metrics()
        startedAt = System.currentTimeMillis(); errors = 0; reconnections = 0; maxTemp = null; maxThermal = 0; maxPss = 0; micName = ""
        battery0 = probe.vitals().batteryPct
        hub.inUse = true
        idle.value = SessionView(state = SessionState.INITIALIZING)

        val battery = s.performance == PerformanceProfile.BATTERY
        sc.launch {
            // La carga ocurre antes de crear el motor porque este recibe los motores ya listos.
            val loaded = try {
                Journal.stage("Sesión: cargar motores") { hub.acquire(s) }
            } catch (e: Throwable) {
                log.add("carga de modelos", e)
                failStart(e.message ?: "No se pudieron cargar los modelos"); return@launch
            }
            val engine = ConversationEngine(
                sc, mic, loaded.vad, loaded.asr, loaded.llm, speech,
                SessionConfig(
                    mode = s.mode, profile = s.profile, context = hub.context(s), assist = s.assist, pushToTalk = s.pushToTalk,
                    fixedLanguage = s.fixedLanguage, autoSpeak = s.autoSpeak, partialTranscripts = !battery, alternatives = s.alternatives && !battery,
                ),
                metrics,
                object : SessionListener {
                    override fun onPhrasePracticed(text: String, meaning: String) { if (settings.current.saveLearning) db.savePhrase(text, meaning, practiced = true, s.profile.target) }
                    override fun onError(component: String, error: Throwable) { errors++; log.add(component, error) }
                },
            )
            synchronized(this@SessionController) { if (scope !== sc) return@launch; _engine.value = engine }
            engine.setLightMode(battery)
            engine.start { Journal.stage("Sesión: iniciar síntesis de voz") { speech.ready() } }
            watch(sc, engine)
        }
        router.manager.addOnModeChangedListener(context.mainExecutor, modeListener)
        context.getSystemService(PowerManager::class.java).addThermalStatusListener(context.mainExecutor, thermalListener)
    }

    /** El proceso de IA murió con la sesión abierta: se cierra el micrófono y se explica, sin cerrar la aplicación. */
    fun engineLost(message: String) {
        val e = _engine.value ?: return
        e.stop()
        idle.value = SessionView(state = SessionState.RECOVERABLE_ERROR, notice = message)
        finish(e, "fallo del proceso de IA")
        onFinished?.invoke()
    }

    private fun failStart(message: String) {
        idle.value = SessionView(state = SessionState.RECOVERABLE_ERROR, notice = message)
        finish(null, "error de inicio")
        onFinished?.invoke()
    }

    private fun watch(sc: CoroutineScope, engine: ConversationEngine) {
        sc.launch {
            var headset = router.privateOutput()?.id
            router.devices.drop(1).collect { d ->
                val now = d.privateOutput?.id
                val lost = headset != null && now == null
                val gained = headset == null && now != null
                headset = now
                val choice = settings.current.mic
                if (lost) engine.stopSpeaking()
                // Solo hay que reabrir la captura si el micrófono puede depender del dispositivo que cambió.
                if ((lost || gained) && (choice == MicChoice.HEADSET || choice == MicChoice.EXTERNAL)) {
                    reconnections++
                    engine.reconnect(if (lost) "Auriculares desconectados. Continúo con el micrófono del teléfono." else "Dispositivo de audio conectado.")
                }
            }
        }
        sc.launch {
            while (true) {
                val v = probe.vitals()
                v.batteryTempC?.let { maxTemp = maxOf(maxTemp ?: it, it) }
                maxPss = maxOf(maxPss, v.pssMb + EngineClient.pssMb())
                mic.status.value?.let { micName = it.device }
                delay(10_000)
            }
        }
    }

    /** Cambia de micrófono sin cerrar la sesión. */
    fun changeMicrophone(c: MicChoice) {
        settings.update { it.copy(mic = c) }
        _engine.value?.reconnect("Cambiando a: ${c.label}")
    }

    var onFinished: (() -> Unit)? = null

    fun end(reason: String = "usuario") {
        val turns = _engine.value?.view?.value?.turns.orEmpty()
        val e = _engine.value
        e?.stop()
        val s = settings.current
        if (s.saveHistory && turns.isNotEmpty()) runCatching { db.saveHistory(startedAt, turns) }.onFailure { log.add("historial", it) }
        if (s.saveLearning && e != null) runCatching { db.recordPractice(System.currentTimeMillis() - startedAt) }.onFailure { log.add("aprendizaje", it) }
        idle.value = SessionView()
        finish(e, reason)
    }

    @Synchronized
    private fun finish(e: ConversationEngine?, reason: String) {
        val sc = scope ?: return
        scope = null
        _engine.value = null
        router.manager.removeOnModeChangedListener(modeListener)
        context.getSystemService(PowerManager::class.java).removeThermalStatusListener(thermalListener)
        speech.clear()
        if (e != null) saveReport(reason)
        hub.inUse = false
        sc.cancel()
    }

    // ---------- Informes ----------

    private val reportsFile = File(context.noBackupFilesDir, "sessions.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun reports(): List<SessionReport> = runCatching { json.decodeFromString<List<SessionReport>>(reportsFile.readText()) }.getOrDefault(emptyList())
    fun clearReports() { reportsFile.delete() }

    private fun saveReport(reason: String) {
        val s = settings.current
        val v = probe.vitals()
        val m = metrics.summary()
        val r = SessionReport(
            startedAt, (System.currentTimeMillis() - startedAt) / 60_000.0, s.mode.name, s.speechModel, s.languageModel, s.performance.name, micName.substringBefore(" ·"),
            m.firstOrNull { it.stage == com.speakassist.core.Stage.ASR }?.count ?: 0, errors, metrics.droppedFrames, metrics.cancelledSuggestions, reconnections,
            battery0, v.batteryPct, v.charging, maxTemp, maxThermal, maxPss, metrics.lastTokensPerSecond, m.map { it.toLatency() }, reason,
        )
        runCatching { reportsFile.writeText(json.encodeToString((reports() + r).takeLast(30))) }.onFailure { log.add("informe de sesión", it) }
    }
}
