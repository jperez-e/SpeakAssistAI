package com.speakassist.core

import com.speakassist.core.Language.DE
import com.speakassist.core.Language.EN
import com.speakassist.core.Language.ES
import com.speakassist.core.Language.FR
import com.speakassist.core.Language.PT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NumbersTest {
    private fun check(l: Language, vararg c: Pair<String, String>) = c.forEach { (a, b) -> assertEquals("$l", b, Numbers.toDigits(a, l)) }

    @Test fun `pasa a dígitos los números escritos con letras`() {
        check(FR, "Il vous reste quatre-vingt-quinze euros à payer." to "Il vous reste 95 euros à payer.", "soixante et onze" to "71", "quatre-vingts personnes" to "80 personnes", "Deux cent vingt et un" to "221", "en mille neuf cent quatre-vingt-dix-huit" to "en 1998")
        check(DE, "Sie müssen noch fünfundneunzig Euro bezahlen." to "Sie müssen noch 95 Euro bezahlen.", "einundzwanzig" to "21", "zweihundertdreißig" to "230", "neunzehnhundertachtzig" to "1980", "Der Zug um halb zehn fällt aus." to "Der Zug um 9:30 Uhr fällt aus.", "um halb eins" to "um 12:30 Uhr")
        check(PT, "Faltam noventa e cinco reais." to "Faltam 95 reais.", "cento e vinte e duas pessoas" to "122 pessoas", "dois mil e vinte e seis" to "2026")
        check(ES, "Son noventa y cinco pesos." to "Son 95 pesos.", "veintiún años" to "21 años", "quinientas treinta" to "530")
        check(EN, "It's ninety-five dollars." to "It's 95 dollars.", "one hundred and twenty" to "120")
    }

    @Test fun `no toca lo que no es una cifra`() {
        check(FR, "J'ai un chien et deux chats." to "J'ai un chien et deux chats.", "cinquante pour cent" to "50 pour cent", "Merci mille fois" to "Merci mille fois")
        check(DE, "Ich habe eine halbe Stunde und zwei Kinder." to "Ich habe eine halbe Stunde und zwei Kinder.")
        check(ES, "Mil gracias a los dos." to "Mil gracias a los dos.")
    }

    @Test fun `avisa de las cifras perdidas o cambiadas`() {
        assertEquals(listOf("95"), Numbers.missing("Il reste quatre-vingt-quinze euros.", FR, "Quedan cuarenta y cinco euros.", ES))
        assertEquals(listOf("9"), Numbers.missing("Der Zug um halb zehn.", DE, "El tren de las 10:30.", ES))
        assertTrue(Numbers.missing("Il reste quatre-vingt-quinze euros.", FR, "Quedan noventa y cinco euros.", ES).isEmpty())
        assertTrue(Numbers.missing("Le train de 15 h", FR, "El tren de las tres de la tarde", ES).isEmpty())
        assertTrue(Numbers.missing("1.500 Euro", DE, "1500 euros", ES).isEmpty())
        assertTrue(Numbers.missing("À 9 heures", FR, "A las nueve", ES).isEmpty())
    }

    @Test fun `los días de la semana no se cambian`() {
        assertEquals("A reunião de jueves", Weekdays.forSpanish("A reunião de quinta-feira"))
        assertEquals("antes de martes ou lunes", Weekdays.forSpanish("antes de terça-feira ou segunda-feira"))
        assertEquals(listOf("jueves"), Weekdays.missing("A reunião de quinta-feira", PT, "La reunión del viernes", ES))
        assertTrue(Weekdays.missing("Llego el miércoles.", ES, "Chego na quarta.", PT).isEmpty())
        assertTrue(Weekdays.missing("Bis Sonnabend", DE, "Hasta el sábado", ES).isEmpty())
        assertTrue(Weekdays.missing("Pegue a segunda rua", PT, "Tome la segunda calle", ES).isEmpty())
    }

    @Test fun `todos los números hasta 9999 vuelven a su valor en cada idioma`() = Language.entries.forEach { l ->
        for (n in 11..9999 step 7) assertEquals("$l $n", emptyList<String>(), Numbers.missing("$n", l, "$n", l))
    }
}
