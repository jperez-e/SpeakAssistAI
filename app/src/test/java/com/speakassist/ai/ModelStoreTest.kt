package com.speakassist.ai

import com.speakassist.ai.models.ModelStatus
import com.speakassist.ai.models.ModelStore
import com.speakassist.core.ModelKind
import com.speakassist.core.ModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

class ModelStoreTest {
    private lateinit var dir: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val data = ByteArray(700_000) { (it * 7 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private val m = ModelSpec("m", ModelKind.SPEECH, "M", "", "1", "m.bin", "https://x/m.bin", data.size.toLong(), sha, 1, "MIT", "", "")
    private val offsets = ArrayList<Long>()

    @Before fun setUp() { dir = Files.createTempDirectory("models").toFile() }
    @After fun tearDown() { scope.cancel(); dir.deleteRecursively() }

    private fun store(space: Long = Long.MAX_VALUE, open: (Long) -> ModelStore.Remote) =
        ModelStore(dir, scope, listOf(m), { space }, { _, o -> offsets += o; open(o) })

    private fun serve(o: Long, bytes: ByteArray = data, resume: Boolean = true) =
        ModelStore.Remote(resume && o > 0, (if (resume) bytes.copyOfRange(o.toInt(), bytes.size) else bytes).inputStream()) {}

    private fun ModelStore.await(ok: (ModelStatus) -> Boolean) = runBlocking { withTimeout(20_000) { status.first { ok(it.getValue("m")) }.getValue("m") } }

    @Test fun `descarga, verifica e instala`() {
        val s = store { serve(it) }
        s.download(m); s.await { it is ModelStatus.Installed }
        assertTrue(s.isInstalled(m)); assertArrayEquals(data, s.file(m).readBytes())
    }

    @Test fun `reanuda desde el último byte tras un corte`() {
        var first = true
        val s = store { o ->
            if (first) {
                first = false
                val half = data.copyOf(300_000).inputStream()
                ModelStore.Remote(false, object : InputStream() {
                    override fun read(): Int = throw UnsupportedOperationException()
                    override fun read(b: ByteArray, off: Int, len: Int): Int = half.read(b, off, len).also { if (it < 0) throw IOException("corte") }
                }) {}
            } else serve(o)
        }
        s.download(m); s.await { it is ModelStatus.Installed }
        assertEquals(listOf(0L, 300_000L), offsets)
    }

    @Test fun `empieza de cero si el servidor no admite reanudar`() {
        File(dir, "m.bin.part").writeBytes(ByteArray(1_000))
        val s = store { serve(it, resume = false) }
        s.download(m); s.await { it is ModelStatus.Installed }
        assertArrayEquals(data, s.file(m).readBytes())
    }

    @Test fun `rechaza y borra un archivo manipulado`() {
        val s = store { serve(it, data.copyOf().also { d -> d[5] = 99 }) }
        s.download(m)
        assertTrue("SHA-256" in (s.await { it is ModelStatus.Failed } as ModelStatus.Failed).message)
        assertFalse(s.isInstalled(m)); assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun `avisa si no hay espacio sin abrir la conexión`() {
        val s = store(space = 1_000) { serve(it) }
        s.download(m)
        assertTrue("Espacio insuficiente" in (s.await { it is ModelStatus.Failed } as ModelStatus.Failed).message)
        assertTrue(offsets.isEmpty())
    }

    @Test fun `detecta un modelo instalado que se dañó después`() = runBlocking {
        File(dir, "m.bin").writeBytes(data.copyOf().also { it[100] = 1; it[101] = 2 })
        val s = store { serve(it) }
        assertTrue(s.isInstalled(m)); assertFalse(s.verify(m)); assertTrue(s.status.value["m"] is ModelStatus.Failed)
    }

    @Test fun `un archivo truncado no cuenta como instalado`() {
        File(dir, "m.bin").writeBytes(ByteArray(10))
        val s = store { serve(it) }
        assertFalse(s.isInstalled(m)); assertTrue(s.status.value["m"] is ModelStatus.Failed)
    }
}
