package com.speakassist.ai.diag

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.speakassist.ai.App
import com.speakassist.ai.BuildConfig
import com.speakassist.ai.audio.AudioRouter
import com.speakassist.ai.session.Cpu
import com.speakassist.ai.session.LoadedEngines
import com.speakassist.ai.session.SessionReport
import com.speakassist.ai.session.toLatency
import com.speakassist.core.AudioSource
import com.speakassist.core.ConversationEngine
import com.speakassist.core.Csv
import com.speakassist.core.FRAME
import com.speakassist.core.FactGuard
import com.speakassist.core.Language
import com.speakassist.core.LanguageModel
import com.speakassist.core.LlmStats
import com.speakassist.core.Metrics
import com.speakassist.core.ModelCatalog
import com.speakassist.core.ModelKind
import com.speakassist.core.PromptBuilder
import com.speakassist.core.SAMPLE_RATE
import com.speakassist.core.SessionConfig
import com.speakassist.core.SessionMode
import com.speakassist.core.SessionState
import com.speakassist.core.SpeakResult
import com.speakassist.core.SpeechSynthesizer
import com.speakassist.core.Stage
import com.speakassist.core.TextTools
import com.speakassist.core.Turn
import com.speakassist.core.Speaker
import com.speakassist.core.UserProfile
import com.speakassist.engine.LlamaModel
import com.speakassist.engine.EngineClient
import com.speakassist.engine.EngineCrash
import com.speakassist.engine.Journal
import com.speakassist.engine.WhisperRecognizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import kotlin.math.abs
import kotlin.math.sqrt

@Serializable enum class Outcome(val label: String) { PASS("Correcta"), FAIL("Fallida"), SKIPPED("Omitida"), RUNNING("En curso"), PENDING("Pendiente") }

@Serializable data class TestResult(val id: String, val name: String, val outcome: Outcome = Outcome.PENDING, val ms: Long = 0, val detail: String = "")

@Serializable data class BenchRow(val at: Long, val component: String, val model: String, val threads: Int, val metric: String, val value: Double, val unit: String)

@Serializable data class DiagState(val tests: List<TestResult> = emptyList(), val manual: Map<String, Outcome> = emptyMap(), val bench: List<BenchRow> = emptyList(), val ranAt: Long = 0, val components: List<TestResult> = emptyList())

/** Prueba aislada de un componente. Solo las marcadas como [ai] cargan bibliotecas nativas, siempre en el proceso de IA. */
enum class Component(val title: String, val how: String, val ai: Boolean) {
    MIC("Micrófono", "Graba 2 segundos y comprueba que se cierra. No guarda el audio.", false),
    TTS("Síntesis de voz", "Genera una frase en inglés y otra en español.", false),
    BLUETOOTH("Bluetooth", "Comprueba la conexión, reproduce una frase por los auriculares y abre su micrófono.", false),
    NATIVE("Biblioteca nativa", "Carga el motor de IA sin ningún modelo.", true),
    WHISPER("Whisper", "Carga solo el reconocimiento de voz y transcribe una frase sintética.", true),
    TRANSLATION("Traducción", "Carga solo el modelo de lenguaje y traduce una frase.", true),
    CHAT("Modelo conversacional", "Carga solo el modelo de lenguaje y genera una respuesta.", true),
}

private class Skip(message: String) : Exception(message)

