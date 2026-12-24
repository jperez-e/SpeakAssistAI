package com.speakassist.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.math.sqrt

data class SessionConfig(
    val mode: SessionMode = SessionMode.COPILOT,
    val profile: UserProfile = UserProfile(),
    val context: ProfessionalContext? = null,
    val assist: AssistLevel = AssistLevel.FULL,
    /** true = pulsar para escuchar; false = detección automática de voz. */
    val pushToTalk: Boolean = false,
    /** nulo = detectar idioma en cada intervención. */
    val fixedLanguage: Language? = null,
    val autoSpeak: Boolean = true,
    val partialTranscripts: Boolean = true,
    val alternatives: Boolean = true,
    val historyTurns: Int = 4,
    val segmenter: SegmenterConfig = SegmenterConfig(),
    val asrTimeoutMs: Long = 20_000,
    val llmTimeoutMs: Long = 30_000,
    val partialEveryMs: Int = 1_500,
)

data class SessionView(
    val state: SessionState = SessionState.IDLE,
    /** Verdadero solo mientras la fuente de audio está entregando muestras. */
    val microphoneOpen: Boolean = false,
    val level: Float = 0f,
    val partial: String = "",
    val turns: List<Turn> = emptyList(),
    val kind: UtteranceKind? = null,
    val suggestion: Suggestion? = null,
    val suggestionComplete: Boolean = false,
    val alternatives: List<Suggestion> = emptyList(),
    val correction: Pair<String, String>? = null,
    val processing: Boolean = false,
    val nextIsUser: Boolean = false,
    val notice: String? = null,
)

interface SessionListener {
    /** Una frase que el usuario repitió o se le mostró; se guarda solo con autorización. */
    fun onPhrasePracticed(text: String, meaning: String) {}
    fun onError(component: String, error: Throwable) {}
}

/**
 * Orquesta micrófono → VAD → ASR → traducción/respuesta → voz.
 * - Captura, reconocimiento y generación corren en paralelo con colas acotadas que descartan lo más antiguo.
 * - Una intervención nueva cancela la sugerencia anterior.
 * - Ningún texto se persiste aquí: vive en memoria y desaparece al terminar.
 */
