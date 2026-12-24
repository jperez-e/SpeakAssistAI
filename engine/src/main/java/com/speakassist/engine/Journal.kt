package com.speakassist.engine

import android.content.Context
import android.os.Process
import java.io.File
import java.io.FileOutputStream

/**
 * Diario de etapas que sobrevive a la muerte del proceso: cada etapa se escribe ANTES de ejecutarse y se marca al terminar.
 * Una etapa sin cierre señala exactamente qué se estaba haciendo. Nunca contiene audio, textos ni nombres de dispositivos.
 */
object Journal {
    data class Entry(val at: Long, val pid: Int, val process: String, val version: String, val mark: String, val id: Long, val stage: String)

    @Volatile private var file: File? = null
    private var process = ""
    private var version = ""
    private var next = 0L

    fun files(dir: File) = listOf(File(dir, "etapas-app.log"), File(dir, "etapas-ia.log"))

    @Synchronized
    fun open(context: Context, engine: Boolean) {
        if (file != null) return
        val f = files(context.noBackupFilesDir)[if (engine) 1 else 0]
        process = if (engine) "ia" else "app"
        version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
        runCatching { if (f.length() > MAX) f.writeText(f.readLines().takeLast(400).joinToString("\n", postfix = "\n")) }
        file = f
    }

    /** [durable] fuerza la escritura al almacenamiento. Sin ella ya resiste la muerte del proceso, aunque no un apagón. */
    @Synchronized
    private fun write(mark: String, id: Long, stage: String, durable: Boolean) {
        val f = file ?: return
        runCatching {
            FileOutputStream(f, true).use { o ->
                o.write("${System.currentTimeMillis()}|${Process.myPid()}|$process|$version|$mark|$id|${stage.replace('|', '/').replace('\n', ' ').take(300)}\n".toByteArray())
                if (durable) o.fd.sync()
            }
        }
    }

    @Synchronized private fun id() = ++next

    fun begin(stage: String, durable: Boolean = true): Long = id().also { write(BEGIN, it, stage, durable) }
    fun end(id: Long, stage: String) = write(OK, id, stage, false)
    fun fail(id: Long, stage: String, e: Throwable) = write(FAIL, id, "$stage: ${e.javaClass.simpleName}", false)
    fun note(text: String) = write(NOTE, id(), text, true)

    inline fun <T> stage(name: String, durable: Boolean = true, block: () -> T): T {
        val id = begin(name, durable)
        val r = try { block() } catch (e: Throwable) { fail(id, name, e); throw e }
        end(id, name)
        return r
    }

    fun parse(lines: List<String>): List<Entry> = lines.mapNotNull { l ->
        val p = l.split('|', limit = 7)
        if (p.size < 7) null else runCatching { Entry(p[0].toLong(), p[1].toInt(), p[2], p[3], p[4], p[5].toLong(), p[6]) }.getOrNull()
    }

    fun read(dir: File): List<Entry> = files(dir).flatMap { f -> runCatching { parse(f.readLines()) }.getOrDefault(emptyList()) }.sortedBy { it.at }

    /** Etapas empezadas y no terminadas por ese proceso, de la más externa a la más interna. */
    fun unfinished(entries: List<Entry>, pid: Int): List<Entry> {
        val own = entries.filter { it.pid == pid }
        val closed = own.filter { it.mark == OK || it.mark == FAIL }.map { it.process to it.id }.toSet()
        return own.filter { it.mark == BEGIN && (it.process to it.id) !in closed }
    }

    fun clear(dir: File) = files(dir).forEach { it.delete() }

    const val BEGIN = "INICIO"; const val OK = "FIN"; const val FAIL = "ERROR"; const val NOTE = "NOTA"
    private const val MAX = 200_000
}
