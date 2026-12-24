package com.speakassist.core

import java.text.Normalizer

object TextTools {
    fun normalize(s: String): String = Normalizer.normalize(s.lowercase().replace('’', '\'').replace("ß", "ss").replace("œ", "oe").replace("æ", "ae"), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9' ]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    fun words(s: String): List<String> = normalize(s).split(' ').filter { it.isNotEmpty() }

    /** Similitud 0..1 basada en distancia de edición entre palabras. */
    fun similarity(a: String, b: String): Float {
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return 0f
        return 1f - distance(x, y).toFloat() / maxOf(x.size, y.size)
    }

    private fun <T> distance(a: List<T>, b: List<T>): Int {
        var prev = IntArray(b.size + 1) { it }
        for (i in a.indices) {
            val cur = IntArray(b.size + 1); cur[0] = i + 1
            for (j in b.indices) cur[j + 1] = minOf(prev[j + 1] + 1, cur[j] + 1, prev[j] + if (a[i] == b[j]) 0 else 1)
            prev = cur
        }
        return prev[b.size]
    }

    /** Tasa de error por palabra respecto a [reference]. */
    fun wordErrorRate(reference: String, hypothesis: String): Float {
        val r = words(reference)
        return if (r.isEmpty()) 0f else distance(r, words(hypothesis)).toFloat() / r.size
    }

    data class WordMatch(val word: String, val recognized: Boolean)

    /**
     * Marca qué palabras de [target] aparecen, en orden, en [heard] (subsecuencia común más larga).
     * Indica si el reconocedor las entendió; NO evalúa la fonética.
     */
    fun compare(target: String, heard: String): List<WordMatch> {
        val shown = target.split(Regex("\\s+")).filter { words(it).isNotEmpty() }
        val a = shown.map { words(it).joinToString("") }; val b = words(heard)
        val t = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed())
            t[i][j] = if (a[i] == b[j]) t[i + 1][j + 1] + 1 else maxOf(t[i + 1][j], t[i][j + 1])
        val ok = BooleanArray(a.size)
        var i = 0; var j = 0
        while (i < a.size && j < b.size) when {
            a[i] == b[j] -> { ok[i] = true; i++; j++ }
            t[i + 1][j] >= t[i][j + 1] -> i++
            else -> j++
        }
        return shown.mapIndexed { k, w -> WordMatch(w, ok[k]) }
    }

    private val stop = ("i a an the to of in on at is am are was were be it its it's i'm you your my me we our they he she and or but so " +
        "do does did not don't can can't could would will with for that this there have has had just very please").split(' ').toSet()

    private fun stopWords(l: Language) = LanguagePack.of(l)?.stop ?: stop

    fun keywords(s: String, max: Int = 4, language: Language = Language.EN): List<String> =
        words(s).filter { it !in stopWords(language) && it.length > 2 }.distinct().take(max)

    /** Pista: deja el arranque de la frase y la inicial de las palabras con contenido. */
    fun hint(s: String, language: Language = Language.EN): String = s.split(' ').mapIndexed { i, w ->
        val core = words(w).firstOrNull()
        if (i < 2 || core == null || core in stopWords(language)) w else w.first() + "_".repeat((w.count { it.isLetter() } - 1).coerceAtLeast(1))
    }.joinToString(" ")
}

/** Whisper inventa texto con silencio o ruido; estos patrones se descartan. */
object TranscriptFilter {
    private val junk = setOf(
        "thank you for watching", "thanks for watching", "subtitulos realizados por la comunidad de amara org",
        "subtitulos por la comunidad de amara org", "you", "suscribete al canal", "gracias por ver el video",
        "please subscribe", "blank audio", "music", "musica", "silence", "applause", "aplausos",
        "sous titres realises par la communaute d'amara org", "sous titres realises para la communaute d'amara org", "merci d'avoir regarde cette video", "abonnez vous", "musique",
        "untertitel der amara org community", "untertitel im auftrag des zdf fur funk 2017", "vielen dank furs zuschauen", "vielen dank fur's zuschauen", "musik",
        "legendas pela comunidade amara org", "legenda adriana zanotto", "obrigado por assistir", "obrigada por assistir", "inscreva se no canal",
    )

    fun clean(raw: String): String = collapse(
        raw.replace(Regex("[\\[(*♪][^\\])*♪]*[\\])*♪]"), " ").replace(Regex("\\s+"), " ").trim().trim('-').trim(),
    )

    /** Reduce a una sola aparición el fragmento que Whisper repite en bucle (tres o más veces seguidas). */
    private fun collapse(s: String): String {
        val w = s.split(' ')
        val n = w.map { TextTools.normalize(it) }
        for (start in 0..minOf(12, w.size - 3)) for (len in 1..(w.size - start) / 3) {
            val unit = n.subList(start, start + len)
            var end = start + len
            while (end + len <= n.size && n.subList(end, end + len) == unit) end += len
            val times = (end - start) / len
            // Una palabra repetida tres veces puede ser habla real ("no, no, no").
            if (times < if (len == 1) 5 else 3) continue
            val tail = n.subList(end, n.size)
            val cut = tail.size < len && unit.subList(0, tail.size) == tail
            return (w.subList(0, start + len) + if (cut) emptyList() else w.subList(end, w.size)).joinToString(" ")
        }
        return s
    }

    fun isUsable(t: Transcript): Boolean {
        val w = TextTools.words(t.text)
        if (w.isEmpty() || w.joinToString(" ") in junk) return false
        if (t.noSpeech > 0.8f && t.tokenConfidence < 0.5f) return false
        if (t.tokenConfidence < 0.25f) return false
        // Bucle típico: una misma palabra repetida.
        return !(w.size >= 8 && w.toSet().size <= w.size / 5)
    }
}
