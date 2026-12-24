package com.speakassist.ai.data

import android.content.Context
import android.util.AtomicFile
import com.speakassist.core.AssistLevel
import com.speakassist.core.Language
import com.speakassist.core.ModelCatalog
import com.speakassist.core.ModelKind
import com.speakassist.core.PerformanceProfile
import com.speakassist.core.ProfessionalContext
import com.speakassist.core.SessionMode
import com.speakassist.core.UserProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable enum class MicChoice(val label: String) {
    AUTO("Automático"), PHONE("Micrófono del teléfono"), HEADSET("Micrófono de los auriculares"), EXTERNAL("Micrófono externo (USB o cable)")
}
@Serializable enum class Accent(val label: String, val tag: String) { US("Estadounidense", "en-US"), UK("Británico", "en-GB") }
@Serializable enum class ThemeChoice(val label: String) { SYSTEM("Según el sistema"), LIGHT("Claro"), DARK("Oscuro") }

@Serializable
data class AppSettings(
    val profile: UserProfile = UserProfile(),
    val mode: SessionMode = SessionMode.COPILOT,
    val context: ProfessionalContext = ProfessionalContext.EVERYDAY,
    val assist: AssistLevel = AssistLevel.FULL,
    val pushToTalk: Boolean = false,
    val fixedLanguage: Language? = null,
    val autoSpeak: Boolean = true,
    val alternatives: Boolean = true,
    val mic: MicChoice = MicChoice.AUTO,
    val audioEffects: Boolean = true,
    val allowSpeaker: Boolean = false,
    val performance: PerformanceProfile = PerformanceProfile.BALANCED,
    val speechRate: Float = 0.85f,
    val accent: Accent = Accent.US,
    val voiceEn: String? = null,
    val voiceEs: String? = null,
    /** Voz elegida para los demás idiomas. */
    val voices: Map<Language, String> = emptyMap(),
    val speechModel: String = ModelCatalog.recommended(ModelKind.SPEECH).id,
    val languageModel: String = ModelCatalog.recommended(ModelKind.LANGUAGE).id,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    /** El usuario leyó y aceptó cómo y cuándo se captura audio. */
    val captureConsent: Boolean = false,
    val saveLearning: Boolean = false,
    val saveHistory: Boolean = false,
)

fun AppSettings.voice(l: Language): String? = when (l) { Language.EN -> voiceEn; Language.ES -> voiceEs; else -> voices[l] }
fun AppSettings.withVoice(l: Language, id: String?): AppSettings = when (l) {
    Language.EN -> copy(voiceEn = id)
    Language.ES -> copy(voiceEs = id)
    else -> copy(voices = if (id == null) voices - l else voices + (l to id))
}

/** Ajustes y perfil en almacenamiento privado, excluidos de copias de seguridad. */
class SettingsStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "settings.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private val state = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = state
    val current get() = state.value

    private fun read(): AppSettings =
        runCatching { json.decodeFromString<AppSettings>(file.readFully().decodeToString()) }.getOrDefault(AppSettings())

    @Synchronized
    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(state.value)
        if (next == state.value) return
        state.value = next
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(AppSettings.serializer(), next).toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    @Synchronized fun erase() { file.delete(); state.value = AppSettings() }
}
