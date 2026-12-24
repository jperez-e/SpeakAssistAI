package com.speakassist.ai.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.speakassist.ai.MainActivity
import com.speakassist.ai.R
import com.speakassist.ai.app
import com.speakassist.ai.models.ModelStatus
import com.speakassist.core.SessionState
import com.speakassist.engine.Journal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private fun Service.channel(id: String, name: String) {
    getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW))
}

private fun Service.base(channel: String, title: String, text: String): Notification.Builder = Notification.Builder(this, channel)
    .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
    .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

/** Mantiene la sesión visible y permite detener el micrófono desde la notificación. */
class SessionService : Service() {
    private var scope: CoroutineScope = MainScope()

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = app.session
        when (intent?.action) {
            ACTION_STOP -> { finish("notificación"); return START_NOT_STICKY }
            ACTION_PAUSE -> { controller.engine.value?.pause(); return START_NOT_STICKY }
            ACTION_RESUME -> { controller.engine.value?.resume(); return START_NOT_STICKY }
            ACTION_START -> Unit
            else -> { stopSelf(); return START_NOT_STICKY }
        }
        channel(CHANNEL, "Conversación activa")
        try {
            Journal.stage("Sesión: iniciar servicio con micrófono") { startForeground(ID, notification(SessionState.INITIALIZING), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
        } catch (e: Exception) {
            app.log.add("servicio de sesión", e)
            stopSelf()
            return START_NOT_STICKY
        }
        controller.onFinished = { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        controller.begin()
        scope.cancel(); scope = MainScope()
        scope.launch {
            controller.engine.flatMapLatest { it?.view ?: flowOf(null) }.map { it?.let { v -> v.state.collapse() to v.microphoneOpen } }.distinctUntilChanged().collect {
                if (it != null) getSystemService(NotificationManager::class.java).notify(ID, notification(it.first, it.second))
            }
        }
        return START_NOT_STICKY
    }

    /** La notificación no necesita cambiar varias veces por segundo. */
    private fun SessionState.collapse() = if (active) SessionState.LISTENING else this

    private fun notification(s: SessionState, mic: Boolean = false): Notification {
        val paused = s == SessionState.PAUSED || s == SessionState.RECOVERABLE_ERROR
        val b = base(CHANNEL, if (mic) "Micrófono activo" else s.label, if (mic) "SpeakAssist está escuchando. El audio no sale del teléfono." else "El micrófono está cerrado.")
        fun act(label: String, a: String) = b.addAction(Notification.Action.Builder(null, label, PendingIntent.getService(this, a.hashCode(), Intent(this, SessionService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)).build())
        if (paused) act("Reanudar", ACTION_RESUME) else if (s != SessionState.INITIALIZING) act("Pausar", ACTION_PAUSE)
        act("Finalizar", ACTION_STOP)
        return b.build()
    }

    private fun finish(reason: String) {
        app.session.end(reason)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Al cerrar la aplicación desde recientes, el micrófono se cierra también. */
    override fun onTaskRemoved(rootIntent: Intent?) = finish("aplicación cerrada")

    override fun onDestroy() {
        scope.cancel()
        app.session.onFinished = null
        if (app.session.running) app.session.end("servicio detenido")
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "session"; private const val ID = 1
        private const val ACTION_START = "start"; private const val ACTION_STOP = "stop"
        private const val ACTION_PAUSE = "pause"; private const val ACTION_RESUME = "resume"

        fun start(c: Context) { c.startForegroundService(Intent(c, SessionService::class.java).setAction(ACTION_START)) }
        fun stop(c: Context) {
            c.app.session.end()
            c.stopService(Intent(c, SessionService::class.java))
        }
    }
}

/** Permite que las descargas grandes continúen con la pantalla apagada. */
class DownloadService : Service() {
    private val scope = MainScope()
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "pause") { app.models.pauseAll(); return START_NOT_STICKY }
        channel("downloads", "Descarga de modelos")
        try {
            startForeground(2, build("Preparando…", 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) { app.log.add("servicio de descarga", e); stopSelf(); return START_NOT_STICKY }
        scope.launch {
            while (true) {
                val busy = app.models.status.value.values.filter { it is ModelStatus.Downloading || it is ModelStatus.Queued || it is ModelStatus.Verifying }
                if (busy.isEmpty()) break
                val d = busy.filterIsInstance<ModelStatus.Downloading>().firstOrNull()
                val n = if (d != null) build("${d.bytes / 1_000_000} de ${d.total / 1_000_000} MB", (d.bytes * 100 / d.total).toInt()) else build("Verificando…", 100)
                getSystemService(NotificationManager::class.java).notify(2, n)
                delay(1_000)
            }
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun build(text: String, pct: Int) = base("downloads", "Descargando modelos", text).setProgress(100, pct, false)
        .addAction(Notification.Action.Builder(null, "Pausar", PendingIntent.getService(this, 9, Intent(this, DownloadService::class.java).setAction("pause"), PendingIntent.FLAG_IMMUTABLE)).build()).build()

    override fun onTimeout(startId: Int, fgsType: Int) { app.models.pauseAll(); stopSelf() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
