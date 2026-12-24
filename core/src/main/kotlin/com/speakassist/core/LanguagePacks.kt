package com.speakassist.core

/**
 * Todo lo que un idioma necesita además del modelo: respuestas instantáneas y, sobre todo, las reglas que impiden contestar
 * por el usuario. Los patrones se comparan con [TextTools.normalize]: minúsculas, sin tildes, «ß» como «ss» y guiones como espacios.
 */
internal class LanguagePack(
    val quick: List<Pair<QuickReplies.Entry, List<String>>>,
    val deferral: String,
    /** Pregunta por un dato personal → plantilla con hueco. El orden importa: gana la primera que coincide. */
    topics: List<Triple<Fact, String, String>>,
    invitation: String,
    val check: String, val accept: String, val decline: String,
    yesNo: String, val yes: String, val no: String,
    sensitive: String,
    commitment: String,
    stop: String,
    val replyShots: List<Pair<String, String>>,
    val correctionShots: List<Pair<String, String>>,
    /** Ejemplos de traducción (idioma, español) que se añaden a los comunes. */
    val translationShots: List<Pair<String, String>>,
    /** Falso si el idioma escribe todos los sustantivos con mayúscula: no sirve para detectar nombres inventados. */
    val capitalsMarkNames: Boolean = true,
) {
    val topics = topics.map { (f, q, r) -> Triple(f, Regex(q), r) }
    val invitation = Regex(invitation)
    val yesNo = Regex(yesNo)
    val sensitive = Regex("\\b($sensitive)\\b")
    val commitment = Regex("\\b($commitment)\\b")
    val stop = stop.split(' ').toSet()

    /** Dato del perfil que contesta la pregunta y significado de la plantilla. */
    enum class Fact(known: String, val meaning: String) {
        NAME("\\bname\\b", "Me llamo ___."), CONTACT("\\b(phone|email)\\b", "Es ___."),
        ORIGIN("\\b(from|born|nationality|country)\\b", "Soy de ___."), HOME("\\b(live|living|lives)\\b", "Vivo en ___."),
        AGE("\\b(years old|age|birthday|born)\\b", "Tengo ___ años."),
        COUPLE("\\b(married|single|wife|husband|girlfriend|boyfriend|partner|divorced)\\b", "Estoy ___."),
        FAMILY("\\b(kids?|child|children|sons?|daughters?|brothers?|sisters?|siblings?|pets?|dogs?|cats?)\\b", "Tengo ___."),
        JOB("\\b(job|work|profession|student|study|studies|studying)\\b", "Trabajo como ___."),
        EMPLOYER("\\b(company|work (at|for)|employer)\\b", "Trabajo en ___."),
        SINCE("\\b(years?|months?|since)\\b", "Desde hace unos ___."),
        PAST("\\b(yesterday|weekend|vacation|trip)\\b", "Estuvo bien. Yo ___."), PLANS("\\bplans?\\b", "Voy a ___.");

        val known = Regex(known, RegexOption.IGNORE_CASE)
    }

    companion object {
        fun of(l: Language): LanguagePack? = when (l) { Language.FR -> french; Language.DE -> german; Language.PT -> portuguese; else -> null }

        private fun q(es: String, reply: String, meaning: String, vararg keys: String) = QuickReplies.Entry(es, reply, meaning) to keys.toList()

        private val french by lazy {
            LanguagePack(
                quick = listOf(
                    q("Hola.", "Bonjour ! Comment allez-vous ?", "¡Hola! ¿Cómo está?", "bonjour", "salut", "coucou", "allô"),
                    q("Buenas noches.", "Bonsoir ! Comment allez-vous ?", "¡Buenas noches! ¿Cómo está?", "bonsoir"),
                    q("¿Cómo está?", "Je vais bien, merci. Et vous ?", "Estoy bien, gracias. ¿Y usted?", "comment allez-vous", "comment ça va", "ça va", "comment vas-tu", "comment tu vas", "salut ça va", "bonjour comment allez-vous", "bonjour ça va"),
                    q("Mucho gusto.", "Enchanté, moi aussi.", "Igualmente, mucho gusto.", "enchanté", "enchantée", "ravi de vous rencontrer", "ravie de vous rencontrer"),
                    q("Gracias.", "Je vous en prie.", "De nada.", "merci", "merci beaucoup", "merci bien"),
                    q("De nada.", "Merci encore !", "¡Gracias de nuevo!", "de rien", "je vous en prie", "je t'en prie"),
                    q("Adiós.", "Au revoir ! Bonne journée.", "¡Adiós! Que tenga un buen día.", "au revoir", "à bientôt", "à plus tard"),
                    q("Que tenga un buen día.", "Merci, vous aussi !", "¡Gracias, igualmente!", "bonne journée", "bonne soirée", "passez une bonne journée"),
                    q("¿Me entiende?", "Oui, un peu. Parlez lentement, s'il vous plaît.", "Sí, un poco. Hable despacio, por favor.", "vous comprenez", "tu comprends", "vous me comprenez", "tu me comprends"),
                ),
                deferral = "J'ai besoin d'un moment pour y réfléchir.",
                topics = listOf(
                    Triple(Fact.NAME, "\\b(tu t'appelles|t'appelles tu|vous vous appelez|comment vous appelez|quel est (ton|votre) (nom|prenom)|c'est quoi (ton|votre) (nom|prenom)|qui (es tu|etes vous))\\b", "Je m'appelle ___."),
                    Triple(Fact.CONTACT, "\\b(ton|votre) (numero|telephone|mail|email|e mail|adresse (mail|email|e mail)|courriel)\\b", "C'est ___."),
                    Triple(Fact.ORIGIN, "\\bd'ou (viens tu|tu viens|venez vous|vous venez|es tu|etes vous)\\b|\\b(viens|venez|es|etes) d'ou\\b|\\bou (es tu|etes vous) nee?\\b|\\b(ta|votre) nationalite\\b|\\bquel pays\\b", "Je viens de ___."),
                    Triple(Fact.HOME, "\\bou (est ce que )?(tu |vous )?(habite[sz]|vis|vivez)\\b|\\b(habite[sz]|vis|vivez) (tu |vous )?(ou|ici|pres|dans|a)\\b|\\b(ton|votre) adresse\\b", "J'habite à ___."),
                    Triple(Fact.AGE, "\\bquel age (as tu|avez vous|tu as|vous avez)\\b|\\b(as|avez) quel age\\b|\\b(ta|votre) date de naissance\\b|\\b(ton|votre) anniversaire\\b", "J'ai ___ ans."),
                    Triple(Fact.COUPLE, "\\b(tu es|es tu|vous etes|etes vous) (mariee?|celibataire|en couple)\\b|\\b(as tu|tu as|avez vous|vous avez) une? (mari|femme|copain|copine|petit ami|petite amie|conjointe?|compagnon|compagne)\\b", "Je suis ___."),
                    Triple(Fact.FAMILY, "\\b(as tu|tu as|avez vous|vous avez) (des |une? |combien d'|combien de )(enfants?|freres?|soeurs?|animaux|animal|fils|filles?|chiens?|chats?)\\b|\\bcombien (d'|de )(enfants|animaux|freres|soeurs|fils|filles)\\b", "J'ai ___."),
                    Triple(Fact.JOB, "\\b(fais tu|faites vous|tu fais|vous faites) (quoi )?(dans la vie|comme (travail|metier))\\b|\\bquel est (ton|votre) (metier|travail|emploi)\\b|\\bquelle est (ta|votre) profession\\b", "Je travaille comme ___."),
                    Triple(Fact.EMPLOYER, "\\bou (est ce que )?(tu |vous )?travaill(es|ez)\\b|\\btravaill(es|ez) (tu |vous )?ou\\b|\\b(dans|pour) quelle (entreprise|societe)\\b", "Je travaille chez ___."),
                    Triple(Fact.SINCE, "\\bdepuis (combien|quand)\\b|\\bca fait combien de temps\\b|\\bcombien d'annees\\b", "Depuis environ ___."),
                    Triple(Fact.PAST, "\\b(as tu|avez vous|tu as|vous avez) fait (quoi )?(hier|ce week|ce weekend|le week|pendant|la semaine)\\b|\\bcomment (etait|etaient|s'est passee?|se sont passees) (ton|ta|tes|votre|vos)\\b", "C'était bien. J'ai ___."),
                    Triple(Fact.PLANS, "\\b(fais tu|faites vous|tu fais|vous faites|vas tu faire|allez vous faire|tu vas faire|vous allez faire) (quoi )?(ce soir|demain|aujourd'hui|ce week|ce weekend|cette|la semaine|samedi|dimanche|apres)\\b|\\b(tes|vos|des) (plans|projets)\\b", "Je vais ___."),
                ),
                invitation = "\\b(peux tu|pouvez vous|tu peux|vous pouvez|pourrais tu|pourriez vous|tu pourrais|vous pourriez) (venir|(nous |me )?rejoindre|aller|passer|assister|participer|etre la|m'aider (demain|ce|cette|la semaine|samedi|dimanche))\\b|" +
                    "\\b(veux tu|voulez vous|tu veux|vous voulez|voudrais tu|voudriez vous|tu voudrais|vous voudriez|aimerais tu|aimeriez vous|tu aimerais|vous aimeriez|ca (te|vous) dit (de|d')|envie (de|d')) ?(venir|aller|sortir|manger|boire|prendre|diner|dejeuner|(nous |me )?rejoindre|m'accompagner)\\b|" +
                    "\\b(es tu|etes vous|tu es|vous etes) (libre|disponible|dispo|occupee?)\\b|\\bsi on (allait|sortait|mangeait|prenait|se voyait|dinait|dejeunait|buvait)\\b|\\bon (se voit|mange ensemble|va (boire|manger|prendre|sortir|au))\\b",
                check = "Je vérifie et je vous dis.", accept = "Oui, avec plaisir !", decline = "Malheureusement, je ne peux pas.",
                yesNo = "^(et |mais |alors |donc |bon |ah |oh |euh |bonjour |salut )*(est ce que (tu|vous)|(as|es|\\w+s) tu|(etes|faites|dites|\\w+ez) vous|tu|vous) (?!sais|savez|penses|pensez|veux|voulez|comprends|comprenez|peux|pouvez|pourr|entends|entendez)",
                yes = "Oui.", no = "Non.",
                sensitive = "mot de passe|code (pin|secret|confidentiel)|numero de (carte|securite sociale|compte|passeport)|carte (de credit|bancaire|bleue)|compte bancaire|iban|combien (tu |vous )?gagne[sz]|salaire|signe[rsz]? (ici|ce|cette|le|la|ca)|signature|contrat|" +
                    "acceptes tu|acceptez vous|tu acceptes|vous acceptez|accepter (l'offre|le poste|cette|ce)|(tu es|es tu|vous etes|etes vous) d'accord|promets|promettez|promettre|t'engager?|t'engages|vous engage[rz]|garanti[rs]?|garantissez|(me |nous )?pret(er|es tu|ez vous)( moi)?|un pret|(me|nous) (payer|paie[sz]?)|payer (pour|la|le|les)|payez|investir|virement|acheter (ca|ceci|cela|ce|cette|celui)|" +
                    "enceinte|medicaments?|allergi\\w+|diagnosti\\w+|maladies?|casier judiciaire|condamnee?|titre de sejour|sans papiers|(ton|votre) visa|proces|m'epouser|epouse moi|gay|religion|vote[rsz]?|quand (peux tu|pouvez vous|tu peux|vous pouvez) commencer",
                commitment = "je (vous |te |t'|le |la |l'|les |m'en |y )?\\w+rai|j'(y |en )?\\w+rai|je vais (?!bien|tres bien|mieux|pas)|je (viens(?! de)|promets|peux (?!pas)|(t'|vous )aide|paie|m'en occupe|(t'|vous )(appelle|envoie))|j'(accepte|arrive)|d'accord|bien sur|avec plaisir|pas de probleme|compte[rz]? sur moi|on se voit|a (demain|ce soir|samedi|dimanche)|laisse[rz]? moi|marche conclu",
                stop = "je tu il elle on nous vous ils elles me te se le la les l un une des du de d a au aux en et ou mais que qui ne pas est es suis sommes etes sont ai as avez avons ont ce cet cette ces mon ma mes ton ta tes son sa ses votre vos notre nos dans sur pour avec par plus tres y j'ai c'est s'il plait",
                replyShots = listOf("Comment s'est passé votre week-end ?" to "Très bien, merci. Et le vôtre ?", "Mon téléphone est cassé." to "Oh non ! Que s'est-il passé ?"),
                correctionShots = listOf("Je suis allé à le magasin hier." to "Je suis allé au magasin hier.", "Où est la gare ?" to "Où est la gare ?"),
                translationShots = listOf(
                    "Le vol de 7 h 45 est annulé." to "El vuelo de las 7:45 está cancelado.",
                    "On se voit avant mardi ?" to "¿Nos vemos antes del martes?",
                    "Pourriez-vous me donner le mot de passe, s'il vous plaît ?" to "¿Me podría dar la contraseña, por favor?",
                    "J'en ai marre d'attendre, tu me manques." to "Estoy harto de esperar, te extraño.",
                    "Il manque encore 68 euros." to "Todavía faltan 68 euros.",
                ),
            )
        }

        private val german by lazy {
            LanguagePack(
                quick = listOf(
                    q("Hola.", "Hallo! Wie geht es Ihnen?", "¡Hola! ¿Cómo está?", "hallo", "hi", "guten tag", "grüß gott", "servus"),
                    q("Buenos días.", "Guten Morgen! Wie geht es Ihnen?", "¡Buenos días! ¿Cómo está?", "guten morgen", "morgen"),
                    q("Buenas noches.", "Guten Abend! Wie geht es Ihnen?", "¡Buenas noches! ¿Cómo está?", "guten abend"),
                    q("¿Cómo está?", "Mir geht es gut, danke. Und Ihnen?", "Estoy bien, gracias. ¿Y usted?", "wie geht es ihnen", "wie geht's", "wie geht es dir", "wie geht's dir", "hallo wie geht's", "hallo wie geht es ihnen", "hallo wie geht es dir"),
                    q("Mucho gusto.", "Freut mich auch.", "Igualmente, mucho gusto.", "freut mich", "schön sie kennenzulernen", "schön dich kennenzulernen", "sehr erfreut", "es freut mich sie kennenzulernen"),
                    q("Gracias.", "Bitte schön.", "De nada.", "danke", "danke schön", "vielen dank", "dankeschön", "danke sehr"),
                    q("De nada.", "Nochmals danke!", "¡Gracias de nuevo!", "gern geschehen", "keine ursache", "bitte schön", "bitte sehr"),
                    q("Adiós.", "Tschüss! Machen Sie es gut.", "¡Adiós! Que le vaya bien.", "tschüss", "auf wiedersehen", "bis bald", "bis später", "mach's gut", "ciao"),
                    q("Que tenga un buen día.", "Danke, ebenso!", "¡Gracias, igualmente!", "schönen tag noch", "einen schönen tag noch", "schönen abend noch", "ich wünsche ihnen einen schönen tag"),
                    q("¿Me entiende?", "Ja, ein bisschen. Bitte sprechen Sie langsam.", "Sí, un poco. Hable despacio, por favor.", "verstehen sie mich", "verstehst du mich", "verstehen sie", "verstehst du"),
                ),
                deferral = "Ich brauche einen Moment, um darüber nachzudenken.",
                topics = listOf(
                    Triple(Fact.NAME, "\\bwie (heissen sie|heisst du)\\b|\\b(was|wie) ist (dein|ihr) name\\b|\\bwer (bist du|sind sie)\\b", "Ich heiße ___."),
                    Triple(Fact.CONTACT, "\\b(deine?|ihre?) (telefonnummer|handynummer|nummer|e mail|email|mail)\\b", "Das ist ___."),
                    Triple(Fact.ORIGIN, "\\bwoher (kommst du|kommen sie|bist du|sind sie)\\b|\\bwo (kommst du|kommen sie)( denn)? her\\b|\\bwo (bist du|sind sie|wurdest du|wurden sie) (geboren|aufgewachsen)\\b|\\baus welchem land\\b|\\b(deine|ihre) (nationalitat|staatsangehorigkeit)\\b", "Ich komme aus ___."),
                    Triple(Fact.HOME, "\\bwo (wohnst du|wohnen sie|lebst du|leben sie)\\b|\\b(wohnst du|wohnen sie|lebst du|leben sie) (hier|in|allein)\\b|\\b(deine|ihre) adresse\\b", "Ich wohne in ___."),
                    Triple(Fact.AGE, "\\bwie alt (bist du|sind sie)\\b|\\bwann (hast du|haben sie) geburtstag\\b|\\b(dein|ihr) (alter|geburtsdatum)\\b", "Ich bin ___ Jahre alt."),
                    Triple(Fact.COUPLE, "\\b(bist du|sind sie) (verheiratet|ledig|single|geschieden)\\b|\\b(hast du|haben sie) (eine?n? )?(frau|mann|freund|freundin|partner|partnerin)\\b", "Ich bin ___."),
                    Triple(Fact.FAMILY, "\\b(hast du|haben sie) (eine?n? |viele )?(kind|kinder|sohn|tochter|geschwister|bruder|schwester|haustiere?|hund|katze)\\b|\\bwie viele (kinder|geschwister|haustiere)\\b", "Ich habe ___."),
                    Triple(Fact.JOB, "\\bwas (machst du|machen sie|bist du|sind sie)( denn)? (beruflich|von beruf)\\b|\\bwas ist (dein|ihr) beruf\\b|\\bals was (arbeitest|arbeiten)\\b", "Ich arbeite als ___."),
                    Triple(Fact.EMPLOYER, "\\bwo (arbeitest du|arbeiten sie)\\b|\\b(bei|fur) welche[mnrs]? (firma|unternehmen)\\b", "Ich arbeite bei ___."),
                    Triple(Fact.SINCE, "\\bwie lange (\\w+) (du|sie) (schon|hier|bereits|dort|da|deutsch|in)\\b|\\bseit wann\\b|\\bwie viele jahre\\b", "Seit ungefähr ___."),
                    Triple(Fact.PAST, "\\bwas (hast du|haben sie) (gestern|am|letzte\\w*|heute|im)\\b.*\\bgemacht\\b|\\bwie war(en)? (deine?|ihre?|das) (wochenende|tag|urlaub|reise|ferien)\\b", "Es war gut. Ich habe ___."),
                    Triple(Fact.PLANS, "\\bwas (machst du|machen sie) (heute|morgen|am|nachste\\w*|dieses|ubermorgen)\\b|\\bwas (hast du|haben sie) .{0,30}vor\\b|\\b(deine|ihre) plane\\b", "Ich werde ___."),
                ),
                invitation = "\\b(kannst du|konnen sie|konntest du|konnten sie) .{0,40}?\\b(kommen|mitkommen|vorbeikommen|teilnehmen|dabei sein|mitgehen)\\b|" +
                    "\\b(willst du|wollen sie|mochtest du|mochten sie|hast du lust|haben sie lust|magst du|mogen sie) .{0,40}?\\b(kommen|mitkommen|gehen|treffen|essen|trinken|ausgehen|mitgehen)\\b|" +
                    "\\b(hast du|haben sie) .{0,20}?\\bzeit\\b|\\b(bist du|sind sie) .{0,20}?\\b(frei|verfugbar|beschaftigt)\\b|\\b(wollen|sollen) wir .{0,40}?\\b(gehen|treffen|essen|trinken|ausgehen)\\b|\\blass(t|en sie)? uns\\b|\\bkommst du mit\\b|\\bkommen sie mit\\b",
                check = "Ich schaue nach und sage Ihnen Bescheid.", accept = "Ja, sehr gern!", decline = "Es tut mir leid, ich kann nicht.",
                yesNo = "^(und |aber |also |na |oh |ja |hallo |sag mal )*(\\w+st du|\\w+t ihr|(sind|\\w+en) sie|du|sie) (?!wissen|weisst|meinen|denken|glauben|wollen|konnen|konnten|mochten|verstehen)(?<!(weisst|meinst|denkst|glaubst|willst|kannst|konntest|mochtest|verstehst) du )(?<!(wissen|meinen|denken|glauben|wollen|konnen|konnten|mochten|verstehen) sie )",
                yes = "Ja.", no = "Nein.",
                sensitive = "passwort|kennwort|pin|kreditkarte\\w*|kartennummer|bankkonto|bankverbindung|kontonummer|iban|sozialversicherungsnummer|ausweisnummer|passnummer|wie ?viel verdien\\w+|gehalt|unterschreib\\w*|unterschrift|unterzeichn\\w*|\\w*vertrag\\w*|" +
                    "(stimmst du|stimmen sie) .{0,20}?zu|einverstanden|akzeptier\\w*|versprich\\w*|versprech\\w*|verpflicht\\w*|garantier\\w*|leihst|leihen|darlehen|kredit|(be)?zahlst|(be)?zahlen|uberweis\\w*|investier\\w*|kaufst du|kaufen sie|" +
                    "schwanger|medikament\\w*|allergi\\w*|allergisch|diagnos\\w*|krankheit\\w*|verhaftet|vorstrafe\\w*|vorbestraft|verurteilt|aufenthalts\\w+|visum|klage|heirate\\w* mich|mich heiraten|schwul|lesbisch|religion|religios|wen (wahlst|wahlen)|wann (kannst du|konnen sie|konntest du|konnten sie) .{0,15}?(anfangen|beginnen)",
                commitment = "ich (werde|komme(?! aus)|verspreche|akzeptiere|helfe|kann (?!nicht|kein|leider)|mache das|rufe|schicke|sende|bezahle|zahle|bringe|nehme .{0,20}?an|stimme|kummere)|wir werden|kein problem|naturlich|klar|sehr gerne?|^(ja )?gerne?|sicher|abgemacht|einverstanden|bis (morgen|spater|dann|heute abend)|lass(en sie)? mich|verlass(en sie sich|dich)|in ordnung",
                stop = "ich du er sie es wir ihr mich dich sich mir dir ihm ihnen uns euch der die das den dem des ein eine einen einem einer und oder aber dass ist bin bist sind seid war hat habe haben hast zu in im an am auf mit von fur bei nicht kein keine ja nein bitte sehr auch so wie was mein meine dein deine ihre ihren",
                replyShots = listOf("Wie war Ihr Wochenende?" to "Es war schön, danke. Und Ihres?", "Mein Handy ist kaputt." to "Oh nein! Was ist passiert?"),
                correctionShots = listOf("Ich habe gestern ins Kino gegangen." to "Ich bin gestern ins Kino gegangen.", "Wo ist der Bahnhof?" to "Wo ist der Bahnhof?"),
                translationShots = listOf(
                    "Der Flug um 7:45 Uhr fällt aus." to "El vuelo de las 7:45 está cancelado.",
                    "Sehen wir uns vor Dienstag?" to "¿Nos vemos antes del martes?",
                    "Könnten Sie mir bitte das Passwort geben?" to "¿Me podría dar la contraseña, por favor?",
                    "Ich habe das Warten satt, du fehlst mir." to "Estoy harto de esperar, te extraño.",
                    "Es fehlen noch 68 Euro." to "Todavía faltan 68 euros.",
                ),
                capitalsMarkNames = false,
            )
        }

        private val portuguese by lazy {
            LanguagePack(
                quick = listOf(
                    q("Hola.", "Olá! Tudo bem?", "¡Hola! ¿Todo bien?", "oi", "olá", "alô"),
                    q("Buenos días.", "Bom dia! Tudo bem?", "¡Buenos días! ¿Todo bien?", "bom dia"),
                    q("Buenas tardes.", "Boa tarde! Tudo bem?", "¡Buenas tardes! ¿Todo bien?", "boa tarde"),
                    q("Buenas noches.", "Boa noite! Tudo bem?", "¡Buenas noches! ¿Todo bien?", "boa noite"),
                    q("¿Cómo estás?", "Estou bem, obrigado. E você?", "Estoy bien, gracias. ¿Y tú?", "tudo bem", "como vai", "como você está", "como vai você", "como estás", "oi tudo bem", "olá tudo bem", "tudo bom", "bom dia tudo bem"),
                    q("Mucho gusto.", "O prazer é meu.", "El gusto es mío.", "prazer", "muito prazer", "prazer em conhecê-lo", "prazer em conhecê-la", "prazer em te conhecer"),
                    q("Gracias.", "De nada.", "De nada.", "obrigado", "obrigada", "muito obrigado", "muito obrigada", "valeu"),
                    q("De nada.", "Obrigado mais uma vez!", "¡Gracias de nuevo!", "de nada", "imagina", "por nada"),
                    q("Adiós.", "Tchau! Se cuida.", "¡Adiós! Cuídate.", "tchau", "até logo", "até mais", "adeus", "até breve"),
                    q("Que tengas un buen día.", "Obrigado, igualmente!", "¡Gracias, igualmente!", "tenha um bom dia", "tenha uma boa tarde", "tenha uma boa noite", "bom fim de semana"),
                    q("¿Me entiendes?", "Sim, um pouco. Fale devagar, por favor.", "Sí, un poco. Habla despacio, por favor.", "você entende", "você me entende", "entendeu", "está me entendendo"),
                ),
                deferral = "Preciso de um momento para pensar nisso.",
                topics = listOf(
                    Triple(Fact.NAME, "\\bcomo (e que )?(voce |o senhor |a senhora |tu )?(se chama|te chamas)\\b|\\bqual (e )?(o )?(seu|teu) nome\\b|\\bquem (e voce|voce e|es tu)\\b", "Meu nome é ___."),
                    Triple(Fact.CONTACT, "\\b(seu|teu) (numero|telefone|celular|telemovel|email|e mail|whatsapp)\\b", "É ___."),
                    Triple(Fact.ORIGIN, "\\bde onde (e que )?(voce |tu |o senhor |a senhora )?(e|es|vem|vens)\\b|\\b(e|es|vem|vens) de onde\\b|\\bonde (e que )?(voce |tu )?nasce(u|ste)\\b|\\b(sua|tua) nacionalidade\\b|\\bde (que|qual) pais\\b", "Sou de ___."),
                    Triple(Fact.HOME, "\\bonde (e que )?(voce |tu |o senhor |a senhora )?(moras?|vives?)\\b|\\b(moras?|vives?) (onde|aqui|em|perto|sozinh[oa])\\b|\\b(seu|teu) endereco\\b|\\b(sua|tua) morada\\b", "Moro em ___."),
                    Triple(Fact.AGE, "\\bquantos anos (e que )?(voce |tu |o senhor |a senhora )?(tem|tens)\\b|\\b(tem|tens) quantos anos\\b|\\b(sua|tua) idade\\b|\\b(seu|teu) aniversario\\b|\\bdata de nascimento\\b", "Tenho ___ anos."),
                    Triple(Fact.COUPLE, "\\b(voce|tu|senhor|senhora) (e|es|esta|estas) (casad[oa]|solteir[oa]|divorciad[oa])\\b|^(e|es) (casad[oa]|solteir[oa])\\b|\\b(tem|tens) (um |uma )?(namorad[oa]|marido|esposa|mulher|companheir[oa])\\b", "Sou ___."),
                    Triple(Fact.FAMILY, "\\b(tem|tens) (quantos |quantas |algum |alguma |um |uma )?(filh\\w+|irma\\w*|animais|animal|cachorr\\w+|gat[oa]s?)\\b|\\bquant[oa]s (filh\\w+|irma\\w*)\\b", "Tenho ___."),
                    Triple(Fact.JOB, "\\bo que (e que )?(voce |tu |o senhor |a senhora )?(faz|fazes) (da|na) vida\\b|\\b(com|em) (o )?que (e que )?(voce |tu |o senhor |a senhora )?trabalhas?\\b|\\bqual (e )?(a )?(sua|tua) profissao\\b", "Trabalho como ___."),
                    Triple(Fact.EMPLOYER, "\\bonde (e que )?(voce |tu |o senhor |a senhora )?trabalhas?\\b|\\btrabalhas? onde\\b|\\bem (qual|que) empresa\\b", "Trabalho na empresa ___."),
                    Triple(Fact.SINCE, "\\b(ha|faz) quanto tempo\\b|\\bquanto tempo faz\\b|\\bdesde quando\\b|\\b(ha|faz) quantos anos\\b", "Há cerca de ___."),
                    Triple(Fact.PAST, "\\bo que (e que )?(voce |tu )?(fez|fizeste) (ontem|no|na|nas|hoje|semana)\\b|\\bcomo (foi|foram) (o |a |as )?(seu|teu|sua|tua|suas|tuas) (fim de semana|final de semana|dia|viagem|ferias)\\b", "Foi bom. Eu ___."),
                    Triple(Fact.PLANS, "\\bo que (e que )?(voce |tu )?(vai|vais) fazer\\b|\\b(seus|teus) planos\\b|\\b(tem|tens) (algum )?planos?\\b", "Vou ___."),
                ),
                invitation = "\\b(pode|podes|poderia|poderias|podia|consegue|consegues) (vir|ir|participar|estar la|se juntar|me encontrar|me ajudar (amanha|hoje|n[oa]|sabado|domingo))\\b|" +
                    "\\b(quer|queres|quer voce|gostaria de|gostarias de|topa|vamos|bora|que tal|tem vontade de) (vir|ir|sair|jantar|almocar|comer|beber|tomar|nos encontrar|marcar|combinar)\\b|\\b(esta|estas|estara|vai estar) (livre|disponivel|ocupad[oa])\\b|\\bvem comigo\\b",
                check = "Vou ver e te aviso.", accept = "Sim, eu adoraria!", decline = "Infelizmente, não posso.",
                yesNo = "^(e |mas |entao |bom |ah |oh |oi |ola )*((voce|tu|o senhor|a senhora) (?!sabe|acha|pensa|quer|entende|pode|poderia|consegue)|(gostas?|tem|tens|trabalhas?|estudas?|falas?|conheces?|joga|jogas|ja \\w+) )",
                yes = "Sim.", no = "Não.",
                sensitive = "senha|palavra passe|codigo pin|cartao de credito|numero do (cartao|passaporte)|conta bancaria|numero da conta|cpf|quanto (voce |tu )?ganhas?|salario|assin(a|as|ar|e) (aqui|isto|isso|este|esta|o|a)|assinatura|contrato|aceitas?|aceitar|concordas?|promet\\w+|compromet\\w+|garant\\w+|" +
                    "empresta\\w*|emprestimo|(me|nos) pag(a|ar|as|ue)|pagar (por|o|a|os|as)|investir|transferencia|transferir|compr(a|ar|as) (isto|isso|este|esta)|gravida|medicament\\w*|remedios?|alergi\\w*|alergic[oa]|diagnostic\\w*|doencas?|condenad[oa]|antecedentes|(seu|teu|do) visto|indocumentad[oa]|" +
                    "casa(r)? comigo|gay|religiao|vot(a|ar|as|ou) em|quando (voce |tu )?(pode|podes|poderia) comecar",
                commitment = "eu (vou|irei|prometo|aceito|concordo|posso|ajudo|pago|ligo|envio|mando|trago|levo|farei)|vou (ajudar|ligar|enviar|mandar|pagar|fazer|estar|ir|trazer|levar|te|lhe|verificar|resolver)|posso (ajudar|ligar|enviar|pagar|ir|fazer|te|lhe|trazer)|prometo|aceito|concordo|combinado|claro|com certeza|sem problemas?|(pode contar|conte) comigo|ate (amanha|la|logo|mais)|deixa comigo|adoraria|fechado|vamos",
                stop = "eu tu voce ele ela nos eles elas me te se o a os as um uma de do da dos das em no na nos nas e ou mas que com por para pra ao aos nao sim e es sou somos sao esta estou tem tenho meu minha seu sua isso isto muito mais ja tambem favor",
                replyShots = listOf("Como foi o seu fim de semana?" to "Foi bom, obrigado. E o seu?", "Meu celular quebrou." to "Nossa! O que aconteceu?"),
                correctionShots = listOf("Eu gosto muito esta cidade." to "Eu gosto muito desta cidade.", "Onde fica a estação?" to "Onde fica a estação?"),
                translationShots = listOf(
                    "O voo das 7h45 foi cancelado." to "El vuelo de las 7:45 está cancelado.",
                    "A gente se vê antes de terça-feira?" to "¿Nos vemos antes del martes?",
                    "Você poderia me dar a senha, por favor?" to "¿Me podría dar la contraseña, por favor?",
                    "Cansei de esperar, estou com saudade de casa." to "Estoy harto de esperar, extraño mi casa.",
                    "Ainda faltam 68 reais." to "Todavía faltan 68 reales.",
                ),
            )
        }
    }
}