/** Pruebas ejecutadas de verdad en este dispositivo. Usan frases sintéticas propias; nunca audio ni texto del usuario. */
class Diagnostics(private val app: App) {
    private val file = File(app.noBackupFilesDir, "diagnostics.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    val state = MutableStateFlow(runCatching { json.decodeFromString<DiagState>(file.readText()) }.getOrDefault(DiagState()).let { s -> s.copy(tests = s.tests.map(::interrupted), components = s.components.map(::interrupted)) })
    val running = MutableStateFlow<String?>(null)
    private var job: Job? = null

    private val sample = UserProfile(name = "Alex", profession = "IT support", authorizedFacts = "I study software engineering", shareName = true, shareProfession = true)

    /** Una prueba que quedó «en curso» en el arranque anterior no terminó: la app se cerró mientras se ejecutaba. */
    private fun interrupted(t: TestResult) = if (t.outcome == Outcome.RUNNING) t.copy(outcome = Outcome.FAIL, detail = "La aplicación se cerró durante esta prueba") else t

    fun clear() { state.value = DiagState(); file.delete() }
    private fun save() { runCatching { file.writeText(json.encodeToString(state.value)) } }
    fun mark(id: String, o: Outcome) { state.update { it.copy(manual = it.manual + (id to o)) }; save() }
    fun cancel() { job?.cancel() }

    private fun launchExclusive(label: String, block: suspend () -> Unit) {
        if (running.value != null || app.session.running) return
        running.value = label
        app.hub.inUse = true
        job = app.scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) { app.log.add("diagnóstico", e) } finally {
                app.hub.inUse = false
                running.value = null
                state.update { s -> s.copy(tests = s.tests.map { if (it.outcome == Outcome.RUNNING) it.copy(outcome = Outcome.PENDING) else it }, components = s.components.map { if (it.outcome == Outcome.RUNNING) it.copy(outcome = Outcome.PENDING) else it }) }
                save()
            }
        }
    }

    // ---------- Pruebas ----------

    /** Prueba un único componente, partiendo de cero y liberándolo al terminar. */
    fun runComponent(c: Component) = launchExclusive("Probando: ${c.title}") {
        if (c.ai) { app.hub.inUse = false; app.hub.release(); app.hub.inUse = true }
        fun put(r: TestResult) { state.update { s -> s.copy(components = s.components.filter { it.id != c.name } + r) }; save() }
        put(TestResult(c.name, c.title, Outcome.RUNNING))
        val t = System.nanoTime()
        val (o, d) = try {
            Outcome.PASS to Journal.stage("Prueba individual: ${c.title}") { withTimeout(180_000) { component(c) } }
        } catch (e: Skip) { Outcome.SKIPPED to e.message.orEmpty() } catch (e: kotlinx.coroutines.TimeoutCancellationException) { Outcome.FAIL to "Tiempo agotado" } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            app.log.add("prueba ${c.name}", e); Outcome.FAIL to (e.message ?: e.javaClass.simpleName)
        } finally { if (c.ai) withContext(kotlinx.coroutines.NonCancellable) { EngineClient.shutdown() } }
        put(TestResult(c.name, c.title, o, (System.nanoTime() - t) / 1_000_000, d))
    }

    private suspend fun component(c: Component): String {
        val s = app.settings.current
        fun installed(id: String) = ModelCatalog.byId(id)!!.also { if (!app.models.isInstalled(it)) throw Skip("${it.name} no está instalado") }
        suspend fun <T> withLlm(block: suspend (LlamaModel) -> T): T {
            val m = installed(s.languageModel); val th = Cpu.threads(s.performance)
            return withContext(Dispatchers.IO) { LlamaModel.load(app, app.models.file(m), m.template, th, th) }.use { block(it) }
        }
        return when (c) {
            Component.MIC -> captureTest().also { delay(300); check(app.router.manager.activeRecordingConfigurations.isEmpty()) { "El micrófono no se cerró al terminar" } }
            Component.TTS -> (listOf(Language.EN to Q_EN, Language.ES to Q_ES) + s.profile.target.let { l -> SAMPLES[l]?.let { listOf(l to it.first) }.orEmpty() }).map { (l, t) -> "${l.label}: ${voice(t, l)}" }.joinToString(". ")
            Component.BLUETOOTH -> bluetooth()
            Component.NATIVE -> withContext(Dispatchers.IO) { EngineClient.info(app) }
            Component.WHISPER -> {
                val m = installed(s.speechModel)
                withContext(Dispatchers.IO) { WhisperRecognizer.load(app, app.models.file(m), Cpu.threads(s.performance)) }.use { a ->
                    val pcm = app.speech.synthesize(Q_EN, Language.EN)?.to16k()
                    if (pcm != null) recognize(a, Q_EN, Language.EN)
                    // Sin voz del sistema no hay frase que reconocer, pero el cálculo se ejecuta igualmente.
                    else { val t = a.transcribe(FloatArray(SAMPLE_RATE * 2), Language.EN); "Cargado y ejecutado en ${t.processingMs} ms. Sin voz del sistema en inglés no se pudo comprobar el texto." }
                }
            }
            Component.TRANSLATION -> withLlm { translation(it) }
            Component.CHAT -> withLlm { reply(it) }
        }
    }

    private suspend fun bluetooth(): String {
        val types = setOf(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BLE_HEADSET, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, android.media.AudioDeviceInfo.TYPE_HEARING_AID)
        val found = app.router.devices.value.outputs.filter { it.type in types }.map { it.typeName }.distinct()
        if (found.isEmpty()) throw Skip("No hay ningún dispositivo de audio Bluetooth conectado")
        val sound = when (val r = app.speech.speak("This is a test.", Language.EN)) {
            is SpeakResult.Played -> "sonó por ${typeOnly(app.speech.lastRoute)}"
            is SpeakResult.Unavailable -> "sin prueba de sonido: ${r.reason}"
            SpeakResult.NoPrivateOutput -> error("El sistema no enrutó el audio a los auriculares")
        }
        val route = Journal.stage("Activar el micrófono Bluetooth") { app.router.acquire(com.speakassist.ai.data.MicChoice.HEADSET) }
        app.router.release()
        return "Detectado: ${found.joinToString()}; $sound; micrófono: ${if (route.communication) "disponible" else route.fallback ?: "por cable"}"
    }

    private suspend fun captureTest(): String {
        if (!app.probe.granted(Manifest.permission.RECORD_AUDIO)) throw Skip("Sin permiso de micrófono")
        var route = ""
        val frames = withTimeout(10_000) { app.mic.frames().onEach { app.mic.status.value?.let { route = "${typeOnly(it.device)}, ${it.sampleRate} Hz, efectos: ${it.effects.size}" } }.take(62).toList() }
        val all = frames.flatMap { it.asIterable() }
        check(all.any { it != 0f }) { "El sistema entregó solo silencio digital" }
        val rms = sqrt(all.sumOf { (it * it).toDouble() } / all.size)
        return "Nivel medio ${"%.4f".format(rms)}, pico ${"%.3f".format(all.maxOf { abs(it) })}. $route"
    }

    private suspend fun translation(m: LlamaModel): String {
        val (es, stats) = run(m, PromptBuilder(m.template, sample, null).translate(Q_EN, Language.EN))
        check(Regex("dedic|trabaj|vida|profesi|ocupaci", RegexOption.IGNORE_CASE).containsMatchIn(es)) { "Traducción inesperada: $es" }
        return "$es (${"%.1f".format(stats.tokensPerSecond)} tokens/s)"
    }

    private suspend fun reply(m: LlamaModel): String {
        val (r, stats) = run(m, PromptBuilder(m.template, sample, null).reply(Q_EN, emptyList()))
        check(r.isNotEmpty() && FactGuard.unsupported(r, sample.factList() + Q_EN).isEmpty()) { "Respuesta no válida: $r" }
        return "$r (primer token ${stats.firstTokenMs.toLong()} ms)"
    }

    fun runTests() = launchExclusive("Ejecutando pruebas") {
        state.update { it.copy(tests = emptyList(), ranAt = System.currentTimeMillis()) }
        val s = app.settings.current
        var engines: LoadedEngines? = null
        fun need(): LoadedEngines = engines ?: throw Skip("Faltan motores o modelos")
        fun llm(): LlamaModel = need().llm ?: throw Skip("No hay modelo de lenguaje instalado")

        test("permission", "Permiso de micrófono") { if (!app.probe.granted(Manifest.permission.RECORD_AUDIO)) error("No concedido"); "Concedido" }
        test("mic", "Captura del micrófono (2 s)") { captureTest() }
        test("mic_closed", "El micrófono se cierra al terminar") {
            delay(300)
            check(app.router.manager.activeRecordingConfigurations.isEmpty()) { "Sigue habiendo una grabación activa" }; "Sin grabaciones activas"
        }
        test("tts_en", "Síntesis de voz sin conexión en inglés") { voice(Q_EN, Language.EN) }
        test("tts_es", "Síntesis de voz sin conexión en español") { voice(Q_ES, Language.ES) }
        test("models", "Integridad de los modelos seleccionados (SHA-256)") {
            val installed = listOfNotNull(ModelCatalog.byId(s.speechModel), ModelCatalog.byId(s.languageModel)).filter { app.models.isInstalled(it) }
            if (installed.isEmpty()) throw Skip("No hay modelos instalados")
            installed.forEach { check(app.models.verify(it)) { "${it.name} está dañado" } }
            installed.joinToString { it.name }
        }
        // Las pruebas de IA van después: si el proceso aislado muere, las anteriores ya están guardadas.
        test("native", "Biblioteca nativa y variante de CPU") { withContext(Dispatchers.IO) { EngineClient.info(app) } }
        test("load", "Carga y calentamiento de motores") {
            engines = app.hub.acquire(s); engines?.warning ?: "Motores listos"
        }
        test("damaged", "Un modelo dañado se rechaza sin cerrar la app") {
            val bad = File(app.cacheDir, "bad.bin").apply { writeBytes(ByteArray(4096) { (it * 31).toByte() }) }
            try {
                val asr = runCatching { WhisperRecognizer.load(app, bad, 2).close() }
                val lm = runCatching { LlamaModel.load(app, bad, com.speakassist.core.ChatTemplate.CHATML, 2, 2).close() }
                check(asr.isFailure && lm.isFailure) { "Se aceptó un archivo no válido" }
                // Un fallo de enlace con la biblioteca nativa no cuenta como rechazo del modelo.
                listOf(asr, lm).forEach { r -> r.exceptionOrNull()?.let { if (it is LinkageError || it is EngineCrash) throw it } }
            } finally { bad.delete() }
            "Ambos motores informaron del error"
        }
        test("silence", "El silencio no se detecta como voz") {
            val vad = need().vad; vad.reset()
            val max = (0 until 60).maxOf { vad.probability(FloatArray(FRAME)) }
            check(max < 0.5f) { "Probabilidad máxima $max" }; "Probabilidad máxima ${"%.3f".format(max)}"
        }
        test("vad", "Detección de voz sobre habla sintética") {
            val vad = need().vad; vad.reset()
            val pcm = synth(Q_EN, Language.EN)
            val hits = pcm.toList().chunked(FRAME).filter { it.size == FRAME }.count { vad.probability(it.toFloatArray()) >= 0.5f }
            check(hits > 10) { "Solo $hits bloques con voz" }; "$hits bloques con voz"
        }
        test("asr_en", "Reconocimiento en inglés con idioma automático") { recognize(need().asr, Q_EN, Language.EN) }
        test("asr_es", "Reconocimiento en español con idioma automático") { recognize(need().asr, Q_ES, Language.ES) }
        test("translate", "Traducción inglés → español") { translation(llm()) }
        s.profile.target.takeIf { it in SAMPLES }?.let { l ->
            val (text, expected) = SAMPLES.getValue(l)
            val name = l.label.lowercase()
            test("tts_target", "Síntesis de voz sin conexión en $name") { voice(text, l) }
            test("asr_target", "Reconocimiento en $name frente a español") { recognize(need().asr, text, l) }
            test("translate_target", "Traducción $name → español") {
                val (es, _) = run(llm(), PromptBuilder(llm().template, sample.copy(target = l), null).translate(text, l))
                check(expected.containsMatchIn(es)) { "Traducción inesperada: $es" }; es
            }
        }
        test("reply", "Respuesta con información autorizada") { reply(llm()) }
        test("cancel", "Cancelación durante la inferencia") {
            val pb = PromptBuilder(llm().template, sample, null)
            var began = false
            val j = CoroutineScope(Dispatchers.Default).launch { llm().generate(pb.reply("Tell me about your favorite places and why you like them.", emptyList())) { began = true } }
            withTimeout(30_000) { while (!began && j.isActive) delay(2) }
            val t = System.nanoTime(); j.cancelAndJoin()
            val ms = (System.nanoTime() - t) / 1_000_000
            check(ms < 1_500) { "Tardó $ms ms en detenerse" }
            run(llm(), pb.translate("Hello", Language.EN)); "Detenida en $ms ms; el motor sigue utilizable"
        }
        test("pipeline", "Ruta completa con audio sintético") { pipeline(need(), s.speechRate) }
        test("output", "Reproducción privada por auriculares") {
            if (app.router.privateOutput() == null) throw Skip("No hay auriculares conectados")
            when (val r = app.speech.speak("This is a test.", Language.EN)) {
                is SpeakResult.Played -> "Sonó por: ${typeOnly(app.speech.lastRoute)}. Primer audio ${r.firstAudioMs} ms"
                is SpeakResult.Unavailable -> error(r.reason)
                SpeakResult.NoPrivateOutput -> error("El sistema no enrutó el audio a los auriculares")
            }
        }
    }

    private suspend fun test(id: String, name: String, block: suspend () -> String) {
        state.update { it.copy(tests = it.tests + TestResult(id, name, Outcome.RUNNING)) }
        save()
        val t = System.nanoTime()
        val (o, d) = try {
            Outcome.PASS to Journal.stage("Prueba: $name") { withTimeout(180_000) { block() } }
        } catch (e: Skip) { Outcome.SKIPPED to e.message.orEmpty() } catch (e: kotlinx.coroutines.TimeoutCancellationException) { Outcome.FAIL to "Tiempo agotado" } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            app.log.add("prueba $id", e); Outcome.FAIL to (e.message ?: e.javaClass.simpleName)
        }
        val r = TestResult(id, name, o, (System.nanoTime() - t) / 1_000_000, d)
        state.update { s -> s.copy(tests = s.tests.map { if (it.id == id) r else it }) }
        save()
    }

    private suspend fun synth(text: String, l: Language): FloatArray =
        (app.speech.synthesize(text, l) ?: throw Skip("No hay voz sin conexión en ${l.label.lowercase()}")).to16k()

    private suspend fun voice(text: String, l: Language): String {
        val a = app.speech.synthesize(text, l) ?: error("No hay voz sin conexión en ${l.label.lowercase()}. Instálala en los ajustes de Android.")
        check(a.durationMs > 500 && a.samples.any { abs(it) > 0.01f }) { "El audio generado está vacío" }
        return "${a.durationMs} ms de audio a ${a.sampleRate} Hz; ${app.speech.offlineVoices(l).size} voces locales"
    }

    private suspend fun recognize(asr: WhisperRecognizer, text: String, l: Language): String {
        val other = if (l == Language.ES) app.settings.current.profile.target.takeIf { it != l } ?: Language.EN else Language.ES
        val t = asr.transcribe(synth(text, l), null, candidates = setOf(l, other))
        val wer = TextTools.wordErrorRate(text, t.text)
        check(t.language == l) { "Idioma detectado: ${t.language?.code}" }
        check(wer <= 0.34f) { "Error por palabra ${(wer * 100).toInt()} %: ${t.text}" }
        return "Error por palabra ${(wer * 100).toInt()} % en ${t.processingMs} ms"
    }

    private suspend fun run(m: LanguageModel, r: com.speakassist.core.LlmRequest): Pair<String, LlmStats> {
        var text = ""
        val stats = m.generate(r) { text = PromptBuilder.output(it) }
        return text to stats
    }

    /** Alimenta el motor real con voz sintética a velocidad real. La salida de voz se sintetiza pero no suena. */
    private suspend fun pipeline(e: LoadedEngines, rate: Float): String {
        val voice = synth(Q_EN, Language.EN)
        val pcm = FloatArray(SAMPLE_RATE / 2) + voice + FloatArray(SAMPLE_RATE * 2)
        val source = AudioSource {
            flow {
                for (i in 0 until pcm.size / FRAME) { emit(pcm.copyOfRange(i * FRAME, (i + 1) * FRAME)); delay(FRAME * 1000L / SAMPLE_RATE) }
                while (true) { emit(FloatArray(FRAME)); delay(32) }
            }
        }
        val silentSpeech = object : SpeechSynthesizer {
            override suspend fun speak(text: String, language: Language, onStart: () -> Unit): SpeakResult {
                val t = System.nanoTime()
                app.speech.synthesize(text, language) ?: return SpeakResult.Unavailable("Sin voz")
                onStart(); return SpeakResult.Played((System.nanoTime() - t) / 1_000_000)
            }
            override fun mayLeakToMicrophone() = false
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val m = Metrics()
        val engine = ConversationEngine(scope, source, e.vad, e.asr, e.llm, silentSpeech, SessionConfig(mode = SessionMode.COPILOT, profile = sample, alternatives = false), m)
        try {
            engine.start()
            val v = withTimeout(90_000) { engine.view.first { (it.suggestionComplete && it.suggestion?.meaning?.isNotEmpty() == true) || it.state == SessionState.RECOVERABLE_ERROR || (e.llm == null && it.turns.isNotEmpty()) } }
            check(v.state != SessionState.RECOVERABLE_ERROR) { v.notice ?: "Error del motor" }
            delay(500)
            engine.stop()
            check(!engine.view.value.microphoneOpen) { "La captura siguió abierta" }
            val sum = m.summary()
            sum.forEach { row("Ruta completa", "${app.settings.current.speechModel} + ${app.settings.current.languageModel}", Cpu.threads(app.settings.current.performance), it.stage.name, it.p50.toDouble(), "ms") }
            return sum.joinToString { "${it.stage.label}: ${it.p50} ms" }
        } finally { engine.stop(); scope.cancel() }
    }

    // ---------- Rendimiento ----------

    private fun row(component: String, model: String, threads: Int, metric: String, value: Double, unit: String) =
        state.update { it.copy(bench = (it.bench + BenchRow(System.currentTimeMillis(), component, model, threads, metric, value, unit)).takeLast(400)) }

    /** Compara modelos instalados y número de hilos. Mide, no estima. */
    fun runBenchmark() = launchExclusive("Midiendo rendimiento") {
        app.hub.inUse = false; app.hub.release(); app.hub.inUse = true
        state.update { it.copy(bench = emptyList()) }
        vitals("inicio")
        val clips = listOf(Q_EN, "I have a problem with my computer. It doesn't turn on since yesterday morning.").mapNotNull { t -> app.speech.synthesize(t, Language.EN)?.to16k()?.let { t to it } }
        val sweeps = listOf(2, 4, 6).filter { it <= Runtime.getRuntime().availableProcessors() }
        for (m in ModelCatalog.all.filter { it.kind == ModelKind.SPEECH && app.models.isInstalled(it) }) {
            if (clips.isEmpty()) break
            running.value = "Midiendo ${m.name}"
            withContext(Dispatchers.IO) {
                val t = System.nanoTime()
                WhisperRecognizer.load(app, app.models.file(m), 4).use { a ->
                    row("Reconocimiento", m.id, 4, "carga", (System.nanoTime() - t) / 1e6, "ms")
                    a.transcribe(clips[0].second, Language.EN)
                    for (th in sweeps) {
                        a.threads = th
                        clips.forEachIndexed { i, (text, pcm) ->
                            val r = List(3) { a.transcribe(pcm, Language.EN) }
                            row("Reconocimiento", m.id, th, "frase ${i + 1} (${pcm.size * 1000L / SAMPLE_RATE} ms de audio)", r.map { it.processingMs }.sorted()[1].toDouble(), "ms")
                            if (th == sweeps.last()) row("Reconocimiento", m.id, th, "error por palabra, frase ${i + 1}", TextTools.wordErrorRate(text, r.last().text) * 100.0, "%")
                        }
                    }
                }
            }
            vitals("tras ${m.id}")
        }
        for (m in ModelCatalog.all.filter { it.kind == ModelKind.LANGUAGE && app.models.isInstalled(it) }) {
            running.value = "Midiendo ${m.name}"
            withContext(Dispatchers.IO) {
                val t = System.nanoTime()
                LlamaModel.load(app, app.models.file(m), m.template, 4, 4).use { l ->
                    row("Lenguaje", m.id, 4, "carga", (System.nanoTime() - t) / 1e6, "ms")
                    val pb = PromptBuilder(m.template, sample, null)
                    val history = listOf(Turn(1, Speaker.OTHER, Language.EN, "Nice to meet you."), Turn(2, Speaker.USER, Language.EN, "Nice to meet you too."))
                    for ((i, th) in sweeps.withIndex()) {
                        l.setThreads(th, th)
                        val w = System.nanoTime()
                        if (i == 0) { pb.warmUps(SessionMode.COPILOT).forEach { r -> l.warmUp(r) }; row("Lenguaje", m.id, th, "calentamiento de 3 prefijos", (System.nanoTime() - w) / 1e6, "ms") }
                        val r = List(3) { val b = System.nanoTime(); run(l, pb.translate(Q_EN, Language.EN)); val s = run(l, pb.reply(Q_EN, history)).second; s to (System.nanoTime() - b) / 1e6 }.sortedBy { it.second }[1]
                        row("Lenguaje", m.id, th, "primer token de la respuesta", r.first.firstTokenMs, "ms")
                        row("Lenguaje", m.id, th, "generación", r.first.tokensPerSecond, "tokens/s")
                        row("Lenguaje", m.id, th, "traducción + respuesta", r.second, "ms")
                        row("Lenguaje", m.id, th, "evaluación del texto nuevo", (r.first.promptTokens - r.first.cachedTokens) * 1000.0 / r.first.promptMs.coerceAtLeast(1.0), "tokens/s")
                    }
                }
            }
            vitals("tras ${m.id}")
        }
        running.value = "Midiendo síntesis"
        app.speech.clear()
        for (text in listOf(Q_EN, "I work in IT support.")) {
            val t = System.nanoTime(); app.speech.synthesize(text, Language.EN)?.let { row("Síntesis", app.speech.engineName().orEmpty(), 0, "frase de ${text.split(' ').size} palabras", (System.nanoTime() - t) / 1e6, "ms") }
        }
    }

    private fun vitals(moment: String) {
        val v = app.probe.vitals()
        row("Sistema", moment, 0, "PSS de la app", (v.pssMb + EngineClient.pssMb()).toDouble(), "MB")
        row("Sistema", moment, 0, "RAM disponible", v.availMb.toDouble(), "MB")
        v.batteryTempC?.let { row("Sistema", moment, 0, "temperatura de batería", it.toDouble(), "°C") }
        row("Sistema", moment, 0, "nivel térmico", v.thermal.toDouble(), "0-6")
        row("Sistema", moment, 0, "batería", v.batteryPct.toDouble(), "%")
    }

    // ---------- Exportación ----------

    @Serializable private data class DeviceExport(
        val generatedAt: String, val app: String, val device: Map<String, String>, val permissions: Map<String, Boolean>, val ramAvailableMb: Int, val ramTotalMb: Int, val appPssMb: Int, val enginePssMb: Int, val unexpectedExits: List<CrashReport>,
        val batteryPercent: Int, val batteryTempC: Float?, val thermalStatus: String, val thermalHeadroom: Float?, val microphones: List<String>, val outputs: List<String>, val privateOutput: String?,
        val lastSpeechRoute: String?, val speechEngine: String?, val offlineVoicesEn: Int, val offlineVoicesEs: Int, val nativeInfo: String, val engines: String, val models: Map<String, String>, val configuration: Map<String, String>,
    )
    @Serializable private data class ResultsExport(val generatedAt: String, val app: String, val automaticRanAt: String?, val components: List<TestResult>, val automatic: List<TestResult>, val manual: Map<String, String>, val sessions: List<SessionReport>, val note: String)

    /** Genera los cuatro archivos. No incluyen audio, transcripciones, frases del perfil ni nombres de dispositivos Bluetooth. */
    suspend fun export(): List<File> = withContext(Dispatchers.IO) {
        runCatching { app.crashes.collect() }.onFailure { app.log.add("historial de cierres", it) }
        val dir = File(app.cacheDir, "export").apply { deleteRecursively(); mkdirs() }
        val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        val at = Instant.now().toString()
        val v = app.probe.vitals(); val d = app.router.devices.value; val s = app.settings.current
        val device = DeviceExport(
            at, version, app.probe.facts(), app.probe.permissions(), v.availMb, v.totalMb, v.pssMb, EngineClient.pssMb(), app.crashes.state.value, v.batteryPct, v.batteryTempC, DeviceProbe.thermalName(v.thermal), v.headroom,
            d.inputs.map { it.typeName }, d.outputs.map { it.typeName }, d.privateOutput?.typeName, typeOnly(app.speech.lastRoute), app.speech.engineName(),
            app.speech.offlineVoices(Language.EN).size, app.speech.offlineVoices(Language.ES).size, EngineClient.lastInfo ?: "No se ha cargado desde que se abrió la app", app.hub.status.value,
            app.models.status.value.mapValues { it.value.label },
            mapOf("modo" to s.mode.name, "micrófono" to s.mic.name, "rendimiento" to s.performance.name, "voz" to s.speechModel, "lenguaje" to s.languageModel, "hilos" to "${Cpu.threads(s.performance)}"),
        )
        val st = state.value
        val results = ResultsExport(
            at, version, st.ranAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() }, st.components, st.tests.map { it.copy(detail = if (it.id in TEXT_TESTS && it.outcome == Outcome.PASS) it.detail else com.speakassist.core.Redactor.redact(it.detail)) },
            ManualCheck.entries.associate { it.title to (st.manual[it.name] ?: Outcome.PENDING).label }, app.session.reports(),
            "Las pruebas automáticas usan frases sintéticas propias. Las manuales reflejan lo que marcó la persona que probó.",
        )
        val csv = (listOf(Csv.row("fecha", "componente", "modelo", "hilos", "metrica", "valor", "unidad")) + st.bench.map { Csv.row(Instant.ofEpochMilli(it.at), it.component, it.model, it.threads, it.metric, it.value, it.unit) }).joinToString("\n", postfix = "\n")
        listOf(
            File(dir, "Diagnostico-Dispositivo.json").apply { writeText(json.encodeToString(device)) },
            File(dir, "Resultados-Pruebas.json").apply { writeText(json.encodeToString(results)) },
            File(dir, "Benchmark-Rendimiento.csv").apply { writeText(csv) },
            File(dir, "Registro-Errores.txt").apply { writeText(app.log.text() + "\n" + app.crashes.text()) },
        )
    }

    suspend fun shareIntent(): Intent {
        val uris = ArrayList(export().map { FileProvider.getUriForFile(app, "${app.packageName}.files", it) })
        return Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartir resultados")
    }

    suspend fun saveToDownloads(): Int = export().let { files ->
        withContext(Dispatchers.IO) {
            files.forEach { f ->
                val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                    put(MediaStore.Downloads.MIME_TYPE, when (f.extension) { "json" -> "application/json"; "csv" -> "text/csv"; else -> "text/plain" })
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SpeakAssist")
                }) ?: error("No se pudo crear ${f.name}")
                app.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
            }
            files.size
        }
    }

    companion object {
        const val Q_EN = "What do you do for a living?"
        const val Q_ES = "¿Dónde está la estación de tren más cercana?"
        /** Frase de prueba de los demás idiomas y lo que debe aparecer al traducirla. */
        private val SAMPLES = mapOf(
            Language.FR to ("Où se trouve la gare la plus proche ?" to Regex("estaci", RegexOption.IGNORE_CASE)),
            Language.DE to ("Wo ist der nächste Bahnhof?" to Regex("estaci", RegexOption.IGNORE_CASE)),
            Language.PT to ("Onde fica a estação de trem mais próxima?" to Regex("estaci", RegexOption.IGNORE_CASE)),
        )
        private val TEXT_TESTS = setOf("translate", "translate_target", "reply", "native", "mic", "output")
        /** El nombre de un dispositivo Bluetooth suele incluir el de su dueño: a los resultados exportables solo llega el tipo. */
        fun typeOnly(route: String?): String? = route?.substringBefore(" ·")
        fun routeName(d: com.speakassist.ai.audio.DeviceLabel?) = d?.let { "${it.typeName} · ${it.name}" } ?: "Ninguna"
    }
}

