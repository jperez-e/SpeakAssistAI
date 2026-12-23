package com.speakassist.core

enum class Stage(val label: String) {
    ASR("Reconocimiento"), ASR_PARTIAL("Reconocimiento parcial"), TRANSLATION("Traducción"), FIRST_TOKEN("Primer token"),
    REPLY("Respuesta sugerida"), FIRST_AUDIO("Primer audio (síntesis)"), END_TO_END("Fin de voz → sugerencia"), TO_SPEECH("Fin de voz → audio"),
}

data class StageSummary(val stage: Stage, val count: Int, val p50: Long, val p90: Long, val max: Long)

/** Latencias por componente. Solo números: nunca guarda texto. */
class Metrics(private val capacity: Int = 500) {
    private val data = HashMap<Stage, ArrayDeque<Long>>()
    @Volatile var lastTokensPerSecond = 0.0
    @Volatile var droppedFrames = 0L
    @Volatile var cancelledSuggestions = 0L

    @Synchronized fun record(stage: Stage, ms: Long) {
        val q = data.getOrPut(stage) { ArrayDeque() }
        q.addLast(ms)
        if (q.size > capacity) q.removeFirst()
    }

    @Synchronized fun summary(): List<StageSummary> = Stage.entries.mapNotNull { s ->
        val v = data[s]?.sorted()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        StageSummary(s, v.size, percentile(v, 50), percentile(v, 90), v.last())
    }

    @Synchronized fun clear() { data.clear(); droppedFrames = 0; cancelledSuggestions = 0; lastTokensPerSecond = 0.0 }

    private fun percentile(sorted: List<Long>, p: Int) = sorted[((sorted.size - 1) * p + 50) / 100]
}

object Csv {
    fun row(vararg cells: Any?): String = cells.joinToString(",") { c ->
        val s = when (c) { null -> ""; is Double -> "%.2f".format(java.util.Locale.ROOT, c); is Float -> "%.2f".format(java.util.Locale.ROOT, c); else -> c.toString() }
        if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }
}

/** Limpia los registros antes de exportarlos: rutas personales, correos, números largos y texto entrecomillado. */
object Redactor {
    fun redact(s: String): String = s
        .replace(Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+"), "<correo>")
        .replace(Regex("(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}"), "<mac>")
        .replace(Regex("/(?:data|storage|sdcard)/[^\\s:)]*/"), "<ruta>/")
        .replace(Regex("<<.*?>>|\"[^\"]*\"|«[^»]*»", RegexOption.DOT_MATCHES_ALL), "<texto>")
        .replace(Regex("\\b\\d{7,}\\b"), "<número>")
}
