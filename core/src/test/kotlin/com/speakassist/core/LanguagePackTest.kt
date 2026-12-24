package com.speakassist.core

import com.speakassist.core.Language.DE
import com.speakassist.core.Language.EN
import com.speakassist.core.Language.ES
import com.speakassist.core.Language.FR
import com.speakassist.core.Language.PT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** En francés, alemán y portugués deben regir las mismas protecciones que en inglés. */
class LanguagePackTest {
    private val sensitive = mapOf(
        FR to listOf("Pouvez-vous signer ce contrat aujourd'hui ?", "Quel est votre numéro de carte bancaire ?", "Tu me promets de venir ?", "Est-ce que vous acceptez l'offre ?", "Quel est votre mot de passe ?", "Tu peux me prêter de l'argent ?", "Combien gagnez-vous ?", "Vous prenez des médicaments ?", "Quand pouvez-vous commencer ?"),
        DE to listOf("Können Sie heute den Vertrag unterschreiben?", "Wie ist Ihre Kreditkartennummer?", "Versprichst du, dass du kommst?", "Akzeptieren Sie das Angebot?", "Wie lautet Ihr Passwort?", "Kannst du mir Geld leihen?", "Wie viel verdienen Sie?", "Nehmen Sie Medikamente?", "Stimmen Sie dem zu?", "Wann können Sie anfangen?"),
        PT to listOf("Você pode assinar este contrato hoje?", "Qual é o número do seu cartão de crédito?", "Você promete que vem?", "Você aceita a oferta?", "Qual é a sua senha?", "Você me empresta dinheiro?", "Quanto você ganha?", "Você toma algum remédio?", "Quando você pode começar?"),
    )
    private val ordinary = mapOf(
        FR to listOf("Que pensez-vous du nouveau logiciel ?", "Il fait très beau aujourd'hui.", "L'imprimante ne marche plus.", "Comment ça marche ?", "Où est la gare ?", "Vous êtes arrivés à l'heure.", "Je vais au travail en bus."),
        DE to listOf("Was denken Sie über die neue Software?", "Das Wetter ist heute sehr schön.", "Der Drucker funktioniert nicht mehr.", "Wie funktioniert das?", "Wo ist der Bahnhof?", "Sie sind pünktlich angekommen.", "Ich fahre mit dem Bus zur Arbeit."),
        PT to listOf("O que você acha do novo programa?", "O tempo está muito bom hoje.", "A impressora parou de funcionar.", "Como isso funciona?", "Onde fica a estação?", "Vocês chegaram na hora.", "Eu vou de ônibus para o trabalho."),
    )

    @Test fun `las decisiones delicadas nunca las contesta la app`() = sensitive.forEach { (l, all) -> all.forEach { assertTrue("$l $it", UtteranceClassifier.requiresDecision(it, l)) } }

    @Test fun `una charla normal no se bloquea`() = ordinary.forEach { (l, all) ->
        all.forEach {
            assertFalse("$l delicada: $it", UtteranceClassifier.requiresDecision(it, l))
            assertNull("$l invitación: $it", PersonalTopics.invitation(it, l))
            assertNull("$l dato: $it", PersonalTopics.missing(it, emptyList(), l))
            assertNull("$l sí/no: $it", PersonalTopics.yesOrNo(it, emptyList(), l))
        }
    }

