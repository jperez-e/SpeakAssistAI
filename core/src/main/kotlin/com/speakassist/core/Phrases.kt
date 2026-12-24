package com.speakassist.core

/** Frases frecuentes resueltas al instante, sin inferencia. */
object QuickReplies {
    data class Entry(val translation: String, val reply: String, val meaning: String)

    private val table: Map<String, Entry> = buildMap {
        fun add(e: Entry, vararg keys: String) = keys.forEach { put(TextTools.normalize(it), e) }
        add(Entry("Hola.", "Hi! How are you?", "¡Hola! ¿Cómo estás?"), "hello", "hi", "hey", "hello there", "hi there")
        add(Entry("Buenos días.", "Good morning! How are you?", "¡Buenos días! ¿Cómo está?"), "good morning")
        add(Entry("Buenas tardes.", "Good afternoon! How are you?", "¡Buenas tardes! ¿Cómo está?"), "good afternoon")
        add(Entry("Buenas noches.", "Good evening! How are you?", "¡Buenas noches! ¿Cómo está?"), "good evening")
        add(Entry("¿Cómo estás?", "I'm doing well, thank you. And you?", "Estoy bien, gracias. ¿Y tú?"),
            "how are you", "how are you doing", "how's it going", "how are you today", "hi how are you", "hello how are you", "hey how are you")
        add(Entry("¿Qué tal?", "Not much. How about you?", "Nada nuevo. ¿Y tú?"), "what's up", "hey what's up")
        add(Entry("Mucho gusto.", "Nice to meet you too.", "Igualmente, mucho gusto."), "nice to meet you", "it's nice to meet you", "pleased to meet you")
        add(Entry("Gracias.", "You're welcome.", "De nada."), "thank you", "thanks", "thank you very much", "thank you so much", "thanks a lot")
        add(Entry("De nada.", "Thanks again!", "¡Gracias de nuevo!"), "you're welcome", "no problem")
        add(Entry("Adiós.", "Bye! Take care.", "¡Adiós! Cuídate."), "bye", "goodbye", "bye bye", "see you", "see you later", "take care")
        add(Entry("Que tengas un buen día.", "Thank you, you too!", "¡Gracias, igualmente!"), "have a nice day", "have a good day", "have a great day")
        add(Entry("¿Me entiendes?", "Yes, a little. Please speak slowly.", "Sí, un poco. Por favor, habla despacio."), "do you understand", "do you understand me")
    }

    private val others: Map<Language, Map<String, Entry>> by lazy {
        Language.entries.associateWith { l -> LanguagePack.of(l)?.quick.orEmpty().flatMap { (e, keys) -> keys.map { TextTools.normalize(it) to e } }.toMap() }
    }

    fun find(text: String, language: Language = Language.EN): Entry? =
        (if (language == Language.EN) table else others.getValue(language))[TextTools.normalize(text)]

    /** Respuesta neutra cuando la pregunta exige una decisión del usuario. */
    val deferral = Suggestion("I need a moment to think about that.", "Necesito un momento para pensarlo.", requiresDecision = true)

    fun deferral(language: Language): Suggestion = LanguagePack.of(language)?.let { deferral.copy(text = it.deferral) } ?: deferral
}

/** Frases de emergencia: siempre disponibles, sin modelos. */
object EmergencyPhrases {
    data class Phrase(val en: String, val es: String, val fr: String, val de: String, val pt: String) {
        fun text(l: Language) = when (l) { Language.EN -> en; Language.ES -> es; Language.FR -> fr; Language.DE -> de; Language.PT -> pt }

        /** Lo que significa, en el idioma de la interfaz; la frase de aprendizaje nombra el idioma que toca. */
        fun meaning(l: Language) = if (this == learning) "Estoy aprendiendo ${l.label.lowercase()}." else es
    }
    data class Category(val title: String, val phrases: List<Phrase>)

    private val learning by lazy { categories[0].phrases[3] }

