package com.speakassist.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import android.os.SharedMemory
import android.system.OsConstants
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** El proceso de IA murió. La aplicación sigue viva y puede volver a intentarlo. */
class EngineCrash(message: String) : Exception(message)

/** Acceso de la aplicación al proceso ":engine". Lo arranca con la primera petición y detecta su muerte. */
object EngineClient {
    private class Link(val context: Context) : ServiceConnection {
        @Volatile var api: INativeEngine? = null
        @Volatile var pid = 0
        @Volatile var closing = false
        val ready = CountDownLatch(1)
        val gone = CountDownLatch(1)

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (api != null) return
            runCatching {
                service.linkToDeath({ lost(this) }, 0)
                val a = INativeEngine.Stub.asInterface(service)
                pid = a.pid(); api = a
            }
            ready.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName) = lost(this)
        override fun onBindingDied(name: ComponentName) = lost(this)
        override fun onNullBinding(name: ComponentName) = ready.countDown()
    }

    private val callbacks = Executors.newSingleThreadExecutor { Thread(it, "motor-callbacks").apply { isDaemon = true } }
    private val deaths = Executors.newSingleThreadExecutor { Thread(it, "motor-muerte").apply { isDaemon = true } }
    @Volatile private var link: Link? = null
    @Volatile var lastInfo: String? = null
        private set

    /** Aumenta cada vez que el proceso se pierde: los motores cargados antes ya no existen. */
    @Volatile var generation = 0
        private set

    /** Se llama una vez por muerte inesperada, fuera del hilo principal. */
    @Volatile var onCrash: ((pid: Int) -> Unit)? = null
    /** Describe la muerte del proceso indicado (última etapa y señal). */
    @Volatile var explain: (pid: Int) -> String = { "El proceso de IA se cerró inesperadamente." }

    /** Identificador del proceso de IA; 0 si no está en marcha. */
    val pid get() = link?.takeIf { it.api != null }?.pid ?: 0

    private fun lost(l: Link) {
        synchronized(l) { if (l.gone.count == 0L) return; l.gone.countDown() }
        l.ready.countDown()
        if (link === l) link = null
        generation++
        runCatching { l.context.unbindService(l) }
        if (!l.closing && l.pid != 0) deaths.execute { onCrash?.invoke(l.pid) }
    }

    @Synchronized
    private fun connect(context: Context): Link {
        link?.takeIf { it.api != null }?.let { return it }
        repeat(2) {
            val l = Link(context.applicationContext)
            Journal.stage("Iniciar el proceso de IA") {
                val ok = l.context.bindService(Intent(l.context, EngineService::class.java), Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT, callbacks, l)
                if (!ok) { runCatching { l.context.unbindService(l) }; throw EngineCrash("Android no permitió iniciar el proceso de IA.") }
                l.ready.await(20, TimeUnit.SECONDS)
            }
            if (l.api != null) { link = l; if (l.gone.count == 0L) link = null else return l }
            else { l.closing = true; lost(l) }
        }
        throw EngineCrash("El proceso de IA no respondió.")
    }

    private fun <T> call(l: Link, block: (INativeEngine) -> T): T = try {
        block(l.api!!)
    } catch (e: DeadObjectException) {
        lost(l); throw EngineCrash(explain(l.pid))
    } catch (e: RemoteException) {
        throw EngineCrash("Fallo de comunicación con el proceso de IA: ${e.javaClass.simpleName}")
    }

    private fun <T> loaded(block: (INativeEngine) -> T): T = call(link ?: throw EngineCrash("El proceso de IA se cerró; hay que volver a cargar los modelos."), block)

    fun info(context: Context): String = call(connect(context)) { it.init() }.also { lastInfo = it }

    /** Memoria del proceso de IA; 0 si no está en marcha. */
    fun pssMb(): Int = link?.let { l -> runCatching { (l.api!!.pssKb() / 1024).toInt() }.getOrNull() } ?: 0

    /** Cierra el proceso y espera a que termine: la siguiente prueba parte de cero. */
    @Synchronized
    fun shutdown() {
        val l = link ?: return
        l.closing = true
        runCatching { l.api?.quit() }
        runCatching { l.context.unbindService(l) }
        l.gone.await(3, TimeUnit.SECONDS)
        lost(l)
    }

    internal fun vadLoad(c: Context, path: String) = call(connect(c)) { it.vadLoad(path) }
    internal fun vadReset(h: Long) = loaded { it.vadReset(h) }
    internal fun vadProcess(h: Long, pcm: FloatArray) = loaded { it.vadProcess(h, pcm) }
    internal fun asrLoad(c: Context, path: String) = call(connect(c)) { it.asrLoad(path) }
    internal fun asrTranscribe(h: Long, pcm: FloatArray, lang: String, threads: Int, audioCtx: Int, prompt: String, maxTokens: Int): ByteArray? =
        // Memoria compartida: Binder no admite más de 1 MB por llamada. No toca el almacenamiento.
        SharedMemory.create("audio", pcm.size * 4).use { m ->
            val b = m.mapReadWrite()
            try { b.order(ByteOrder.nativeOrder()).asFloatBuffer().put(pcm) } finally { SharedMemory.unmap(b) }
            m.setProtect(OsConstants.PROT_READ)
            loaded { it.asrTranscribe(h, m, pcm.size, lang, threads, audioCtx, prompt, maxTokens) }
        }
    internal fun llmLoad(c: Context, path: String, nCtx: Int, threads: Int, batch: Int) = call(connect(c)) { it.llmLoad(path, nCtx, threads, batch) }
    internal fun llmThreads(h: Long, t: Int, b: Int) = loaded { it.llmThreads(h, t, b) }
    internal fun llmGenerate(h: Long, segs: Array<String>, trusted: BooleanArray, nPrefix: Int, grammar: String, maxTokens: Int, temp: Float, seed: Int, sink: (ByteArray) -> Unit): DoubleArray? =
        loaded { it.llmGenerate(h, segs, trusted, nPrefix, grammar, maxTokens, temp, seed, object : IPieces.Stub() { override fun onPiece(piece: ByteArray) = sink(piece) }) }

    /** No fallan si el proceso ya murió: no queda nada que cancelar ni liberar. */
    internal fun cancel(h: Long, v: Boolean) { link?.let { l -> runCatching { l.api?.cancel(h, v) } } }
    internal fun free(h: Long) { link?.let { l -> runCatching { l.api?.free(h) } } }
}
