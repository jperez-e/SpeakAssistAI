package com.speakassist.core

import kotlinx.serialization.Serializable

/**
 * Idiomas admitidos. Para añadir otro: ampliar este enum, su [LanguagePack], los ejemplos de traducción y las frases de
 * emergencia. [voice] es la variante de voz preferida cuando hay varias.
 */
@Serializable
enum class Language(val code: String, val englishName: String, val label: String, val voice: String) {
    EN("en", "English", "Inglés", "en-US"),
    ES("es", "Spanish", "Español", "es-US"),
    FR("fr", "French", "Francés", "fr-FR"),
    DE("de", "German", "Alemán", "de-DE"),
    PT("pt", "Brazilian Portuguese", "Portugués", "pt-BR");

    companion object {
        fun fromCode(code: String?): Language? = entries.firstOrNull { it.code == code }
    }
}

@Serializable
enum class CefrLevel(val guidance: String) {
    A1("very simple words, at most 10 words"),
    A2("simple everyday words, at most 14 words"),
    B1("clear everyday language, at most 18 words"),
    B2("natural language, at most 24 words"),
    C1("fluent, precise language, at most 30 words"),
    C2("native-like language, at most 35 words"),
}

@Serializable
enum class SessionMode(val label: String, val description: String) {
    INTERPRETER("Intérprete", "Traduce lo que escuchas a tu idioma"),
    COPILOT("Copiloto", "Traduce y te susurra qué responder"),
    REVERSE("Traductor inverso", "Hablas en tu idioma y obtienes la frase en el otro"),
    LEARNING("Aprendizaje", "Copiloto adaptado a tu nivel y con menos ayuda progresiva"),
    PROFESSIONAL("Profesional", "Copiloto para el contexto que elijas"),
}

@Serializable
enum class ProfessionalContext(val label: String, val prompt: String) {
    IT_SUPPORT("Soporte técnico", "IT support call"),
    SOFTWARE("Ingeniería de software", "software engineering discussion"),
    INTERVIEW("Entrevista de trabajo", "job interview"),
    MEETING("Reunión", "work meeting"),
    CUSTOMER("Atención al cliente", "customer service"),
    TRAVEL("Viajes", "travel"),
    EVERYDAY("Conversación cotidiana", "everyday small talk"),
}

/** Nivel de ayuda: disminuye conforme el estudiante gana autonomía. */
@Serializable
enum class AssistLevel(val label: String) {
    FULL("1 · Traducción y respuesta completa"),
    HINTS("2 · Traducción y respuesta con pistas"),
    KEYWORDS("3 · Solo palabras clave"),
    CORRECTION("4 · Corrección posterior"),
    INDEPENDENT("5 · Conversación independiente"),
}

@Serializable
enum class Formality(val label: String, val prompt: String) {
    CASUAL("Informal", "casual"),
    NEUTRAL("Neutra", "friendly and neutral"),
    FORMAL("Formal", "polite and formal"),
}

@Serializable
enum class PerformanceProfile(val label: String) {
    PERFORMANCE("Rendimiento"), BALANCED("Equilibrado"), BATTERY("Ahorro de batería")
}

@Serializable
data class UserProfile(
    val name: String = "",
    val native: Language = Language.ES,
    val target: Language = Language.EN,
    val level: CefrLevel = CefrLevel.A1,
    val profession: String = "",
    val interests: String = "",
    val goals: String = "",
    val formality: Formality = Formality.NEUTRAL,
    /** Datos que el usuario autoriza expresamente a usar en las respuestas, uno por línea. */
    val authorizedFacts: String = "",
    val shareName: Boolean = false,
    val shareProfession: Boolean = false,
    val shareInterests: Boolean = false,
) {
    /** Única información personal que puede llegar al modelo. */
    fun factList(): List<String> = buildList {
        if (shareName && name.isNotBlank()) add("Name: ${name.trim()}")
        if (shareProfession && profession.isNotBlank()) add("Job: ${profession.trim()}")
        if (shareInterests && interests.isNotBlank()) add("Interests: ${interests.trim()}")
        authorizedFacts.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
    }.map { it.take(160) }.take(12)
}

enum class Speaker { OTHER, USER }

data class Turn(
    val id: Long,
    val speaker: Speaker,
    val language: Language,
    val text: String,
    val translation: String = "",
    /** Cifras y días de [text] que no aparecen en [translation]. */
    val doubtful: List<String> = emptyList(),
)

data class Suggestion(
    val text: String,
    val meaning: String,
    val style: Style = Style.NATURAL,
    /** La pregunta implica una decisión, compromiso o dato delicado: decide el usuario. */
    val requiresDecision: Boolean = false,
    /** Contiene datos concretos que no aparecen en la conversación ni en el perfil. */
    val unverified: List<String> = emptyList(),
    /** El usuario elige entre varias opciones: no se lee en voz alta hasta que toque una. */
    val choice: Boolean = false,
) {
    enum class Style(val label: String) { SHORT("Corta"), NATURAL("Natural"), PROFESSIONAL("Profesional"), ACCEPT("Afirmativa"), DECLINE("Negativa") }

    /** Le falta un dato que solo el usuario conoce: se muestra, pero no se lee en voz alta. */
    val hasSlot: Boolean get() = PersonalTopics.SLOT in text
}
