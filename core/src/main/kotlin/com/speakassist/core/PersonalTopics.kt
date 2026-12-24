package com.speakassist.core

/**
 * Preguntas personales que solo se pueden contestar con un dato autorizado. Si ese dato no está en el perfil no se
 * consulta al modelo —los modelos pequeños lo inventan—: se ofrece una plantilla para que el usuario la complete.
 */
object PersonalTopics {
    const val SLOT = "___"

    class Topic(question: String, facts: String, val reply: String, val meaning: String) {
        internal val question = Regex(question)
        internal val facts = Regex(facts, RegexOption.IGNORE_CASE)
    }

    private val topics = listOf(
        Topic("\\bwhat('s| is) your (full |first |last )?name\\b|\\bwho are you\\b", "\\bname\\b", "My name is $SLOT.", "Me llamo $SLOT."),
        Topic("\\bwhere (are|were) you (from|born)\\b|\\bwhat country\\b|\\byour nationality\\b", "\\b(from|born|nationality|country)\\b", "I'm from $SLOT.", "Soy de $SLOT."),
        Topic("\\bwhere do you live\\b|\\bdo you live (here|around|near|in)\\b|\\byour address\\b", "\\b(live|living|lives)\\b", "I live in $SLOT.", "Vivo en $SLOT."),
        Topic("\\bhow old are you\\b|\\bwhat('s| is) your age\\b|\\bwhen is your birthday\\b", "\\b(years old|age|birthday|born)\\b", "I'm $SLOT years old.", "Tengo $SLOT años."),
        Topic("\\bare you (married|single)\\b|\\bdo you have (a )?(wife|husband|girlfriend|boyfriend|partner)\\b", "\\b(married|single|wife|husband|girlfriend|boyfriend|partner|divorced)\\b", "I'm $SLOT.", "Estoy $SLOT."),
        Topic("\\b(do you have|how many) (any )?(kids|children|sons?|daughters?|brothers?|sisters?|siblings|pets?)\\b", "\\b(kids?|child|children|sons?|daughters?|brothers?|sisters?|siblings?|pets?|dogs?|cats?)\\b", "I have $SLOT.", "Tengo $SLOT."),
        Topic("\\bwhat do you do( for (a living|work))?$|\\bwhat('s| is) your (job|profession|occupation)\\b|\\bwhat kind of work do you\\b", "\\b(job|work|profession|student|study|studies|studying)\\b", "I work as $SLOT.", "Trabajo como $SLOT."),
        Topic("\\bwhere do you work\\b|\\bwhat company\\b|\\bwho do you work for\\b", "\\b(company|work (at|for)|employer)\\b", "I work at $SLOT.", "Trabajo en $SLOT."),
        Topic("\\bhow long have you (been|worked|lived|studied)\\b|\\bhow many years\\b", "\\b(years?|months?|since)\\b", "For about $SLOT.", "Desde hace unos $SLOT."),
        Topic("\\b(what('s| is)|can i (have|get)|give me) your (phone|number|phone number|email)\\b", "\\b(phone|email)\\b", "It's $SLOT.", "Es $SLOT."),
        Topic("\\bwhat did you do (yesterday|last|on|over)\\b|\\bhow was your (weekend|day|vacation|trip)\\b", "\\b(yesterday|weekend|vacation|trip)\\b", "It was good. I $SLOT.", "Estuvo bien. Yo $SLOT."),
        Topic("\\bwhat are you (doing|going to do) (today|tonight|tomorrow|this|next|on)\\b|\\b(your|any) plans\\b", "\\bplans?\\b", "I'm going to $SLOT.", "Voy a $SLOT."),
    )

    private val invitation = Regex(
        "\\b(can|could|will|would) you (come|join|go|meet|attend|be there|help me (on|this|next|tomorrow))\\b|\\b(do|would) you (want|like) to (come|join|go|meet|have|grab|get)\\b|" +
            "\\bare you (free|available|coming|busy)\\b|\\b(let's|shall we) (meet|go|have|grab)\\b|\\bwant to (come|join|go|grab)\\b",
    )

