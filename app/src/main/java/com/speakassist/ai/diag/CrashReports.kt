package com.speakassist.ai.diag

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Process
import com.speakassist.core.Redactor
import com.speakassist.engine.EngineService
import com.speakassist.engine.Journal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant

@Serializable
data class CrashReport(
    val at: Long, val pid: Int, val process: String, val version: String, val reason: String, val status: Int = 0, val importance: Int = 0, val pssMb: Int = 0, val description: String = "",
    /** Etapas empezadas y sin terminar, de la más externa a la más interna. */
    val unfinished: List<String> = emptyList(), val history: List<String> = emptyList(), val trace: List<String> = emptyList(),
    val fromAndroid: Boolean = true, val seen: Boolean = false,
) {
    val stage get() = unfinished.lastOrNull()
}

/** Reconstruye qué ocurrió en los cierres inesperados: diario de etapas + señal propia + historial de Android. */
class CrashReports(private val context: Context) {
    private val dir = context.noBackupFilesDir
    private val file = File(dir, "cierres.json")
    private val signalFile = File(dir, EngineService.CRASH_FILE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val state = MutableStateFlow(runCatching { json.decodeFromString<List<CrashReport>>(file.readText()) }.getOrDefault(emptyList()))

    @Synchronized
    private fun set(l: List<CrashReport>) {
        if (l == state.value) return
        state.value = l.sortedByDescending { it.at }.take(20)
        runCatching { val t = File(dir, "cierres.tmp"); t.writeText(json.encodeToString(state.value)); t.renameTo(file) }
    }

    fun markSeen() = set(state.value.map { it.copy(seen = true) })

    fun clear() { set(emptyList()); file.delete(); signalFile.delete(); Journal.clear(dir) }

    /** Incorpora los cierres que aún no se conocían. Puede llamarse tantas veces como haga falta. */
    @Synchronized
    fun collect() {
        val entries = Journal.read(dir)
        val updatedAt = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0)
        val known = state.value.toMutableList()
        val exits = runCatching { context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 20) }.getOrDefault(emptyList())
        for (x in exits) {
            if (known.any { it.fromAndroid && it.pid == x.pid && it.at == x.timestamp }) continue
            // Los identificadores de proceso se reutilizan: solo cuenta lo anotado en la vida de ese proceso.
            val own = entries.filter { it.pid == x.pid && it.at <= x.timestamp + 2_000 }
            val open = Journal.unfinished(own, x.pid)
            if (!abnormal(x, open.isNotEmpty())) continue
            val previous = known.firstOrNull { !it.fromAndroid && it.pid == x.pid && kotlin.math.abs(it.at - x.timestamp) < 60_000 }
            if (previous != null) known.remove(previous)
            known += CrashReport(
                x.timestamp, x.pid, x.processName.substringAfter(':', "app").let { if (it == "engine") "ia" else it },
                own.lastOrNull()?.version ?: if (x.timestamp < updatedAt) "anterior a la actualización" else "desconocida",
                reason(x.reason), x.status, x.importance, (x.pss / 1024).toInt(), Redactor.redact(x.description.orEmpty()).take(300),
                open.map { it.stage }, own.takeLast(12).map(::line), trace(x).ifEmpty { signalOf(x.pid) }, true, previous?.seen ?: false,
            )
        }
        set(known)
    }

    /** Muerte del proceso de IA con la aplicación viva. Android puede tardar en publicar sus datos: el informe se completa después. */
    @Synchronized
    fun engineDied(pid: Int): CrashReport {
        state.value.firstOrNull { it.pid == pid && System.currentTimeMillis() - it.at < 60_000 }?.let { return it }
        val entries = Journal.read(dir).filter { it.pid == pid }
        val r = CrashReport(
            System.currentTimeMillis(), pid, "ia", entries.lastOrNull()?.version.orEmpty(), "Cierre del proceso de IA",
            unfinished = Journal.unfinished(entries, pid).map { it.stage }, history = entries.takeLast(12).map(::line), trace = signalOf(pid), fromAndroid = false,
        )
        set(state.value + r)
        return r
    }

    /** Variante de CPU que usaba un proceso, según su diario. */
    fun variantOf(pid: Int): String? = Journal.read(dir).lastOrNull { it.pid == pid && it.stage.startsWith(EngineService.VARIANT_STAGE) }?.stage?.removePrefix(EngineService.VARIANT_STAGE)?.substringBefore(' ')

    fun hadSignal(pid: Int) = signalOf(pid).isNotEmpty() || state.value.any { it.pid == pid && it.reason == NATIVE }

    /** Líneas escritas por el manejador nativo: "! mensaje" y "# pid señal código dirección pc lr", en hexadecimal, y los mapas afectados. */
    private fun signalOf(pid: Int): List<String> = runCatching {
        if (signalFile.length() > 200_000) signalFile.delete()
        val lines = signalFile.readLines()
        val i = lines.indexOfLast { it.startsWith("# ${pid.toString(16)} ") }
        if (i < 0) return emptyList()
        val f = lines[i].split(' ').drop(1)
        val sig = f[1].toInt(16)
        buildList {
            add("Señal $sig (${NAMES[sig] ?: "?"}), código ${f[2].toLong(16).toInt()}, dirección 0x${f[3]}, pc 0x${f[4]}, lr 0x${f[5]}")
            if (i > 0 && lines[i - 1].startsWith("! ")) add("Mensaje: ${lines[i - 1].drop(2)}")
            lines.drop(i + 1).takeWhile { !it.startsWith("#") && !it.startsWith("!") }.take(4).forEach { m -> add("Mapa: ${m.substringBefore(' ')} ${m.split(Regex("\\s+")).getOrElse(2) { "" }} ${m.substringAfterLast('/')}") }
        }
    }.getOrDefault(emptyList())

    private fun trace(x: ApplicationExitInfo): List<String> = runCatching {
        when (x.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> x.traceInputStream?.use { Tombstone.parse(it.readBytes()) }.orEmpty()
            // De un bloqueo solo interesa qué hacía el hilo principal.
            ApplicationExitInfo.REASON_ANR -> x.traceInputStream?.use { it.readBytes().decodeToString() }?.lines().orEmpty().dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }.filter { it.trimStart().startsWith("at ") || it.startsWith("\"main\"") || "native:" in it }.take(30)
            else -> emptyList()
        }
    }.getOrElse { listOf("No se pudo leer el volcado: ${it.javaClass.simpleName}") }

    private fun abnormal(x: ApplicationExitInfo, unfinished: Boolean): Boolean = when (x.reason) {
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> true
        // Android cierra procesos en segundo plano con normalidad: solo es un fallo si se estaban usando.
        ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_OTHER ->
            unfinished || x.importance < ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
        else -> false
    }

    fun text(): String = buildString {
        append("== Cierres inesperados ==\n")
        if (state.value.isEmpty()) append("Ninguno.\n")
        state.value.forEach { append(describe(it)).append('\n') }
        append("\n== Últimas etapas registradas ==\n")
        Journal.read(dir).takeLast(60).forEach { append(line(it)).append('\n') }
    }

    companion object {
        const val NATIVE = "Fallo nativo"
        private val NAMES = mapOf(4 to "SIGILL", 5 to "SIGTRAP", 6 to "SIGABRT", 7 to "SIGBUS", 8 to "SIGFPE", 11 to "SIGSEGV", 31 to "SIGSYS")

        private fun line(e: Journal.Entry) = "${Instant.ofEpochMilli(e.at)} [${e.process} ${e.pid} v${e.version}] ${e.mark} ${e.stage}"

        fun describe(r: CrashReport) = buildString {
            append("${Instant.ofEpochMilli(r.at)} · proceso ${r.process} (${r.pid}) · versión ${r.version}\n")
            append("  Motivo: ${r.reason}, estado ${r.status}, importancia ${r.importance}, PSS ${r.pssMb} MB${if (r.fromAndroid) "" else " (Android aún no publicó sus datos)"}\n")
            if (r.description.isNotEmpty()) append("  Descripción de Android: ${r.description}\n")
            append("  Etapa sin terminar: ${r.unfinished.joinToString(" > ").ifEmpty { "ninguna registrada" }}\n")
            r.trace.forEach { append("  $it\n") }
            if (r.history.isNotEmpty()) { append("  Etapas previas:\n"); r.history.forEach { append("    $it\n") } }
        }

        fun reason(r: Int) = when (r) {
            ApplicationExitInfo.REASON_CRASH -> "Excepción"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> NATIVE
            ApplicationExitInfo.REASON_ANR -> "La aplicación dejó de responder"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Memoria insuficiente"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Uso excesivo de recursos"
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "Cerrado por el usuario"
            ApplicationExitInfo.REASON_EXIT_SELF -> "Salida voluntaria"
            ApplicationExitInfo.REASON_SIGNALED -> "Terminado por una señal del sistema"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Fallo al iniciar el proceso"
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "Murió un proceso del que dependía"
            ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "Actualización de la aplicación"
            ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "Cambio de estado del paquete"
            ApplicationExitInfo.REASON_FREEZER -> "Cerrado mientras estaba congelado"
            else -> "Motivo $r"
        }
    }
}
