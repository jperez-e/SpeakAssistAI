package com.speakassist.ai.models

import com.speakassist.core.ModelCatalog
import com.speakassist.core.ModelSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed interface ModelStatus {
    /** Texto estable para el informe exportado. */
    val label: String get() = when (this) {
        NotInstalled -> "No instalado"; is Paused -> "Descarga en pausa"; Queued -> "En cola"; is Downloading -> "Descargando"
        is Verifying -> "Verificando"; Installed -> "Instalado"; is Failed -> "Error"
    }

    data object NotInstalled : ModelStatus
    data class Paused(val bytes: Long) : ModelStatus
    data object Queued : ModelStatus
    data class Downloading(val bytes: Long, val total: Long, val bytesPerSecond: Long) : ModelStatus
    data class Verifying(val progress: Float) : ModelStatus
    data object Installed : ModelStatus
    data class Failed(val message: String, val bytes: Long) : ModelStatus
}

/**
 * Descarga con reanudación, verificación SHA-256 e instalación atómica. Un archivo solo recibe su nombre definitivo
 * tras comprobar su hash; [source] permite probar la lógica sin red.
 */
class ModelStore(
    private val dir: File,
    private val scope: CoroutineScope,
    private val catalog: List<ModelSpec> = ModelCatalog.all,
    private val freeSpace: (File) -> Long = { it.usableSpace },
    private val source: (url: String, offset: Long) -> Remote = ::httpOpen,
    private val onActive: (Boolean) -> Unit = {},
    private val onError: (String, Throwable) -> Unit = { _, _ -> },
) {
    /** [resumed] = el servidor aceptó continuar desde el desplazamiento pedido. */
    class Remote(val resumed: Boolean, val stream: java.io.InputStream, val close: () -> Unit)

    private val jobs = HashMap<String, Job>()
    private val oneAtATime = Mutex()
    private val _status = MutableStateFlow<Map<String, ModelStatus>>(emptyMap())
    val status: StateFlow<Map<String, ModelStatus>> = _status

    init { dir.mkdirs(); refresh() }

    fun file(m: ModelSpec) = File(dir, m.fileName)
    private fun part(m: ModelSpec) = File(dir, m.fileName + ".part")

    fun isInstalled(m: ModelSpec): Boolean = file(m).let { it.exists() && it.length() == m.sizeBytes }

    fun refresh() = _status.update { old ->
        catalog.associate { m ->
            m.id to when {
                synchronized(jobs) { jobs[m.id]?.isActive } == true -> old[m.id] ?: ModelStatus.Queued
                isInstalled(m) -> ModelStatus.Installed
                file(m).exists() -> ModelStatus.Failed("El archivo está incompleto o dañado. Vuelve a descargarlo.", 0)
                part(m).exists() -> ModelStatus.Paused(part(m).length())
                else -> ModelStatus.NotInstalled
            }
        }
    }

    private fun set(m: ModelSpec, s: ModelStatus) = _status.update { it + (m.id to s) }

    fun download(m: ModelSpec) {
        synchronized(jobs) {
            if (jobs[m.id]?.isActive == true) return
            set(m, ModelStatus.Queued)
            onActive(true)
            jobs[m.id] = scope.launch(Dispatchers.IO) {
                try {
                    oneAtATime.withLock { fetch(m) }
                    set(m, ModelStatus.Installed)
                } catch (e: CancellationException) {
                    set(m, if (part(m).exists()) ModelStatus.Paused(part(m).length()) else ModelStatus.NotInstalled)
                    throw e
                } catch (e: Exception) {
                    onError("descarga de ${m.id}", e)
                    set(m, ModelStatus.Failed(e.message ?: "Falló la descarga", part(m).length()))
                } finally {
                    val more = synchronized(jobs) { jobs.remove(m.id); jobs.isNotEmpty() }
                    onActive(more)
                }
            }
        }
    }

    fun pause(m: ModelSpec) { synchronized(jobs) { jobs[m.id] }?.cancel() }
    fun pauseAll() { synchronized(jobs) { jobs.values.toList() }.forEach { it.cancel() } }

    fun delete(m: ModelSpec) {
        val job = synchronized(jobs) { jobs[m.id] }
        scope.launch(Dispatchers.IO) {
            job?.cancel(); job?.join()
            file(m).delete(); part(m).delete()
            refresh()
        }
    }

    /** Recalcula el hash de un modelo instalado. Si no coincide lo marca como dañado. */
    suspend fun verify(m: ModelSpec): Boolean = withContext(Dispatchers.IO) {
        if (!file(m).exists()) return@withContext false
        val ok = try {
            sha256(file(m)) { set(m, ModelStatus.Verifying(it)) } == m.sha256
        } catch (e: CancellationException) { refresh(); throw e }
        set(m, if (ok) ModelStatus.Installed else ModelStatus.Failed("El archivo está dañado: su huella no coincide. Vuelve a descargarlo.", 0))
        ok
    }

    private suspend fun fetch(m: ModelSpec) {
        val part = part(m)
        if (part.length() > m.sizeBytes) part.delete()
        val missing = m.sizeBytes - part.length()
        if (freeSpace(dir) < missing + RESERVE)
            throw IOException("Espacio insuficiente: se necesitan ${(missing + RESERVE) / 1_000_000} MB libres.")
        var attempt = 0
        while (part.length() < m.sizeBytes) {
            val before = part.length()
            try {
                transfer(m, part)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // Los reintentos solo se agotan si no hay ningún avance.
                attempt = if (part.length() > before) 1 else attempt + 1
                if (attempt >= 4) throw IOException("Se perdió la conexión. Toca Reanudar para continuar.", e)
                delay(1_000L shl attempt)
            }
        }
        set(m, ModelStatus.Verifying(0f))
        if (sha256(part) { set(m, ModelStatus.Verifying(it)) } != m.sha256) {
            part.delete()
            throw SecurityException("La huella SHA-256 no coincide; el archivo se descartó.")
        }
        file(m).delete()
        if (!part.renameTo(file(m))) throw IOException("No se pudo guardar el modelo")
    }

    private suspend fun transfer(m: ModelSpec, part: File) {
        val offset = part.length()
        val remote = source(m.url, offset)
        try {
            val append = offset > 0 && remote.resumed
            FileOutputStream(part, append).use { out ->
                var done = if (append) offset else 0L
                val buf = ByteArray(1 shl 17)
                var mark = System.nanoTime(); var markBytes = done; var speed = 0L
                set(m, ModelStatus.Downloading(done, m.sizeBytes, 0))
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = remote.stream.read(buf)
                    if (n < 0) break
                    if (done + n > m.sizeBytes) throw SecurityException("El servidor envió un archivo de tamaño inesperado")
                    out.write(buf, 0, n); done += n
                    val dt = System.nanoTime() - mark
                    if (dt > 500_000_000) {
                        speed = (done - markBytes) * 1_000_000_000 / dt
                        mark = System.nanoTime(); markBytes = done
                        set(m, ModelStatus.Downloading(done, m.sizeBytes, speed))
                    }
                }
                if (done < m.sizeBytes) throw IOException("Conexión interrumpida")
            }
        } finally { remote.close() }
    }

    companion object {
        private const val RESERVE = 300_000_000L

        private fun httpOpen(url: String, offset: Long): Remote {
            var u = URL(url)
            repeat(6) {
                if (u.protocol != "https") throw IOException("Se rechazó una descarga sin cifrar")
                val c = u.openConnection() as HttpURLConnection
                c.connectTimeout = 20_000; c.readTimeout = 30_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "Android-model-downloader")
                c.setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
                when (val code = c.responseCode) {
                    200, 206 -> return Remote(code == 206, c.inputStream) { c.disconnect() }
                    301, 302, 303, 307, 308 -> { u = URL(u, c.getHeaderField("Location") ?: throw IOException("Redirección no válida")); c.disconnect() }
                    else -> { c.disconnect(); throw IOException("El servidor respondió $code") }
                }
            }
            throw IOException("Demasiadas redirecciones")
        }

        suspend fun sha256(f: File, progress: (Float) -> Unit = {}): String {
            val md = MessageDigest.getInstance("SHA-256")
            val total = f.length().coerceAtLeast(1)
            f.inputStream().use { i ->
                val buf = ByteArray(1 shl 20)
                var done = 0L; var tick = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = i.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n); done += n
                    if (++tick % 32 == 0) progress(done.toFloat() / total)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
