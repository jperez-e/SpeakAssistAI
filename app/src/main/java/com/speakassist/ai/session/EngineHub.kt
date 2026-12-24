package com.speakassist.ai.session

import android.app.ActivityManager
import android.content.Context
import com.speakassist.ai.data.AppSettings
import com.speakassist.ai.models.ModelStore
import com.speakassist.core.ModelCatalog
import com.speakassist.core.ModelSpec
import com.speakassist.core.PerformanceProfile
import com.speakassist.core.ProfessionalContext
import com.speakassist.core.PromptBuilder
import com.speakassist.core.SessionMode
import com.speakassist.engine.EngineClient
import com.speakassist.engine.LlamaModel
import com.speakassist.engine.SileroVad
import com.speakassist.engine.WhisperRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class MissingModel(message: String) : Exception(message)

data class LoadedEngines(val vad: SileroVad, val asr: WhisperRecognizer, val llm: LlamaModel?, val warning: String?)

/** Dueño único de los motores nativos: carga bajo demanda, reutiliza y libera en orden. */
class EngineHub(private val context: Context, private val store: ModelStore) {
    private val lock = Mutex()
    private var vad: SileroVad? = null
    private var asr: Pair<String, WhisperRecognizer>? = null
    private var llm: Pair<String, LlamaModel>? = null
    val status = MutableStateFlow("Sin cargar")
    /** Impide liberar los motores mientras algo los usa. */
    @Volatile var inUse = false

    private var generation = 0

    /** Si el proceso de IA murió, sus motores ya no existen: se olvidan para volver a cargarlos. */
    private fun forgetDead() {
        if (generation == EngineClient.generation) return
        generation = EngineClient.generation
        llm?.second?.close(); asr?.second?.close(); vad?.close()
        llm = null; asr = null; vad = null
    }

    fun context(s: AppSettings): ProfessionalContext? = if (s.mode == SessionMode.PROFESSIONAL) s.context else null

    suspend fun acquire(s: AppSettings, needLlm: Boolean = true): LoadedEngines = lock.withLock {
        withContext(Dispatchers.IO) {
            forgetDead()
            val threads = Cpu.threads(s.performance)
            status.value = "Cargando detector de voz"
            val v = vad ?: SileroVad.load(context).also { vad = it }

            val speech = requireNotNull(ModelCatalog.byId(s.speechModel)) { "Modelo de voz desconocido" }
            if (asr?.first != speech.id) {
                if (!store.isInstalled(speech)) throw MissingModel("Falta el modelo de voz ${speech.name}. Descárgalo en Modelos.")
                asr?.second?.close(); asr = null
                requireMemory(speech)
                status.value = "Cargando ${speech.name}"
                asr = speech.id to WhisperRecognizer.load(context, store.file(speech), threads)
            }
            val a = asr!!.second.also { it.threads = threads }

            var warning: String? = null
            val language = ModelCatalog.byId(s.languageModel)
            if (needLlm && language != null) {
                if (llm?.first != language.id) {
                    llm?.second?.close(); llm = null
                    if (!store.isInstalled(language)) warning = "Sin modelo de lenguaje: solo habrá transcripción y frases frecuentes."
                    else {
                        requireMemory(language)
                        status.value = "Cargando ${language.name}"
                        llm = language.id to LlamaModel.load(context, store.file(language), language.template, threads, threads)
                    }
                }
                llm?.second?.let {
                    it.setThreads(threads, threads)
                    status.value = "Preparando el modelo"
                    PromptBuilder(it.template, s.profile, context(s)).warmUps(s.mode).forEach { r -> it.warmUp(r) }
                }
            }
            status.value = "Listo"
            LoadedEngines(v, a, if (needLlm) llm?.second else null, warning)
        }
    }

    private fun requireMemory(m: ModelSpec) {
        val info = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val free = info.availMem / 1_048_576
        check(free > m.ramMb * 0.8) { "Memoria insuficiente para ${m.name}: hay $free MB libres y necesita unos ${m.ramMb} MB. Cierra aplicaciones o elige un modelo menor." }
    }

    suspend fun release() = lock.withLock {
        if (inUse) return@withLock
        withContext(Dispatchers.IO) {
            llm?.second?.close(); llm = null
            asr?.second?.close(); asr = null
            vad?.close(); vad = null
            EngineClient.shutdown()
            status.value = "Sin cargar"
        }
    }
}

object Cpu {
    /** Frecuencia máxima por núcleo; vacío si el sistema no la expone. */
    val maxFreqs: List<Long> by lazy {
        (0 until Runtime.getRuntime().availableProcessors()).mapNotNull {
            runCatching { File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }
    }

    /** Hilos sobre los núcleos más rápidos: añadir los lentos suele retrasar a todos. */
    fun threads(p: PerformanceProfile): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        val slowest = maxFreqs.minOrNull() ?: 0
        val fast = maxFreqs.count { it > slowest }.takeIf { it in 2..6 } ?: (cores / 2).coerceAtLeast(2)
        return when (p) {
            PerformanceProfile.PERFORMANCE -> maxOf(fast, 4).coerceAtMost(cores)
            PerformanceProfile.BALANCED -> fast.coerceIn(2, 4)
            PerformanceProfile.BATTERY -> 2
        }
    }
}