class ConversationEngine(
    private val scope: CoroutineScope,
    private val source: AudioSource,
    private val vad: VoiceActivityDetector,
    private val asr: SpeechRecognizer,
    private val llm: LanguageModel?,
    private val tts: SpeechSynthesizer,
    private val config: SessionConfig,
    private val metrics: Metrics = Metrics(),
    private val listener: SessionListener = object : SessionListener {},
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Utterance(val pcm: FloatArray, val endedAt: Long)

    private val _view = MutableStateFlow(SessionView())
    val view: StateFlow<SessionView> = _view.asStateFlow()

    private val machine = SessionStateMachine { s -> _view.update { it.copy(state = s) } }
    private val prompts = llm?.let { PromptBuilder(it.template, config.profile, config.context) }
    private val segmenter = Segmenter(config.segmenter)

    private var captureJob: Job? = null
    private var asrJob: Job? = null
    private var partialJob: Job? = null
    private var respondJob: Job? = null
    private var speakJob: Job? = null
    private val asrLock = Mutex()
    private val speakLock = Mutex()
    private val utterances = Channel<Utterance>(2, BufferOverflow.DROP_OLDEST)

    @Volatile private var ended = false
    @Volatile private var pttDown = false
    @Volatile private var playing = false
    @Volatile private var muteUntil = 0L
    @Volatile private var lastSpoken: Pair<String, String>? = null
    @Volatile private var lightMode = false
    private var lastHeard: Turn? = null
    private var nextId = 1L
    private var failures = 0

    private val native get() = config.profile.native
    private val target get() = config.profile.target

    // ---------- Control ----------

    /** [prepare] carga y calienta motores; se ejecuta en el estado Inicializando. */
    fun start(prepare: suspend () -> Unit = {}) {
        if (ended || !machine.moveTo(SessionState.INITIALIZING)) return
        scope.launch {
            try {
                prepare()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                fail("inicio", e, "No se pudo iniciar: ${e.message}")
                return@launch
            }
            if (ended || machine.state != SessionState.INITIALIZING) return@launch
            asrJob = scope.launch { for (u in utterances) handle(u) }
            openMicrophone()
        }
    }

    fun pause() {
        if (ended || !machine.moveTo(SessionState.PAUSED)) return
        closeMicrophone()
        stopSpeaking()
        cancelResponse()
        while (utterances.tryReceive().isSuccess) Unit
        _view.update { it.copy(notice = null, partial = "") }
    }

    fun resume() {
        if (ended || machine.state !in setOf(SessionState.PAUSED, SessionState.RECOVERABLE_ERROR, SessionState.RECONNECTING)) return
        failures = 0
        openMicrophone()
    }

    /** El dispositivo de audio cambió: reabre el micrófono si la sesión estaba activa. */
    fun reconnect(reason: String) {
        if (ended || !machine.state.active) return
        machine.moveTo(SessionState.RECONNECTING)
        _view.update { it.copy(notice = reason) }
        val old = captureJob
        captureJob = null
        old?.cancel()
        scope.launch {
            old?.join()
            if (!ended && machine.state == SessionState.RECONNECTING) openMicrophone()
        }
    }

    /** Detiene todo de inmediato. El motor no se puede reutilizar. */
    fun stop() {
        if (ended) return
        ended = true
        closeMicrophone()
        stopSpeaking()
        partialJob?.cancel(); respondJob?.cancel(); asrJob?.cancel()
        utterances.cancel()
        machine.moveTo(SessionState.FINISHED)
        _view.update { SessionView(state = SessionState.FINISHED) }
        lastHeard = null; lastSpoken = null
    }

    fun setTalking(down: Boolean) {
        if (!config.pushToTalk) return
        if (down) stopSpeaking()
        pttDown = down
    }

    /** La próxima intervención es mía (no hay identificación automática de hablantes). */
    fun markNextAsUser(value: Boolean) = _view.update { it.copy(nextIsUser = value) }

    /** Sobrecarga térmica o de memoria: se renuncia a parciales y alternativas. */
    fun setLightMode(on: Boolean) { lightMode = on }

    fun repeatLast() {
        val s = _view.value.suggestion?.takeIf { _view.value.suggestionComplete }
        val (text, meaning) = s?.let { it.text to it.meaning } ?: lastSpoken ?: return
        say(text, meaning, if (s != null) target else languageOfLastSpoken)
    }

    fun speakSuggestion(s: Suggestion) = say(s.text, s.meaning, target)

    fun stopSpeaking() { speakJob?.cancel() }

    /** Pide una sugerencia sobre lo último escuchado, sea cual sea el nivel de ayuda. */
    fun requestSuggestion() {
        val heard = lastHeard ?: return _view.update { it.copy(notice = "Aún no he escuchado ninguna intervención.") }
        scope.launch { respond { answer(heard, now(), forced = true) } }
    }

    /** Traductor inverso con texto escrito. */
    fun composeFromText(text: String) {
        val clean = text.trim().take(500)
        if (clean.isEmpty()) return
        val turn = addTurn(Speaker.USER, native, clean)
        scope.launch { respond { reverse(turn, now()) } }
    }

    // ---------- Captura ----------

    private fun openMicrophone() {
        if (captureJob?.isActive == true) return
        segmenter.reset(); vad.reset()
        captureJob = scope.launch {
            // Cola acotada: si el VAD se retrasa se pierde lo más antiguo en vez de acumular memoria.
            val queue = Channel<FloatArray>(64, BufferOverflow.DROP_OLDEST) { metrics.droppedFrames++ }
            try {
                coroutineScope {
                    launch {
                        try { source.frames().collect { queue.send(it) } } finally { queue.close() }
                    }
                    var first = true
                    for (f in queue) {
                        if (first) {
                            first = false
                            machine.moveTo(SessionState.LISTENING)
                            _view.update { it.copy(microphoneOpen = true) }
                        }
                        onFrame(f)
                    }
                }
                if (!ended && machine.state.active) throw IllegalStateException("La captura de audio se interrumpió")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                fail("micrófono", e, e.message ?: "No se pudo usar el micrófono")
            } finally {
                _view.update { it.copy(microphoneOpen = false, level = 0f) }
            }
        }
    }

    private fun closeMicrophone() {
        captureJob?.cancel(); captureJob = null
        partialJob?.cancel()
        pttDown = false
        _view.update { it.copy(microphoneOpen = false, level = 0f) }
    }

    private var levelTick = 0
    private val ptt = ArrayList<FloatArray>()
    private var lastPartialMs = 0

    private fun onFrame(f: FloatArray) {
        if (levelTick++ % 4 == 0) {
            var e = 0f
            for (s in f) e += s * s
            val rms = sqrt(e / f.size)
            _view.update { it.copy(level = (rms * 8).coerceAtMost(1f)) }
        }
        // Semidúplex solo si el sonido puede volver al micrófono.
        if ((playing || now() < muteUntil) && tts.mayLeakToMicrophone()) {
            if (segmenter.speaking) { segmenter.reset(); toListening() }
            vad.reset(); ptt.clear()
            return
        }
        if (config.pushToTalk) return onPushToTalkFrame(f)

        when (val e = segmenter.push(f, vad.probability(f))) {
            SegmentEvent.SpeechStarted -> { lastPartialMs = 0; machine.moveTo(SessionState.VOICE_DETECTED) }
            is SegmentEvent.SpeechEnded -> { vad.reset(); submit(e.pcm) }
            SegmentEvent.Discarded -> { vad.reset(); partialJob?.cancel(); _view.update { it.copy(partial = "") }; toListening() }
            null -> if (segmenter.speaking) maybePartial(segmenter.currentMs) { segmenter.current() }
        }
    }

    private fun onPushToTalkFrame(f: FloatArray) {
        if (pttDown) {
            if (ptt.isEmpty()) { lastPartialMs = 0; machine.moveTo(SessionState.VOICE_DETECTED) }
            ptt.add(f)
        }
        val ms = ptt.size * FRAME * 1000 / SAMPLE_RATE
        if (ptt.isNotEmpty() && (!pttDown || ms >= config.segmenter.maxSpeechMs)) {
            val pcm = joinPtt()
            ptt.clear()
            if (ms >= config.segmenter.minSpeechMs) submit(pcm) else toListening()
        } else if (ptt.isNotEmpty()) maybePartial(ms) { joinPtt() }
    }

    private fun joinPtt() = FloatArray(ptt.size * FRAME) { ptt[it / FRAME][it % FRAME] }

    private fun maybePartial(ms: Int, audio: () -> FloatArray) {
        if (!config.partialTranscripts || lightMode || ms - lastPartialMs < config.partialEveryMs) return
        if (partialJob?.isActive == true || asrLock.isLocked) return
        lastPartialMs = ms
        val pcm = audio()
        partialJob = scope.launch {
            try {
                val t = asrLock.withLock { withTimeout(config.asrTimeoutMs) { asr.transcribe(pcm, config.fixedLanguage, partial = true, candidates = setOf(native, target)) } }
                metrics.record(Stage.ASR_PARTIAL, t.processingMs)
                if (TranscriptFilter.isUsable(t)) _view.update { it.copy(partial = TranscriptFilter.clean(t.text)) }
            } catch (_: TimeoutCancellationException) {
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                listener.onError("reconocimiento parcial", e)
            }
        }
    }

    private fun submit(pcm: FloatArray) {
        machine.moveTo(SessionState.TRANSCRIBING)
        utterances.trySend(Utterance(pcm, now()))
    }

    // ---------- Reconocimiento ----------

    private suspend fun handle(u: Utterance) {
        partialJob?.cancelAndJoin()
        val t = try {
            asrLock.withLock { withTimeout(config.asrTimeoutMs) { asr.transcribe(u.pcm, config.fixedLanguage, candidates = setOf(native, target)) } }
        } catch (e: TimeoutCancellationException) {
            return stumble("reconocimiento", IllegalStateException("tiempo agotado"), "El reconocimiento tardó demasiado.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return stumble("reconocimiento", e, "Falló el reconocimiento de voz.")
        }
        if (ended || machine.state == SessionState.PAUSED) return
        metrics.record(Stage.ASR, t.processingMs)
        _view.update { it.copy(partial = "") }
        val text = TranscriptFilter.clean(t.text)
        if (!TranscriptFilter.isUsable(t.copy(text = text))) return toListening()
        failures = 0
        val language = config.fixedLanguage ?: t.language
        if (language != native && language != target) {
            _view.update { it.copy(notice = "Idioma no compatible con esta sesión; intervención ignorada.") }
            return toListening()
        }
        route(text, language, u.endedAt)
    }

    private suspend fun route(text: String, language: Language, endedAt: Long) {
        val spoken = lastSpoken
        val repeated = spoken != null && TextTools.similarity(spoken.first, text) >= 0.6f
        val marked = _view.value.nextIsUser
        if (repeated && spoken != null) {
            // Es el usuario repitiendo la sugerencia (o eco del altavoz): no se responde a sí mismo.
            addTurn(Speaker.USER, language, text, spoken.second)
            if (language == target) listener.onPhrasePracticed(spoken.first, spoken.second)
            _view.update { it.copy(nextIsUser = false) }
            return toListening()
        }
        if (marked) _view.update { it.copy(nextIsUser = false) }

        if (language == native && native != target) {
            val mine = config.mode != SessionMode.INTERPRETER || marked
            val turn = addTurn(if (mine) Speaker.USER else Speaker.OTHER, language, text)
            respond { if (mine) reverse(turn, endedAt) else translateOnly(turn, endedAt, speak = false) }
            return
        }
        if (marked) {
            val turn = addTurn(Speaker.USER, language, text)
            respond { if (config.assist == AssistLevel.CORRECTION || config.mode == SessionMode.LEARNING) correct(turn) else translateOnly(turn, endedAt, speak = false) }
            return
        }
        val turn = addTurn(Speaker.OTHER, language, text)
        lastHeard = turn
        _view.update { it.copy(kind = UtteranceClassifier.classify(text), correction = null) }
        respond {
            when {
                config.mode == SessionMode.INTERPRETER || config.mode == SessionMode.REVERSE -> translateOnly(turn, endedAt, speak = config.mode == SessionMode.INTERPRETER)
                config.assist == AssistLevel.INDEPENDENT -> clearSuggestion()
                config.assist == AssistLevel.CORRECTION -> { clearSuggestion(); translateOnly(turn, endedAt, speak = false) }
                else -> answer(turn, endedAt, forced = false)
            }
        }
    }

    // ---------- Respuesta ----------

    /** Sustituye la respuesta en curso: lo reciente tiene prioridad. */
    private suspend fun respond(block: suspend () -> Unit) {
        respondJob?.let { if (it.isActive) { metrics.cancelledSuggestions++; it.cancelAndJoin() } }
        if (ended || machine.state == SessionState.PAUSED) return
        respondJob = scope.launch {
            _view.update { it.copy(processing = true) }
            try {
                withTimeout(config.llmTimeoutMs) { block() }
            } catch (e: TimeoutCancellationException) {
                stumble("respuesta", IllegalStateException("tiempo agotado"), "La respuesta tardó demasiado.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                stumble("respuesta", e, "Falló la generación de la respuesta.")
            } finally {
                _view.update { it.copy(processing = false) }
            }
            if (!playing) toListening()
        }
    }

    private fun cancelResponse() { respondJob?.cancel(); _view.update { it.copy(processing = false) } }

    private fun clearSuggestion() = _view.update { it.copy(suggestion = null, suggestionComplete = false, alternatives = emptyList(), notice = null) }

    private suspend fun answer(heard: Turn, startedAt: Long, forced: Boolean) {
        clearSuggestion()
        val quick = if (native == Language.ES) QuickReplies.find(heard.text, target) else null
        if (quick != null) {
            setTranslation(heard.id, quick.translation)
            publish(Suggestion(quick.reply, quick.meaning), startedAt, forced)
            return
        }
        val fixed = cannedDecision(heard.text)
        if (fixed != null) {
            // La app no contesta por el usuario: ofrece las frases de inmediato y traduce lo que oyó.
            _view.update { it.copy(alternatives = fixed.drop(1)) }
            publish(fixed.first(), startedAt, forced)
            if (prompts != null) translateOnly(heard, startedAt, speak = false)
            return
        }
        val pb = prompts ?: return noModel()
        translateOnly(heard, startedAt, speak = false)
        machine.moveTo(SessionState.GENERATING)
        val begin = now()
        val reply = generate(pb.reply(heard.text, history(heard))) { t -> _view.update { it.copy(suggestion = Suggestion(t, "")) } }
        if (reply.isEmpty()) throw IllegalStateException("El modelo no produjo una respuesta válida")
        metrics.record(Stage.REPLY, now() - begin)
        val commits = UtteranceClassifier.commits(reply, target)
        val s = Suggestion(reply, "", unverified = unsupported(reply, heard), choice = commits)
        if (commits) _view.update { it.copy(alternatives = listOf(QuickReplies.deferral(target))) }
        // La voz empieza en cuanto la frase está completa, sin esperar a su traducción.
        publish(s, startedAt, forced)
        generate(pb.translate(reply, target)) { t -> _view.update { it.copy(suggestion = s.copy(meaning = t)) } }
        lastSpoken = _view.value.suggestion?.let { it.text to it.meaning } ?: lastSpoken
        if (config.alternatives && !lightMode && (forced || config.assist == AssistLevel.FULL)) offerAlternatives(pb, heard, reply)
    }

    /** Decisiones, invitaciones y datos personales ausentes: respuestas fijas, nunca generadas. */
    private fun cannedDecision(heard: String): List<Suggestion>? {
        if (target == Language.ES) return null
        if (UtteranceClassifier.requiresDecision(heard, target)) return listOf(QuickReplies.deferral(target))
        val facts = config.profile.factList()
        return PersonalTopics.invitation(heard, target) ?: PersonalTopics.missing(heard, facts, target)?.let { listOf(it) } ?: PersonalTopics.yesOrNo(heard, facts, target)
    }

    private suspend fun offerAlternatives(pb: PromptBuilder, heard: Turn, natural: String) {
        val seen = mutableSetOf(TextTools.normalize(natural))
        for (style in listOf(Suggestion.Style.SHORT, Suggestion.Style.PROFESSIONAL)) {
            if (lightMode) return
            val text = generate(pb.reply(heard.text, history(heard), style)) {}
            if (text.isEmpty() || !seen.add(TextTools.normalize(text))) continue
            val meaning = generate(pb.translate(text, target)) {}
            _view.update { it.copy(alternatives = it.alternatives + Suggestion(text, meaning, style, unverified = unsupported(text, heard))) }
        }
    }

    private suspend fun translateOnly(turn: Turn, startedAt: Long, speak: Boolean) {
        if (speak) clearSuggestion()
        val pb = prompts
        val quick = if (turn.language == target && native == Language.ES) QuickReplies.find(turn.text, target) else null
        val to = if (turn.language == native) target else native
        val text = quick?.translation ?: run {
            if (pb == null) return noModel()
            machine.moveTo(SessionState.TRANSLATING)
            val begin = now()
            generate(pb.translate(turn.text, turn.language)) { t -> setTranslation(turn.id, t) }.also { metrics.record(Stage.TRANSLATION, now() - begin) }
        }
        if (text.isEmpty()) throw IllegalStateException("Traducción vacía")
        setTranslation(turn.id, text, lost(turn.text, turn.language, text, to))
        if (speak) {
            metrics.record(Stage.END_TO_END, now() - startedAt)
            if (config.autoSpeak) say(text, turn.text, to, startedAt)
        }
    }

    /** El usuario habla en su idioma: se obtiene la frase para decirla en el otro. */
    private suspend fun reverse(turn: Turn, startedAt: Long) {
        clearSuggestion()
        val pb = prompts ?: return noModel()
        machine.moveTo(SessionState.TRANSLATING)
        val begin = now()
        val phrase = generate(pb.translate(turn.text, native)) { t -> _view.update { it.copy(suggestion = Suggestion(t, turn.text)) } }
        metrics.record(Stage.TRANSLATION, now() - begin)
        if (phrase.isEmpty()) throw IllegalStateException("Traducción vacía")
        setTranslation(turn.id, phrase)
        publish(Suggestion(phrase, turn.text, unverified = lost(turn.text, native, phrase, target)), startedAt, forced = true)
    }

    private suspend fun correct(turn: Turn) {
        clearSuggestion()
        val pb = prompts ?: return noModel()
        machine.moveTo(SessionState.GENERATING)
        val fixed = generate(pb.correct(turn.text)) {}
        if (fixed.isEmpty()) return
        val changed = TextTools.compare(fixed, turn.text).filter { !it.recognized }.joinToString(", ") { it.word }
        // La explicación sale de comparar ambas frases, no del modelo, para no enseñar reglas inventadas.
        val note = if (TextTools.normalize(fixed) == TextTools.normalize(turn.text)) "Bien dicho: no hace falta cambiar nada." else if (changed.isEmpty()) "Sobraba alguna palabra o el orden era otro." else "Fíjate en: $changed"
        _view.update { it.copy(correction = fixed to note) }
        translateOnly(turn, now(), speak = false)
    }

    /** Muestra la sugerencia lista y la reproduce si el nivel de ayuda incluye la frase completa. */
    private fun publish(s: Suggestion, startedAt: Long, forced: Boolean) {
        _view.update { it.copy(suggestion = s, suggestionComplete = true) }
        lastSpoken = s.text to s.meaning
        metrics.record(Stage.END_TO_END, now() - startedAt)
        if (config.autoSpeak && !s.hasSlot && !s.choice && (forced || config.assist == AssistLevel.FULL)) say(s.text, s.meaning, target, startedAt)
    }

    /** Devuelve el texto final; [onText] recibe cada avance. */
    private suspend fun generate(r: LlmRequest, onText: (String) -> Unit): String {
        var last = ""
        val stats = requireNotNull(llm).generate(r) { raw ->
            val t = PromptBuilder.output(raw)
            if (t.isNotEmpty() && t != last) { last = t; onText(t) }
        }
        metrics.lastTokensPerSecond = stats.tokensPerSecond
        metrics.record(Stage.FIRST_TOKEN, stats.firstTokenMs.toLong())
        return last
    }

    private fun unsupported(reply: String, heard: Turn): List<String> =
        if (target == Language.ES) emptyList()
        else FactGuard.unsupported(reply, config.profile.factList() + _view.value.turns.takeLast(8).map { it.text } + heard.text, target)

    private fun noModel() {
        clearSuggestion()
        _view.update { it.copy(notice = "Instala un modelo de lenguaje para traducir y recibir sugerencias.") }
    }

    // ---------- Voz ----------

    private var languageOfLastSpoken = Language.EN

    private fun say(text: String, meaning: String, language: Language, startedAt: Long? = null) {
        if (ended) return
        lastSpoken = text to meaning
        languageOfLastSpoken = language
        val previous = speakJob
        previous?.cancel()
        speakJob = scope.launch {
            speakLock.withLock {
                val asked = now()
                try {
                    val r = tts.speak(text, language) {
                        playing = true
                        machine.moveTo(SessionState.PLAYING)
                        startedAt?.let { metrics.record(Stage.TO_SPEECH, now() - it) }
                    }
                    when (r) {
                        is SpeakResult.Played -> { metrics.record(Stage.FIRST_AUDIO, r.firstAudioMs) }
                        SpeakResult.NoPrivateOutput -> _view.update { it.copy(notice = "Conecta auriculares para oír la sugerencia. No se usa el altavoz sin tu permiso.") }
                        is SpeakResult.Unavailable -> _view.update { it.copy(notice = r.reason) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    listener.onError("síntesis de voz (${now() - asked} ms)", e)
                    _view.update { it.copy(notice = "No se pudo reproducir la voz.") }
                } finally {
                    playing = false
                    muteUntil = now() + 300
                    afterSpeaking()
                }
            }
        }
    }

    private fun afterSpeaking() {
        if (machine.state != SessionState.PLAYING) return
        if (captureJob?.isActive == true) toListening() else machine.moveTo(SessionState.PAUSED)
    }

    // ---------- Utilidades ----------

    private fun toListening() {
        if (machine.state.active && !segmenter.speaking && !(playing)) machine.moveTo(SessionState.LISTENING)
    }

    private fun history(current: Turn): List<Turn> =
        _view.value.turns.filter { it.id < current.id && it.language == target }.takeLast(config.historyTurns)

    private fun addTurn(speaker: Speaker, language: Language, text: String, translation: String = ""): Turn {
        val t = synchronized(this) { Turn(nextId++, speaker, language, text, translation) }
        _view.update { it.copy(turns = (it.turns + t).takeLast(MAX_TURNS)) }
        return t
    }

    /** Cifras y días que la traducción perdió o cambió. */
    private fun lost(source: String, from: Language, translation: String, to: Language) =
        Numbers.missing(source, from, translation, to) + Weekdays.missing(source, from, translation, to)

    private fun setTranslation(id: Long, value: String, doubtful: List<String> = emptyList()) =
        _view.update { v -> v.copy(turns = v.turns.map { if (it.id == id) it.copy(translation = value, doubtful = doubtful) else it }) }

    /** Fallo puntual: se informa y se sigue escuchando; tres seguidos detienen la captura. */
    private fun stumble(component: String, e: Throwable, message: String) {
        listener.onError(component, e)
        failures++
        if (failures >= 3) return fail(component, e, "$message Se detuvo la escucha tras varios errores.")
        _view.update { it.copy(notice = message) }
        toListening()
    }

    private fun fail(component: String, e: Throwable, message: String) {
        listener.onError(component, e)
        if (ended) return
        machine.moveTo(SessionState.RECOVERABLE_ERROR)
        _view.update { it.copy(notice = message, processing = false) }
        closeMicrophone()
    }

    private companion object { const val MAX_TURNS = 60 }
}