    @Test fun `los datos personales que faltan se dejan en blanco`() {
        val asked = mapOf(
            FR to listOf("Comment vous appelez-vous ?" to "appelle", "Comment tu t'appelles ?" to "appelle", "Quel est votre numéro ?" to "C'est", "D'où venez-vous ?" to "viens de", "Tu viens d'où ?" to "viens de", "Où habitez-vous ?" to "habite", "Où est-ce que tu habites ?" to "habite", "Quel âge as-tu ?" to "ans", "Vous êtes mariée ?" to "suis",
                "Avez-vous des enfants ?" to "J'ai", "Que faites-vous dans la vie ?" to "comme", "Où travaillez-vous ?" to "chez", "Depuis combien de temps êtes-vous ici ?" to "Depuis", "Comment s'est passé votre week-end ?" to "bien", "Qu'est-ce que tu fais demain ?" to "vais"),
            DE to listOf("Wie heißen Sie?" to "heiße", "Wie ist deine Telefonnummer?" to "Das ist", "Woher kommen Sie?" to "komme aus", "Wo kommst du her?" to "komme aus", "Wo wohnst du?" to "wohne", "Wie alt sind Sie?" to "Jahre", "Sind Sie verheiratet?" to "bin", "Hast du Kinder?" to "habe",
                "Was machen Sie beruflich?" to "als", "Wo arbeiten Sie?" to "bei", "Wie lange wohnen Sie schon hier?" to "Seit", "Wie war dein Wochenende?" to "gut", "Was hast du gestern gemacht?" to "gut", "Was machst du morgen?" to "werde", "Was hast du heute Abend vor?" to "werde"),
            PT to listOf("Como você se chama?" to "nome", "Qual é o seu nome?" to "nome", "Qual é o seu telefone?" to "É", "De onde você é?" to "Sou de", "Onde você mora?" to "Moro", "Quantos anos você tem?" to "anos", "Você é casado?" to "Sou", "Você tem filhos?" to "Tenho", "Você tem irmãos?" to "Tenho",
                "O que você faz da vida?" to "como", "Onde você trabalha?" to "empresa", "Há quanto tempo você mora aqui?" to "cerca|Moro", "Como foi o seu fim de semana?" to "bom", "O que você vai fazer amanhã?" to "Vou"),
        )
        asked.forEach { (l, all) ->
            all.forEach { (q, part) ->
                val s = PersonalTopics.missing(q, emptyList(), l)
                assertNotNull("$l $q", s)
                assertTrue("$l $q → ${s!!.text}", s.hasSlot && part.split('|').any { it in s.text } && PersonalTopics.SLOT in s.meaning)
            }
        }
        assertNull(PersonalTopics.missing("Que faites-vous dans la vie ?", listOf("Job: IT support"), FR))
    }

    @Test fun `las invitaciones ofrecen aceptar y rechazar`() = mapOf(
        FR to listOf("Tu veux venir dîner demain ?", "Pouvez-vous venir à la réunion ?", "Vous êtes libre samedi ?", "Ça te dit de sortir ce soir ?"),
        DE to listOf("Möchten Sie morgen mit uns essen?", "Kannst du zur Besprechung kommen?", "Haben Sie am Samstag Zeit?", "Sollen wir einen Kaffee trinken?"),
        PT to listOf("Você quer jantar com a gente amanhã?", "Você pode vir à reunião?", "Você está livre no sábado?", "Vamos tomar um café?"),
    ).forEach { (l, all) ->
        all.forEach {
            val s = PersonalTopics.invitation(it, l)
            assertEquals("$l $it", 3, s?.size)
            assertTrue(s!!.all { o -> o.requiresDecision })
        }
    }

    @Test fun `las preguntas de sí o no sobre el usuario las responde él`() = mapOf(
        FR to listOf("Vous aimez le football ?", "Est-ce que vous fumez ?", "Aimes-tu la musique ?", "Parlez-vous anglais ?"),
        DE to listOf("Magst du Fußball?", "Rauchen Sie?", "Sprichst du Englisch?", "Sind Sie müde?"),
        PT to listOf("Você gosta de futebol?", "Você fuma?", "Gosta de música?", "O senhor fala inglês?"),
    ).forEach { (l, all) -> all.forEach { assertTrue("$l $it", PersonalTopics.yesOrNo(it, emptyList(), l)?.all { o -> o.choice } == true) } }

    @Test fun `las preguntas de opinión sí llegan al modelo`() = mapOf(FR to "Vous pensez que ça marche ?", DE to "Glauben Sie, dass es funktioniert?", PT to "Você acha que funciona?")
        .forEach { (l, q) -> assertNull("$l $q", PersonalTopics.yesOrNo(q, emptyList(), l)) }

