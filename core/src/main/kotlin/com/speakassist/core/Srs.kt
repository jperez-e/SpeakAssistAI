package com.speakassist.core

/** Repetición espaciada (variante de SM-2 con tres botones). */
data class SrsState(val repetitions: Int = 0, val intervalDays: Double = 0.0, val ease: Double = 2.5, val dueAt: Long = 0, val lapses: Int = 0)

enum class Recall(val label: String) { FORGOT("No la recordé"), HARD("Con esfuerzo"), GOOD("La recordé") }

object Srs {
    const val DAY = 86_400_000L
    private const val RELEARN = 10 * 60_000L

    fun review(s: SrsState, r: Recall, now: Long): SrsState {
        if (r == Recall.FORGOT) return s.copy(repetitions = 0, intervalDays = 0.0, ease = (s.ease - 0.2).coerceAtLeast(1.3), dueAt = now + RELEARN, lapses = s.lapses + 1)
        val ease = if (r == Recall.HARD) (s.ease - 0.15).coerceAtLeast(1.3) else (s.ease + 0.05).coerceAtMost(3.0)
        val days = when (s.repetitions) {
            0 -> 1.0
            1 -> if (r == Recall.HARD) 2.0 else 3.0
            else -> s.intervalDays * if (r == Recall.HARD) 1.2 else ease
        }.coerceAtMost(365.0)
        return s.copy(repetitions = s.repetitions + 1, intervalDays = days, ease = ease, dueAt = now + (days * DAY).toLong())
    }

    /**
     * Propone un nivel de ayuda a partir de los últimos resultados; el usuario decide si lo acepta.
     * Requiere al menos 10 repasos para no reaccionar al ruido.
     */
    fun suggestLevel(current: AssistLevel, recent: List<Recall>): AssistLevel {
        if (recent.size < 10) return current
        val good = recent.count { it == Recall.GOOD }.toDouble() / recent.size
        val forgot = recent.count { it == Recall.FORGOT }.toDouble() / recent.size
        val i = current.ordinal + if (good >= 0.8) 1 else if (forgot >= 0.5) -1 else 0
        return AssistLevel.entries[i.coerceIn(0, AssistLevel.entries.lastIndex)]
    }
}
