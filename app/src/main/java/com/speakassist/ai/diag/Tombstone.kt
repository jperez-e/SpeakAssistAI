package com.speakassist.ai.diag

/**
 * Lee del volcado nativo de Android (protobuf) solo lo que identifica el fallo: señal, mensaje de aborto y pila.
 * Descarta a propósito registros, memoria y logcat, que podrían contener texto de una conversación.
 */
object Tombstone {
    private class Reader(val b: ByteArray, var p: Int = 0, val end: Int = b.size) {
        fun varint(): Long { var r = 0L; var s = 0; while (true) { val x = b[p++].toInt(); r = r or ((x and 127).toLong() shl s); if (x and 128 == 0) return r; s += 7 } }
        /** Recorre los campos; [f] recibe número, valor entero y submensaje (si lo hay). */
        inline fun fields(f: (Int, Long, Reader?) -> Unit) {
            while (p < end) {
                val t = varint(); val n = (t ushr 3).toInt()
                when ((t and 7).toInt()) {
                    0 -> f(n, varint(), null)
                    1 -> { p += 8; f(n, 0, null) }
                    2 -> { val len = varint().toInt(); require(len >= 0 && p + len <= end); f(n, 0, Reader(b, p, p + len)); p += len }
                    5 -> { p += 4; f(n, 0, null) }
                    else -> throw IllegalArgumentException("volcado no reconocido")
                }
            }
        }
        fun text() = String(b, p, end - p, Charsets.UTF_8)
    }

    fun parse(bytes: ByteArray): List<String> {
        var tid = 0L; var signal = ""; var abort = ""; var pageSize = 0L
        val causes = ArrayList<String>(); val threads = HashMap<Long, Pair<String, List<String>>>()
        Reader(bytes).fields { n, v, r ->
            when (n) {
                6 -> tid = v
                10 -> r?.let { signal = signal(it) }
                14 -> abort = r?.text().orEmpty()
                15 -> r?.fields { m, _, c -> if (m == 1 && c != null) causes += c.text() }
                16 -> r?.let { e -> var id = 0L; var t: Pair<String, List<String>>? = null; e.fields { m, x, c -> if (m == 1) id = x else if (m == 2 && c != null) t = thread(c) }; t?.let { threads[id] = it } }
                22 -> pageSize = v
            }
        }
        return buildList {
            if (signal.isNotEmpty()) add(signal)
            if (abort.isNotEmpty()) add("Mensaje: ${abort.take(400)}")
            causes.take(3).forEach { add("Causa indicada por Android: ${it.take(300)}") }
            if (pageSize > 0) add("Página de memoria: $pageSize bytes")
            threads[tid]?.let { (name, frames) -> add("Hilo: $name"); addAll(frames) }
        }
    }

    private fun signal(r: Reader): String {
        var num = 0L; var name = ""; var code = 0L; var codeName = ""; var has = false; var addr = 0L
        r.fields { n, v, c -> when (n) { 1 -> num = v; 2 -> name = c?.text().orEmpty(); 3 -> code = v; 4 -> codeName = c?.text().orEmpty(); 8 -> has = v != 0L; 9 -> addr = v } }
        return "Señal $num ($name), código $code ($codeName)" + if (has) ", dirección 0x${addr.toULong().toString(16)}" else ""
    }

    private fun thread(r: Reader): Pair<String, List<String>> {
        var name = ""; val frames = ArrayList<String>()
        r.fields { n, _, c ->
            if (n == 2) name = c?.text().orEmpty()
            else if (n == 4 && c != null && frames.size < 32) {
                var rel = 0L; var fn = ""; var off = 0L; var file = ""; var id = ""
                c.fields { m, v, x -> when (m) { 1 -> rel = v; 4 -> fn = x?.text().orEmpty(); 5 -> off = v; 6 -> file = x?.text().orEmpty(); 8 -> id = x?.text().orEmpty() } }
                frames += "#%02d pc %016x %s%s%s".format(frames.size, rel, file.substringAfterLast('/'), if (fn.isEmpty()) "" else " ($fn+$off)", if (id.isEmpty()) "" else " [$id]")
            }
        }
        return name to frames
    }
}
