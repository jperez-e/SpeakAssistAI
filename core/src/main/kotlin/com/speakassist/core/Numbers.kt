package com.speakassist.core

/**
 * Los modelos pequeños equivocan las cifras escritas con letras («quatre-vingt-quinze» → 45). Antes de traducir se pasan a
 * dígitos, que sí copian bien, y después se comprueba que ninguna se haya perdido.
 */
object Numbers {
    private const val MAX_WORDS = 9
    private val word = Regex("\\p{L}+")

    private fun two(n: Int, l: Language): List<String> = when (l) {
        Language.EN -> listOf(compose(n, EN_LOW, EN_TENS, " "))
        Language.ES -> if (n in 21..29) listOf("veinti" + ES_LOW[n - 20]) + (if (n == 21) listOf("veintiun", "veintiuna") else emptyList())
            else listOf(compose(n, ES_LOW, ES_TENS, " y ")) + (if (n > 30 && n % 10 == 1) listOf("${ES_TENS[n / 10]} y un", "${ES_TENS[n / 10]} y una") else emptyList())
        Language.PT -> listOf(compose(n, PT_LOW, PT_TENS, " e ")) + when (n) { 14 -> listOf("quatorze"); 16 -> listOf("dezasseis"); 17 -> listOf("dezassete"); 19 -> listOf("dezanove"); else -> emptyList() } +
            (if (n > 20 && n % 10 == 1) listOf("${PT_TENS[n / 10]} e uma") else emptyList()) + (if (n > 20 && n % 10 == 2) listOf("${PT_TENS[n / 10]} e duas") else emptyList())
        Language.DE -> listOf(if (n < 20) DE_LOW[n] else (if (n % 10 == 0) "" else (if (n % 10 == 1) "ein" else DE_LOW[n % 10]) + "und") + DE_TENS[n / 10])
        Language.FR -> listOf(
            when {
                n < 17 -> FR_LOW[n]
                n < 20 -> "dix " + FR_LOW[n - 10]
                n < 70 -> FR_TENS[n / 10] + when (n % 10) { 0 -> ""; 1 -> " et un"; else -> " " + FR_LOW[n % 10] }
                n == 71 -> "soixante et onze"
                n < 80 -> "soixante " + two(n - 60, l)[0]
                n == 80 -> "quatre vingts"
                else -> "quatre vingt " + two(n - 80, l)[0]
            },
        ) + when (n) { 70 -> listOf("septante"); 80 -> listOf("quatre vingt", "huitante"); 90 -> listOf("nonante"); else -> if (n in 91..99) listOf("nonante " + FR_LOW[n - 90]) else emptyList() }
    }

    private fun compose(n: Int, low: List<String>, tens: List<String>, join: String) = if (n < 20) low[n] else tens[n / 10] + if (n % 10 == 0) "" else join + low[n % 10]

    private fun hundreds(h: Int, exact: Boolean, l: Language): List<String> = when (l) {
        Language.EN -> listOf(EN_LOW[h] + " hundred") + (if (h == 1) listOf("a hundred") else emptyList())
        Language.ES -> if (h == 1) listOf(if (exact) "cien" else "ciento") else ES_HUNDREDS[h].let { listOf(it, it.dropLast(2) + "as") }
        Language.PT -> if (h == 1) listOf(if (exact) "cem" else "cento") else PT_HUNDREDS[h].let { listOf(it, it.dropLast(2) + "as") }
        Language.DE -> (if (h == 1) listOf("hundert", "einhundert") else listOf(DE_LOW[h] + "hundert"))
        Language.FR -> if (h == 1) listOf("cent") else listOf(FR_LOW[h] + " cent", FR_LOW[h] + " cents")
    }

    private fun below1000(n: Int, l: Language): List<String> {
        if (n < 100) return two(n, l)
        val rest = n % 100
        val h = hundreds(n / 100, rest == 0, l)
        if (rest == 0) return h
        val joins = when (l) { Language.EN -> listOf(" ", " and "); Language.PT -> listOf(" e "); Language.DE -> listOf(""); else -> listOf(" ") }
        return h.flatMap { a -> joins.flatMap { j -> two(rest, l).map { a + j + it } } }
    }

    private fun thousands(n: Int, l: Language): List<String> {
        if (n < 1000) return below1000(n, l)
        val t = n / 1000; val rest = n % 1000
        val head = when (l) {
            Language.EN -> listOf(EN_LOW[t] + " thousand"); Language.DE -> if (t == 1) listOf("tausend", "eintausend") else listOf(DE_LOW[t] + "tausend")
            Language.ES -> listOf(if (t == 1) "mil" else ES_LOW[t] + " mil"); Language.PT -> listOf(if (t == 1) "mil" else PT_LOW[t] + " mil") + (if (t == 2) listOf("duas mil") else emptyList())
            Language.FR -> listOf(if (t == 1) "mille" else FR_LOW[t] + " mille")
        }
        val joins = when (l) { Language.DE -> listOf(""); Language.PT -> listOf(" e ", " "); else -> listOf(" ") }
        val long = if (rest == 0) head else head.flatMap { a -> joins.flatMap { j -> below1000(rest, l).map { a + j + it } } }
        // Años en alemán: «neunzehnhundertachtzig».
        return if (l == Language.DE && n in 1100..1999) long + (DE_LOW[n / 100] + "hundert" + if (n % 100 == 0) "" else two(n % 100, l)[0]) else long
    }