    val categories = listOf(
        Category("Comunicación", listOf(
            Phrase("Could you speak more slowly, please?", "¿Podría hablar más despacio, por favor?",
                "Pourriez-vous parler plus lentement, s'il vous plaît ?", "Könnten Sie bitte langsamer sprechen?", "Você poderia falar mais devagar, por favor?"),
            Phrase("Could you repeat that, please?", "¿Podría repetirlo, por favor?",
                "Pourriez-vous répéter, s'il vous plaît ?", "Könnten Sie das bitte wiederholen?", "Você poderia repetir, por favor?"),
            Phrase("I don't understand.", "No entiendo.",
                "Je ne comprends pas.", "Ich verstehe nicht.", "Não entendo."),
            Phrase("I'm learning English.", "Estoy aprendiendo inglés.",
                "J'apprends le français.", "Ich lerne Deutsch.", "Estou aprendendo português."),
            Phrase("Could you write it down, please?", "¿Podría escribirlo, por favor?",
                "Pourriez-vous l'écrire, s'il vous plaît ?", "Könnten Sie das bitte aufschreiben?", "Você poderia escrever, por favor?"),
            Phrase("Does anyone here speak Spanish?", "¿Alguien aquí habla español?",
                "Est-ce que quelqu'un ici parle espagnol ?", "Spricht hier jemand Spanisch?", "Alguém aqui fala espanhol?"),
        )),
        Category("Urgencias", listOf(
            Phrase("I need help, please.", "Necesito ayuda, por favor.",
                "J'ai besoin d'aide, s'il vous plaît.", "Ich brauche bitte Hilfe.", "Preciso de ajuda, por favor."),
            Phrase("Please call an ambulance.", "Por favor, llame a una ambulancia.",
                "Appelez une ambulance, s'il vous plaît.", "Bitte rufen Sie einen Krankenwagen.", "Por favor, chame uma ambulância."),
            Phrase("Please call the police.", "Por favor, llame a la policía.",
                "Appelez la police, s'il vous plaît.", "Bitte rufen Sie die Polizei.", "Por favor, chame a polícia."),
            Phrase("I need a doctor.", "Necesito un médico.",
                "J'ai besoin d'un médecin.", "Ich brauche einen Arzt.", "Preciso de um médico."),
            Phrase("It hurts here.", "Me duele aquí.",
                "J'ai mal ici.", "Es tut hier weh.", "Dói aqui."),
            Phrase("I have an allergy.", "Tengo una alergia.",
                "J'ai une allergie.", "Ich habe eine Allergie.", "Tenho uma alergia."),
            Phrase("I'm lost.", "Estoy perdido.",
                "Je me suis perdu.", "Ich habe mich verlaufen.", "Estou perdido."),
            Phrase("Someone stole my phone.", "Alguien robó mi teléfono.",
                "Quelqu'un a volé mon téléphone.", "Jemand hat mein Handy gestohlen.", "Alguém roubou meu celular."),
        )),
        Category("Viajes", listOf(
            Phrase("Where is the bathroom, please?", "¿Dónde está el baño, por favor?",
                "Où sont les toilettes, s'il vous plaît ?", "Wo ist bitte die Toilette?", "Onde fica o banheiro, por favor?"),
            Phrase("How much does it cost?", "¿Cuánto cuesta?",
                "Combien ça coûte ?", "Wie viel kostet das?", "Quanto custa?"),
            Phrase("How do I get to this address?", "¿Cómo llego a esta dirección?",
                "Comment puis-je aller à cette adresse ?", "Wie komme ich zu dieser Adresse?", "Como chego a este endereço?"),
            Phrase("Where is the nearest hospital?", "¿Dónde está el hospital más cercano?",
                "Où est l'hôpital le plus proche ?", "Wo ist das nächste Krankenhaus?", "Onde fica o hospital mais próximo?"),
            Phrase("I have a reservation.", "Tengo una reserva.",
                "J'ai une réservation.", "Ich habe eine Reservierung.", "Tenho uma reserva."),
            Phrase("I need an interpreter.", "Necesito un intérprete.",
                "J'ai besoin d'un interprète.", "Ich brauche einen Dolmetscher.", "Preciso de um intérprete."),
        )),
        Category("Trabajo", listOf(
            Phrase("Give me a moment, please.", "Deme un momento, por favor.",
                "Un moment, s'il vous plaît.", "Einen Moment, bitte.", "Um momento, por favor."),
            Phrase("Let me check and get back to you.", "Déjeme revisarlo y le respondo.",
                "Je vérifie et je reviens vers vous.", "Ich prüfe das und melde mich bei Ihnen.", "Vou verificar e retorno para você."),
            Phrase("Could you send me an email with the details?", "¿Podría enviarme un correo con los detalles?",
                "Pourriez-vous m'envoyer un e-mail avec les détails ?", "Könnten Sie mir eine E-Mail mit den Details schicken?", "Você poderia me enviar um e-mail com os detalhes?"),
            Phrase("Can you describe the problem?", "¿Puede describir el problema?",
                "Pouvez-vous décrire le problème ?", "Können Sie das Problem beschreiben?", "Você pode descrever o problema?"),
        )),
    )
}
