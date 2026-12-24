package com.speakassist.ai.diag

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import com.speakassist.ai.session.Cpu
import java.io.File

data class Vitals(val pssMb: Int, val availMb: Int, val totalMb: Int, val batteryPct: Int, val batteryTempC: Float?, val charging: Boolean, val thermal: Int, val headroom: Float?)

class DeviceProbe(private val context: Context) {
    fun vitals(): Vitals {
        val mem = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val b: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val power = context.getSystemService(PowerManager::class.java)
        return Vitals(
            (Debug.getPss() / 1024).toInt(), (mem.availMem / 1_048_576).toInt(), (mem.totalMem / 1_048_576).toInt(),
            b?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) } ?: -1,
            b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f },
            (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            power.currentThermalStatus, power.getThermalHeadroom(10).takeIf { !it.isNaN() },
        )
    }

    fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun permissions(): Map<String, Boolean> = buildMap {
        put("Micrófono", granted(Manifest.permission.RECORD_AUDIO))
        if (Build.VERSION.SDK_INT >= 33) put("Notificaciones", granted(Manifest.permission.POST_NOTIFICATIONS))
    }

    /** Sin identificadores únicos del equipo (número de serie, ANDROID_ID, MAC). */
    fun facts(): Map<String, String> = linkedMapOf(
        "Fabricante" to Build.MANUFACTURER, "Modelo" to Build.MODEL,
        "Procesador" to "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}",
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "Parche de seguridad" to Build.VERSION.SECURITY_PATCH,
        "Arquitecturas" to Build.SUPPORTED_ABIS.joinToString(),
        "Núcleos" to "${Runtime.getRuntime().availableProcessors()}",
        // Leídos del sistema sin cargar ninguna biblioteca nativa propia.
        "Extensiones de la CPU" to cpuFeatures, "Página de memoria" to "${Os.sysconf(OsConstants._SC_PAGESIZE)} bytes", "Núcleo de Linux" to Os.uname().release,
        "Frecuencias máximas (MHz)" to Cpu.maxFreqs.joinToString { "${it / 1000}" }.ifEmpty { "No disponibles" },
        "Almacenamiento libre" to "${context.filesDir.usableSpace / 1_000_000} MB de ${context.filesDir.totalSpace / 1_000_000} MB",
    )

    private val cpuFeatures by lazy { runCatching { File("/proc/cpuinfo").useLines { l -> l.first { it.startsWith("Features") || it.startsWith("flags") }.substringAfter(':').trim() } }.getOrDefault("No disponibles") }

    companion object {
        fun thermalName(s: Int) = when (s) { 0 -> "Normal"; 1 -> "Ligero"; 2 -> "Moderado"; 3 -> "Severo"; 4 -> "Crítico"; 5 -> "Emergencia"; 6 -> "Apagado"; else -> "Desconocido" }
    }
}
