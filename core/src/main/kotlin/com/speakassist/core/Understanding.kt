package com.speakassist.core

enum class UtteranceKind(val label: String) {
    QUESTION("Pregunta"), STATEMENT("Afirmación"), REQUEST("Solicitud"), GREETING("Saludo"),
    CLARIFICATION("Aclaración"), FAREWELL("Despedida"), INSTRUCTION("Instrucción"), INTERRUPTION("Interrupción"),
}

/** Clasificación por reglas: instantánea y sin gastar inferencia. */
object UtteranceClassifier {
    private fun rx(s: String) = Regex(s)
    private val farewell = rx("^(ok |okay |well |bueno |thanks |thank you |gracias )*(bye|goodbye|see you|take care|have a (nice|good|great) (day|one|night|weekend)|good night|adios|hasta (luego|manana|pronto)|nos vemos|chao|cuidate)\\b")
    private val greeting = rx("^(oh )?(hi|hello|hey|good (morning|afternoon|evening)|hola|buenos dias|buenas( tardes| noches)?|nice to meet you|mucho gusto|encantad[oa])\\b")
    private val interruption = rx("^(wait|hold on|one (second|moment|sec)|just a (second|moment|minute)|stop|sorry to interrupt|espera|un momento|disculpa que interrumpa|perdon que interrumpa)\\b")
    private val clarification = rx("^(sorry|pardon|excuse me|what)$|^(sorry )?(what do you mean|can you (repeat|say)|could you (repeat|say)|come again|say (it|that) again|i mean|i meant|did you say|i didn't (get|catch|understand)|que quieres decir|puedes repetir|me refiero|no (te )?entendi|como dices)\\b")
    private val request = rx("^(please )?(can|could|would|will) you\\b|^i('d| would) like you to\\b|^(would you mind|do you mind)\\b|^(me )?(puedes|podrias|puede|podria)\\b|^i need you to\\b|^necesito que\\b")
    private val question = rx("^(and |so |but |well |okay |ok |y |pero |entonces )*(what|where|when|who|whose|why|how|which|do|does|did|are|is|am|was|were|have|has|had|can|could|should|would|will|may|que|donde|cuando|quien|por que|como|cual|cuanto|cuantos|cuantas)\\b")
    private val instruction = rx("^(please |now |then |first |por favor |ahora |primero )*(open|close|click|press|restart|turn|go|come|take|put|send|call|check|try|look|write|sign|type|select|install|follow|sit|give|show|tell|let|abre|cierra|pulsa|reinicia|envia|llama|revisa|escribe|firma|dame|dime|muestra|sigue)\\b")

    fun classify(text: String): UtteranceKind {
        val n = TextTools.normalize(text)
        val asks = text.trimEnd().endsWith('?') || text.contains('¿')
        return when {
            clarification.containsMatchIn(n) -> UtteranceKind.CLARIFICATION
            farewell.containsMatchIn(n) -> UtteranceKind.FAREWELL
            interruption.containsMatchIn(n) && n.split(' ').size <= 8 -> UtteranceKind.INTERRUPTION
            greeting.containsMatchIn(n) && !asks && n.split(' ').size <= 8 -> UtteranceKind.GREETING
            request.containsMatchIn(n) -> UtteranceKind.REQUEST
            asks || question.containsMatchIn(n) -> UtteranceKind.QUESTION
            instruction.containsMatchIn(n) -> UtteranceKind.INSTRUCTION
            else -> UtteranceKind.STATEMENT
        }
    }

    // Dinero, contratos, salud, credenciales, legal, compromisos.
    private val sensitive = rx("\\b(password|passcode|pin (number|code)|social security|ssn|credit card|card number|bank account|account number|routing number|passport number|salary|how much (do you|did you) (make|earn)|" +
        "sign (this|the|here|it)|contract|agree to|do you agree|do you accept|accept (the|this|our) (offer|terms|job|position)|do you promise|promise (me|to)|can you commit|commit to|guarantee|" +
        "lend me|loan|pay (me|us|for)|invest|transfer|buy (it|this)|pregnant|medical condition|medication|allergic|diagnos\\w+|arrested|criminal|convicted|immigration status|visa status|undocumented|lawsuit|" +
        "marry me|are you (married|single|gay)|religion|vote for|when can you start|" +
        "contrasena|tarjeta de credito|cuenta bancaria|firma(r|s)? (esto|el|aqui)|contrato|aceptas|prometes|te comprometes|prestame|salario|cuanto ganas)\\b")

    private val commitment = rx("\\b(i'll|i will|i promise|i agree|i accept|we'll|count on me|how about i|let me (call|send|help|fix|pay|bring)|" +
        "i can (help|send|call|come|pay|fix|bring|do (it|that)|meet|give|buy)|see you (there|then|tomorrow|tonight|on)|i'd love to|sure|of course|no problem|deal)\\b")

    /** Respuestas generadas que comprometen al usuario: se muestran, pero no se leen hasta que él las elija. */
    fun commits(reply: String, language: Language = Language.EN): Boolean =
        (LanguagePack.of(language)?.commitment ?: commitment).containsMatchIn(TextTools.normalize(reply))

    /** Preguntas en las que la app nunca debe contestar por el usuario. */
    fun requiresDecision(text: String, language: Language = Language.EN): Boolean =
        (LanguagePack.of(language)?.sensitive ?: sensitive).containsMatchIn(TextTools.normalize(text))
}

/** Comprobación determinista de datos inventados en una respuesta. */
object FactGuard {
    private val allowed = setOf("i", "i'm", "i've", "i'll", "i'd", "english", "spanish", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

    /** Cifras y nombres propios de [reply] que no aparecen en [known] (conversación + datos autorizados). */
    fun unsupported(reply: String, known: List<String>, language: Language = Language.EN): List<String> {
        val vocabulary = known.flatMap { TextTools.words(it) }.toSet()
        val out = LinkedHashSet<String>()
        Regex("\\d[\\d.,:]*").findAll(reply).map { it.value.trimEnd('.', ',', ':') }.forEach { num ->
            if (TextTools.words(num).any { it !in vocabulary }) out.add(num)
        }
        if (LanguagePack.of(language)?.capitalsMarkNames == false) return out.toList()
        reply.split(Regex("(?<=[.!?])\\s+")).forEach { sentence ->
            sentence.split(Regex("\\s+")).drop(1).forEach { w ->
                val token = w.trim { !it.isLetterOrDigit() }
                val norm = TextTools.normalize(token)
                if (token.length > 1 && token.first().isUpperCase() && norm !in allowed && TextTools.words(token).any { it !in vocabulary }) out.add(token)
            }
        }
        return out.toList()
    }
}
