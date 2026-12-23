package com.speakassist.core

enum class SessionState(val label: String) {
    IDLE("Inactivo"),
    INITIALIZING("Inicializando"),
    LISTENING("Escuchando"),
    VOICE_DETECTED("Detectando voz"),
    TRANSCRIBING("Transcribiendo"),
    TRANSLATING("Traduciendo"),
    GENERATING("Generando respuesta"),
    PLAYING("Reproduciendo"),
    PAUSED("Pausado"),
    RECONNECTING("Reconectando"),
    RECOVERABLE_ERROR("Error recuperable"),
    FINISHED("Finalizado");

    /** Estados en los que la sesión está viva y el micrófono debería estar abierto. */
    val active: Boolean
        get() = this in setOf(LISTENING, VOICE_DETECTED, TRANSCRIBING, TRANSLATING, GENERATING, PLAYING)
}

/** Máquina de estados explícita. Rechaza (devuelve false) las transiciones no declaradas. */
class SessionStateMachine(private val onChange: (SessionState) -> Unit = {}) {
    @Volatile var state: SessionState = SessionState.IDLE
        private set

    @Synchronized
    fun moveTo(next: SessionState): Boolean {
        if (next == state) return true
        if (next !in allowed(state)) return false
        state = next
        onChange(next)
        return true
    }

    companion object {
        private val working = SessionState.entries.filter { it.active }.toSet()
        private val exits = setOf(
            SessionState.PAUSED, SessionState.RECONNECTING, SessionState.RECOVERABLE_ERROR, SessionState.FINISHED,
        )

        fun allowed(from: SessionState): Set<SessionState> = when (from) {
            SessionState.IDLE -> setOf(SessionState.INITIALIZING)
            SessionState.INITIALIZING -> exits + SessionState.LISTENING
            SessionState.PAUSED -> setOf(SessionState.LISTENING, SessionState.INITIALIZING, SessionState.PLAYING, SessionState.FINISHED)
            SessionState.RECONNECTING -> exits + SessionState.LISTENING
            SessionState.RECOVERABLE_ERROR -> exits + SessionState.LISTENING + SessionState.INITIALIZING
            SessionState.FINISHED -> setOf(SessionState.INITIALIZING)
            else -> working + exits
        }
    }
}
