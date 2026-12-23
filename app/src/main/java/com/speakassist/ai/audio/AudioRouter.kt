package com.speakassist.ai.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.speakassist.ai.data.MicChoice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

data class DeviceLabel(val id: Int, val type: Int, val typeName: String, val name: String)

data class AudioDevices(val inputs: List<DeviceLabel> = emptyList(), val outputs: List<DeviceLabel> = emptyList(), val privateOutput: DeviceLabel? = null)

/** Micrófono elegido. [communication] indica que hubo que activar el canal de comunicaciones (Bluetooth). */
class MicRoute(val device: AudioDeviceInfo?, val communication: Boolean, val fallback: String?)

class AudioRouter(context: Context) {
    val manager: AudioManager = context.getSystemService(AudioManager::class.java)
    private val _devices = MutableStateFlow(scan())
    val devices: StateFlow<AudioDevices> = _devices
    @Volatile var communicationActive = false
        private set

    init {
        manager.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { _devices.value = scan() }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { _devices.value = scan() }
        }, null)
    }

    private fun scan() = AudioDevices(
        manager.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in MICS }.map(::label).distinctBy { it.typeName to it.name },
        manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type != AudioDeviceInfo.TYPE_TELEPHONY }.map(::label),
        privateOutput()?.let(::label),
    )

    /** Salida que solo oye el usuario. Un altavoz Bluetooth es indistinguible de unos auriculares: se muestra su nombre. */
    fun privateOutput(): AudioDeviceInfo? {
        val out = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val order = if (communicationActive) COMM_PRIVATE else MEDIA_PRIVATE
        return order.firstNotNullOfOrNull { t -> out.firstOrNull { it.type == t } }
    }

    fun isPrivate(d: AudioDeviceInfo?): Boolean = d != null && d.type in PRIVATE

    /** Prepara el micrófono pedido. Si no está disponible usa el del teléfono y lo explica en [MicRoute.fallback]. */
    suspend fun acquire(choice: MicChoice): MicRoute {
        val inputs = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        fun input(vararg types: Int) = types.toList().firstNotNullOfOrNull { t -> inputs.firstOrNull { it.type == t } }
        val phone = input(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        when (choice) {
            // El micrófono del teléfono capta mejor a otra persona y mantiene los auriculares en alta calidad.
            MicChoice.AUTO, MicChoice.PHONE -> { release(); return MicRoute(phone, false, null) }
            MicChoice.EXTERNAL -> {
                release()
                val d = input(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_WIRED_HEADSET)
                return if (d != null) MicRoute(d, false, null) else MicRoute(phone, false, "No hay micrófono externo; se usa el del teléfono.")
            }
            MicChoice.HEADSET -> {
                input(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)?.let { release(); return MicRoute(it, false, null) }
                val target = COMM_BT.firstNotNullOfOrNull { t -> manager.availableCommunicationDevices.firstOrNull { it.type == t } }
                    ?: run { release(); return MicRoute(phone, false, "Los auriculares no ofrecen micrófono; se usa el del teléfono.") }
                manager.mode = AudioManager.MODE_IN_COMMUNICATION
                val connected = manager.setCommunicationDevice(target) &&
                    withTimeoutOrNull(4_000) { while (manager.communicationDevice?.id != target.id) delay(50); true } == true
                if (!connected) { release(); return MicRoute(phone, false, "No se pudo activar el micrófono Bluetooth; se usa el del teléfono.") }
                communicationActive = true
                val mic = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == target.type }
                return MicRoute(mic, true, null)
            }
        }
    }

    fun release() {
        if (!communicationActive && manager.mode != AudioManager.MODE_IN_COMMUNICATION) return
        communicationActive = false
        manager.clearCommunicationDevice()
        manager.mode = AudioManager.MODE_NORMAL
    }

    companion object {
        private val COMM_BT = listOf(AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        private val WIRED = listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)
        private val MEDIA_PRIVATE = WIRED + listOf(AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_HEARING_AID)
        private val COMM_PRIVATE = COMM_BT + WIRED + AudioDeviceInfo.TYPE_HEARING_AID
        private val PRIVATE = (MEDIA_PRIVATE + COMM_PRIVATE).toSet()
        private val MICS = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )

        fun label(d: AudioDeviceInfo) = DeviceLabel(d.id, d.type, typeName(d.type), d.productName?.toString().orEmpty())

        fun typeName(t: Int): String = when (t) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Micrófono del teléfono"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "Altavoz"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Auricular del teléfono"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Auriculares con cable y micrófono"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Auriculares con cable"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth (A2DP)"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth (SCO)"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE Audio"
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Altavoz Bluetooth LE"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "Audio USB"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "Auriculares USB"
            AudioDeviceInfo.TYPE_HEARING_AID -> "Audífono"
            else -> "Dispositivo ($t)"
        }
    }
}
