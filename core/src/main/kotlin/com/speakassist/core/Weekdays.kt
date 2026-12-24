package com.speakassist.core

/** Días de la semana: una lista cerrada en la que el modelo también se equivoca («quinta-feira» → viernes). */
object Weekdays {
    private val names = mapOf(
        Language.EN to listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"),
        Language.ES to listOf("lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo"),
        Language.FR to listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche"),
        Language.DE to listOf("montag", "dienstag", "mittwoch", "donnerstag", "freitag", "samstag|sonnabend", "sonntag"),
        Language.PT to listOf("segunda feira", "terca", "quarta feira", "quinta feira", "sexta feira", "sabado", "domingo"),
    )
    private val spanish = listOf("lunes", "martes", "miércoles", "jueves", "viernes")
    private val ordinals = listOf("segunda", "terça", "quarta", "quinta", "sexta")
    private val feira = Regex("\\b(segunda|terça|quarta|quinta|sexta)[- ]feira\\b", RegexOption.IGNORE_CASE)

    /** Los días portugueses se llaman como ordinales y despistan al modelo: se le entregan ya en español. */
    fun forSpanish(text: String): String = feira.replace(text) { m -> spanish[ordinals.indexOf(m.groupValues[1].lowercase())] }

    private fun find(text: String, l: Language, loose: Boolean): Set<Int> {
        val n = TextTools.normalize(text)
        // En la traducción se admite «na quinta» sin «feira»; en el original sería ambiguo.
        return names.getValue(l).indices.filter { i -> Regex("\\b(${names.getValue(l)[i].let { if (loose) it.removeSuffix(" feira") else it }})s?\\b").containsMatchIn(n) }.toSet()
    }

    /** Días de [source] ausentes en [translation], en español. */
    fun missing(source: String, from: Language, translation: String, to: Language): List<String> {
        val found = find(translation, to, loose = true)
        return find(source, from, loose = false).filter { it !in found }.map { (spanish + listOf("sábado", "domingo"))[it] }
    }
}