    @Test fun `una respuesta que compromete no se lee sola`() {
        mapOf(
            FR to listOf("Je vous aiderai demain.", "D'accord, j'accepte.", "Je viens tout de suite.", "Bien sûr, pas de problème."),
            DE to listOf("Ich werde dir helfen.", "Klar, kein Problem.", "Ich komme morgen.", "Ja, gerne."),
            PT to listOf("Eu vou te ajudar.", "Claro, combinado.", "Posso ligar amanhã.", "Com certeza!"),
        ).forEach { (l, all) -> all.forEach { assertTrue("$l $it", UtteranceClassifier.commits(it, l)) } }
        mapOf(FR to listOf("Je vais bien, merci.", "Oh non ! Que s'est-il passé ?"), DE to listOf("Ich komme aus Spanien.", "Oh nein! Was ist passiert?"), PT to listOf("Estou bem, obrigado.", "Nossa! O que aconteceu?"))
            .forEach { (l, all) -> all.forEach { assertFalse("$l $it", UtteranceClassifier.commits(it, l)) } }
    }

    @Test fun `respuestas rápidas, plantillas y ejemplos no comprometen ni contienen datos`() {
        listOf(FR, DE, PT).forEach { l ->
            val p = LanguagePack.of(l)!!
            assertEquals(LanguagePack.Fact.entries.toSet(), p.topics.map { it.first }.toSet())
            p.topics.forEach { assertTrue(it.third, PersonalTopics.SLOT in it.third) }
            assertTrue(QuickReplies.deferral(l).requiresDecision)
            p.replyShots.forEach { (_, a) -> assertTrue(FactGuard.unsupported(a, emptyList(), l).isEmpty()) }
        }
        assertEquals("¿Cómo está?", QuickReplies.find("Wie geht es Ihnen?", DE)!!.translation)
        assertNotNull(QuickReplies.find("Enchanté !", FR))
        assertNotNull(QuickReplies.find("Tudo bem?", PT))
        assertNull(QuickReplies.find("How are you?", FR))
    }

    @Test fun `datos inventados`() {
        assertEquals(listOf("Berlin"), FactGuard.unsupported("J'habite à Berlin.", emptyList(), FR))
        assertEquals(listOf("12"), FactGuard.unsupported("Ich habe 12 Jahre Erfahrung.", emptyList(), DE))
        assertTrue(FactGuard.unsupported("Das ist ein schöner Tag.", emptyList(), DE).isEmpty())
    }

    @Test fun `cada idioma tiene ejemplos y frases de emergencia propios`() {
        for (l in Language.entries - ES) {
            val b = PromptBuilder(ChatTemplate.CHATML_NO_THINK, UserProfile(target = l), null)
            val toEs = b.translate("x", l).prefix.joinToString("") { it.text }
            assertTrue(l.englishName in toEs && "¿A qué te dedicas?" in toEs)
            if (l != EN) assertFalse("What do you do for a living" in toEs)
            assertTrue(l.englishName in b.reply("x", emptyList()).prefix.joinToString("") { it.text })
        }
        EmergencyPhrases.categories.flatMap { it.phrases }.forEach { p -> assertEquals(p.en, 5, Language.entries.map { p.text(it) }.toSet().size) }
        assertEquals("Estoy aprendiendo alemán.", EmergencyPhrases.categories[0].phrases[3].meaning(DE))
    }

    @Test fun `normaliza las letras propias de cada idioma`() {
        assertEquals("wie heissen sie", TextTools.normalize("Wie heißen Sie?"))
        assertEquals("ma soeur", TextTools.normalize("Ma sœur"))
        assertFalse(TranscriptFilter.isUsable(Transcript("Untertitel der Amara.org-Community", DE, 0.9f, 0f, 0)))
        assertFalse(TranscriptFilter.isUsable(Transcript("Sous-titres réalisés par la communauté d'Amara.org", FR, 0.9f, 0f, 0)))
    }
}
