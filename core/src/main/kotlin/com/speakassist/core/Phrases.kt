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

    fun find(text: String): Entry? = table[TextTools.normalize(text)]

    /** Respuesta neutra cuando la pregunta exige una decisión del usuario. */
    val deferral = Suggestion("I need a moment to think about that.", "Necesito un momento para pensarlo.", requiresDecision = true)
}

/** Frases de emergencia: siempre disponibles, sin modelos. */
object EmergencyPhrases {
    data class Phrase(val en: String, val es: String)
    data class Category(val title: String, val phrases: List<Phrase>)

    val categories = listOf(
        Category("Comunicación", listOf(
            Phrase("Could you speak more slowly, please?", "¿Podría hablar más despacio, por favor?"),
            Phrase("Could you repeat that, please?", "¿Podría repetirlo, por favor?"),
            Phrase("I don't understand.", "No entiendo."),
            Phrase("I'm learning English.", "Estoy aprendiendo inglés."),
            Phrase("Could you write it down, please?", "¿Podría escribirlo, por favor?"),
            Phrase("Does anyone here speak Spanish?", "¿Alguien aquí habla español?"),
        )),
        Category("Urgencias", listOf(
            Phrase("I need help, please.", "Necesito ayuda, por favor."),
            Phrase("Please call an ambulance.", "Por favor, llame a una ambulancia."),
            Phrase("Please call the police.", "Por favor, llame a la policía."),
            Phrase("I need a doctor.", "Necesito un médico."),
            Phrase("It hurts here.", "Me duele aquí."),
            Phrase("I have an allergy.", "Tengo una alergia."),
            Phrase("I'm lost.", "Estoy perdido."),
            Phrase("Someone stole my phone.", "Alguien robó mi teléfono."),
        )),
        Category("Viajes", listOf(
            Phrase("Where is the bathroom, please?", "¿Dónde está el baño, por favor?"),
            Phrase("How much does it cost?", "¿Cuánto cuesta?"),
            Phrase("How do I get to this address?", "¿Cómo llego a esta dirección?"),
            Phrase("Where is the nearest hospital?", "¿Dónde está el hospital más cercano?"),
            Phrase("I have a reservation.", "Tengo una reserva."),
            Phrase("I need an interpreter.", "Necesito un intérprete."),
        )),
        Category("Trabajo", listOf(
            Phrase("Give me a moment, please.", "Deme un momento, por favor."),
            Phrase("Let me check and get back to you.", "Déjeme revisarlo y le respondo."),
            Phrase("Could you send me an email with the details?", "¿Podría enviarme un correo con los detalles?"),
            Phrase("Can you describe the problem?", "¿Puede describir el problema?"),
        )),
    )
}