    private val tables: Map<Language, Lazy<Map<String, Int>>> = Language.entries.associateWith { l ->
        lazy { HashMap<String, Int>(16_384).apply { for (n in 0..9999) thousands(n, l).forEach { putIfAbsent(it, n) } } }
    }

    /** Expresiones que contienen un numeral pero no son una cifra: «mil gracias», «cincuenta por cien», «pour cent». */
    private val alone = setOf("mil", "mille", "tausend")
    private val percent = setOf("pour", "por")

    /** Sustituye por dígitos los números escritos con letras a partir de [min]; el resto del texto queda igual. */
    fun toDigits(text: String, l: Language, min: Int = 11): String {
        val source = if (l == Language.DE) halfHours(text) else text
        val tokens = word.findAll(source).toList()
        val norm = tokens.map { TextTools.normalize(it.value) }
        val out = StringBuilder(); var copied = 0; var i = 0
        val table = tables.getValue(l).value
        while (i < tokens.size) {
            var end = i; val key = StringBuilder(); var best = -1; var bestEnd = i
            while (end < tokens.size && end - i < MAX_WORDS) {
                if (end > i && source.substring(tokens[end - 1].range.last + 1, tokens[end].range.first).let { it != " " && it != "-" }) break
                if (end > i) key.append(' ')
                key.append(norm[end]); end++
                table[key.toString()]?.let { best = it; bestEnd = end }
            }
            val single = bestEnd == i + 1
            if (best < min || single && (norm[i] in alone || i > 0 && norm[i - 1] in percent && best == 100)) { i = maxOf(bestEnd, i + 1).takeIf { best >= 0 && best < min } ?: (i + 1); continue }
            out.append(source, copied, tokens[i].range.first).append(best)
            copied = tokens[bestEnd - 1].range.last + 1; i = bestEnd
        }
        return out.append(source, copied, source.length).toString()
    }

    /** «halb zehn» son las 9:30, no las 10:30. */
    private fun halfHours(s: String) = Regex("\\bhalb (\\p{L}+)", RegexOption.IGNORE_CASE).replace(s) { m ->
        val h = DE_LOW.indexOf(TextTools.normalize(m.groupValues[1])); if (h in 1..12) "${if (h == 1) 12 else h - 1}:30 Uhr" else m.value
    }.replace(Regex("(:30 Uhr) Uhr"), "$1")

    private fun digits(s: String): Set<Int> = Regex("\\d+").findAll(s.replace(Regex("(?<=\\d)[.,\\u00a0\\u202f ](?=\\d{3}(\\D|$))"), "")).mapNotNull { it.value.toIntOrNull() }.toSet()

    /** Cifras de [source] que no están en [translation]. Admite el paso de 24 a 12 horas. */
    fun missing(source: String, from: Language, translation: String, to: Language): List<String> {
        val found = digits(toDigits(translation, to, 0))
        return digits(toDigits(source, from)).filter { it !in found && !(it in 13..23 && it - 12 in found) && it != 0 }.map { it.toString() }
    }

    private fun l(s: String) = s.split(' ')
    private val EN_LOW = l("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen")
    private val EN_TENS = l("- - twenty thirty forty fifty sixty seventy eighty ninety")
    private val ES_LOW = l("cero uno dos tres cuatro cinco seis siete ocho nueve diez once doce trece catorce quince dieciseis diecisiete dieciocho diecinueve")
    private val ES_TENS = l("- - veinte treinta cuarenta cincuenta sesenta setenta ochenta noventa")
    private val ES_HUNDREDS = l("- - doscientos trescientos cuatrocientos quinientos seiscientos setecientos ochocientos novecientos")
    private val PT_LOW = l("zero um dois tres quatro cinco seis sete oito nove dez onze doze treze catorze quinze dezesseis dezessete dezoito dezenove")
    private val PT_TENS = l("- - vinte trinta quarenta cinquenta sessenta setenta oitenta noventa")
    private val PT_HUNDREDS = l("- - duzentos trezentos quatrocentos quinhentos seiscentos setecentos oitocentos novecentos")
    private val FR_LOW = l("zero un deux trois quatre cinq six sept huit neuf dix onze douze treize quatorze quinze seize")
    private val FR_TENS = l("- - vingt trente quarante cinquante soixante")
    private val DE_LOW = l("null eins zwei drei vier funf sechs sieben acht neun zehn elf zwolf dreizehn vierzehn funfzehn sechzehn siebzehn achtzehn neunzehn")
    private val DE_TENS = l("- - zwanzig dreissig vierzig funfzig sechzig siebzig achtzig neunzig")
}