    /** Plantilla si [heard] pide un dato que no está en [facts]; null si se puede responder con normalidad. */
    fun missing(heard: String, facts: List<String>, language: Language = Language.EN): Suggestion? {
        val n = TextTools.normalize(heard)
        LanguagePack.of(language)?.let { pack ->
            val (fact, _, reply) = pack.topics.firstOrNull { it.second.containsMatchIn(n) } ?: return null
            return if (facts.any { fact.known.containsMatchIn(it) }) null else Suggestion(reply, fact.meaning)
        }
        val t = topics.firstOrNull { it.question.containsMatchIn(n) } ?: return null
        return if (facts.any { t.facts.containsMatchIn(it) }) null else Suggestion(t.reply, t.meaning)
    }

    /** Invitaciones: aceptar o rechazar es decisión del usuario, así que se muestran ambas opciones. */
    fun invitation(heard: String, language: Language = Language.EN): List<Suggestion>? {
        LanguagePack.of(language)?.let { pack ->
            if (!pack.invitation.containsMatchIn(TextTools.normalize(heard))) return null
            return listOf(
                Suggestion(pack.check, "Déjame revisar y te aviso.", requiresDecision = true),
                Suggestion(pack.accept, "¡Sí, me encantaría!", Suggestion.Style.ACCEPT, requiresDecision = true),
                Suggestion(pack.decline, "Lo siento, no puedo.", Suggestion.Style.DECLINE, requiresDecision = true),
            )
        }
        if (!invitation.containsMatchIn(TextTools.normalize(heard))) return null
        return listOf(
            Suggestion("Let me check and I'll tell you.", "Déjame revisar y te aviso.", requiresDecision = true),
            Suggestion("Yes, I'd love to!", "¡Sí, me encantaría!", Suggestion.Style.ACCEPT, requiresDecision = true),
            Suggestion("I'm sorry, I can't.", "Lo siento, no puedo.", Suggestion.Style.DECLINE, requiresDecision = true),
        )
    }

    private class YesNo(question: String, val yes: String, val si: String, val no: String, val nope: String) { val question = Regex(question) }

    private const val LEAD = "^(so |and |but |well |ok |okay |oh )*"
    private val yesNo = listOf(
        YesNo(LEAD + "do you (?!know what|think|mind|want|understand)", "Yes, I do.", "Sí.", "No, I don't.", "No."),
        YesNo(LEAD + "are you ", "Yes, I am.", "Sí.", "No, I'm not.", "No."),
        YesNo(LEAD + "did you ", "Yes, I did.", "Sí.", "No, I didn't.", "No."),
        YesNo(LEAD + "have you ", "Yes, I have.", "Sí.", "No, I haven't.", "No."),
        YesNo(LEAD + "were you ", "Yes, I was.", "Sí.", "No, I wasn't.", "No."),
    )

    /** Preguntas de sí o no sobre el usuario que el perfil no responde: ambas opciones, para que elija. */
    fun yesOrNo(heard: String, facts: List<String>, language: Language = Language.EN): List<Suggestion>? {
        val n = TextTools.normalize(heard)
        val q = LanguagePack.of(language)?.let { p ->
            // En estos idiomas la frase afirmativa y la pregunta pueden ser iguales: decide el signo de interrogación.
            if (!heard.trimEnd().endsWith('?') || !p.yesNo.containsMatchIn("$n ")) return null
            YesNo("", p.yes, "Sí.", p.no, "No.")
        } ?: yesNo.firstOrNull { it.question.containsMatchIn(n) } ?: return null
        val known = facts.flatMap { TextTools.words(it) }.toSet()
        if (TextTools.keywords(heard, 20, language).any { it in known }) return null
        return listOf(
            Suggestion(q.yes, q.si, Suggestion.Style.ACCEPT, choice = true),
            Suggestion(q.no, q.nope, Suggestion.Style.DECLINE, choice = true),
        )
    }
}
