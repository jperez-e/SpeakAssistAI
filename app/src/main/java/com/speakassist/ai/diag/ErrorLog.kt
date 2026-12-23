package com.speakassist.ai.diag

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import com.speakassist.core.Redactor
import java.io.File
import java.time.Instant

/** Registro local de errores, acotado y sin contenido de conversaciones. */
class ErrorLog(private val context: Context) {
    private val file = File(context.noBackupFilesDir, "errors.log")

    @Synchronized
    fun add(component: String, e: Throwable) {
        val chain = generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.take(4).joinToString("\n  causa: ") { t ->
            "${t.javaClass.name}: ${Redactor.redact(t.message.orEmpty()).take(300)}\n" + t.stackTrace.take(12).joinToString("\n") { "    en $it" }
        }
        write("${Instant.now()} [$component] $chain")
    }

    @Synchronized
    private fun write(line: String) {
        runCatching {
            if (file.length() > MAX) file.writeText(file.readText().takeLast(MAX / 2))
            file.appendText(line + "\n")
        }
    }

    fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> add("cierre inesperado (${t.name})", e); previous?.uncaughtException(t, e) }
    }

    fun text(): String = buildString {
        append("SpeakAssist AI — registro de errores (sin audio ni transcripciones)\n\n== Errores ==\n")
        append(if (file.exists()) file.readText() else "Sin errores registrados.\n")
        append("\n== Últimos cierres del proceso según Android ==\n")
        val exits = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
        if (exits.isEmpty()) append("Ninguno.\n")
        exits.forEach { append("${Instant.ofEpochMilli(it.timestamp)} ${reason(it.reason)} · importancia ${it.importance} · PSS ${it.pss / 1024} MB · ${Redactor.redact(it.description.orEmpty()).take(200)}\n") }
    }

    fun clear() { file.delete() }

    private fun reason(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "Excepción"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Fallo nativo"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Memoria insuficiente"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Uso excesivo de recursos"
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "Cerrado por el usuario"
        else -> "Motivo $r"
    }

    private companion object { const val MAX = 200_000 }
}
