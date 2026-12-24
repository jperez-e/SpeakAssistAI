package com.speakassist.ai

import com.speakassist.ai.diag.Tombstone
import com.speakassist.engine.BlockedVariants
import com.speakassist.engine.CpuVariant
import com.speakassist.engine.Journal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class CrashDiagnosticsTest {
    @Test fun `el diario identifica la etapa mas interna sin terminar`() {
        val e = Journal.parse(listOf(
            "1|10|ia|0.1.1|INICIO|1|Cargar bibliotecas", "2|10|ia|0.1.1|FIN|1|Cargar bibliotecas",
            "3|10|ia|0.1.1|INICIO|2|Exterior", "4|10|ia|0.1.1|INICIO|3|Cargar Whisper", "5|11|app|0.1.1|INICIO|3|Otra", "línea truncada|",
        ))
        assertEquals(listOf("Exterior", "Cargar Whisper"), Journal.unfinished(e, 10).map { it.stage })
        assertEquals(listOf("Otra"), Journal.unfinished(e, 11).map { it.stage })
    }

    @Test fun `una etapa que termino con error no cuenta como cierre`() {
        assertTrue(Journal.unfinished(Journal.parse(listOf("1|10|ia|v|INICIO|1|A", "2|10|ia|v|ERROR|1|A: X")), 10).isEmpty())
    }

    /** HWCAP reales de un Cortex-A710 (SVE2, i8mm, bf16), la CPU emulada más parecida al Cortex-A725. */
    private val cap = 0xeffffffbL; private val cap2 = 0x673ffL

    @Test fun `la CPU del telefono usa i8mm y nunca SVE`() {
        assertEquals(CpuVariant.I8MM, CpuVariant.choose(cap, cap2, emptySet()))
        assertTrue(CpuVariant.entries.none { "armv9" in it.file })
        assertEquals(CpuVariant.BASE, CpuVariant.choose(0xff, 0, emptySet()))
    }

    @Test fun `tras cada cierre se elige una variante mas conservadora`() {
        val dir = Files.createTempDirectory("v").toFile()
        val b = BlockedVariants(dir, "2")
        val seen = List(5) { CpuVariant.choose(cap, cap2, b.read()).also { b.add(it.file) } }
        assertEquals(listOf(CpuVariant.I8MM, CpuVariant.FP16_DOTPROD, CpuVariant.DOTPROD_ONLY, CpuVariant.BASE, CpuVariant.BASE), seen)
        assertEquals("otra versión empieza de cero", emptySet<String>(), BlockedVariants(dir, "3").read())
        dir.deleteRecursively()
    }

    @Test fun `del volcado solo se conserva lo que identifica el fallo`() {
        fun varint(v: Long) = ByteArrayOutputStream().apply { var x = v; while (x and 127L.inv() != 0L) { write((x and 127 or 128).toInt()); x = x ushr 7 }; write(x.toInt()) }.toByteArray()
        fun n(f: Int, v: Long) = varint((f shl 3).toLong()) + varint(v)
        fun m(f: Int, b: ByteArray) = varint((f shl 3 or 2).toLong()) + varint(b.size.toLong()) + b
        fun s(f: Int, t: String) = m(f, t.toByteArray())
        val frame = n(1, 0x1234) + s(4, "ggml_vec_dot") + n(5, 8) + s(6, "/data/app/x/libggml.so") + s(8, "abc")
        val thread = n(1, 77) + s(2, "llama") + m(4, frame) + m(5, s(1, "SECRETO en memoria"))
        val lines = Tombstone.parse(n(6, 77) + m(10, n(1, 4) + s(2, "SIGILL") + n(3, 1) + s(4, "ILL_ILLOPC") + n(8, 1) + n(9, 0x10)) + m(16, n(1, 77) + m(2, thread)) + m(18, s(1, "SECRETO en logcat")))
        assertEquals("Señal 4 (SIGILL), código 1 (ILL_ILLOPC), dirección 0x10", lines[0])
        assertTrue(lines.toString(), lines.any { "libggml.so (ggml_vec_dot+8) [abc]" in it })
        assertFalse(lines.any { "SECRETO" in it })
    }
}