/** Escenarios que requieren una persona, un lugar o un accesorio reales. */
enum class ManualCheck(val title: String, val how: String) {
    ENGLISH("Conversación real en inglés", "Pide a alguien que te haga tres preguntas en inglés."),
    SPANISH("Conversación en español", "Habla en español en modo Copiloto: debe darte la frase en inglés."),
    NOISE("Ruido ambiental", "Repite la prueba con televisión o calle de fondo."),
    SILENCE("Silencios prolongados", "Deja la sesión abierta 2 minutos en silencio: no debe inventar texto."),
    BT_LISTEN("Audio por auriculares Bluetooth", "La sugerencia se oye en los auriculares y no por el altavoz."),
    BT_MIC("Micrófono de los auriculares", "Elige ese micrófono en la sesión y habla."),
    SWITCH("Cambio al micrófono del teléfono", "Cambia de micrófono sin cerrar la sesión."),
    UNPLUG("Desconexión de los auriculares", "Apágalos mientras suena una frase: debe callar y seguir escuchando."),
    AIRPLANE("Modo avión con Bluetooth", "Activa modo avión, reactiva Bluetooth y usa el Copiloto."),
    RESTART("Reinicio de la aplicación", "Ciérrala desde recientes y vuelve a abrirla."),
    CALL("Llamada entrante", "Recibe una llamada durante la sesión: debe pausarse."),
    ECHO("Sin retroalimentación", "La app no transcribe ni responde a su propia voz."),
    S30("Sesión de 30 minutos", "Los datos de la sesión se añaden solos al informe."),
    S60("Sesión de 60 minutos", "Los datos de la sesión se añaden solos al informe."),
    STOP("Finalización segura", "Al finalizar desaparece el indicador verde de micrófono de Android."),
}
