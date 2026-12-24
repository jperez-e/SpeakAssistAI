package com.speakassist.ai.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.speakassist.ai.App
import com.speakassist.ai.session.SessionService
import com.speakassist.core.Language
import com.speakassist.core.AssistLevel
import com.speakassist.core.CefrLevel
import com.speakassist.core.ModelCatalog
import com.speakassist.core.ProfessionalContext
import com.speakassist.core.SessionMode

enum class Screen(val label: String, val icon: ImageVector?) {
    HOME("Inicio", Icons.Default.Home), LEARN("Aprender", Icons.Default.Star), MODELS("Modelos", Icons.Default.Build), SETTINGS("Ajustes", Icons.Default.Settings),
    LIVE("Conversación", null), EMERGENCY("Emergencia", null), DIAGNOSTICS("Diagnóstico", null), LICENSES("Licencias", null),
}

@Composable
fun AppRoot(app: App) {
    val s by app.settings.settings.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(if (app.session.running) Screen.LIVE else Screen.HOME) }
    SpeakAssistTheme(s.theme) {
        Surface(color = MaterialTheme.colorScheme.background) {
            if (!s.captureConsent) { Welcome(app); return@Surface }
            BackHandler(screen != Screen.HOME) {
                screen = when (screen) { Screen.DIAGNOSTICS, Screen.LICENSES -> Screen.SETTINGS; else -> Screen.HOME }
            }
            val nav: @Composable () -> Unit = {
                NavigationBar { Screen.entries.filter { it.icon != null }.forEach { d -> NavigationBarItem(d == screen, { screen = d }, { Icon(d.icon!!, null) }, label = { Text(d.label) }) } }
            }
            when (screen) {
                Screen.HOME -> Home(app, nav) { screen = it }
                Screen.LEARN -> Learn(app, nav)
                Screen.MODELS -> Models(app, nav)
                Screen.SETTINGS -> SettingsScreen(app, nav) { screen = it }
                Screen.LIVE -> Live(app) { screen = Screen.HOME }
                Screen.EMERGENCY -> Emergency(app) { screen = Screen.HOME }
                Screen.DIAGNOSTICS -> DiagnosticsScreen(app) { screen = Screen.SETTINGS }
                Screen.LICENSES -> Licenses(app) { screen = Screen.SETTINGS }
            }
        }
    }
}

@Composable
private fun Welcome(app: App) = Page("SpeakAssist AI") {
    Text("Entiende y responde en otro idioma con ayuda en tus auriculares.", style = MaterialTheme.typography.headlineSmall)
    Panel {
        Text("Antes de escuchar", style = MaterialTheme.typography.titleMedium)
        Text("El micrófono se abre solo cuando inicias una conversación o una práctica. Verás un aviso mientras esté activo y podrás cerrarlo al instante.")
        Text("El audio y el texto se procesan en este teléfono y no se guardan, salvo que lo actives en Ajustes.")
        Text("Internet se usa únicamente para descargar los modelos.")
    }
    Panel {
        Text("Las demás personas", style = MaterialTheme.typography.titleMedium)
        Text("La app también capta la voz de quien habla contigo. Avísale y obtén su permiso: en muchos lugares la ley lo exige.")
    }
    Note("Las traducciones y sugerencias pueden contener errores. No las uses como única fuente en asuntos médicos, legales o de seguridad.")
    Button({ app.settings.update { it.copy(captureConsent = true) } }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Entiendo y acepto") }
}

@Composable
private fun Home(app: App, nav: @Composable () -> Unit, go: (Screen) -> Unit) {
    val s by app.settings.settings.collectAsStateWithLifecycle()
    val devices by app.router.devices.collectAsStateWithLifecycle()
    val models by app.models.status.collectAsStateWithLifecycle()
    val diag by app.diagnostics.running.collectAsStateWithLifecycle()
    var denied by rememberSaveable { mutableStateOf(false) }
    val asr = ModelCatalog.byId(s.speechModel)!!; val llm = ModelCatalog.byId(s.languageModel)!!
    val hasAsr = models[asr.id].let { it is com.speakassist.ai.models.ModelStatus.Installed }
    val hasLlm = models[llm.id].let { it is com.speakassist.ai.models.ModelStatus.Installed }

    fun launchSession() { SessionService.start(app); go(Screen.LIVE) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (app.probe.granted(Manifest.permission.RECORD_AUDIO)) { denied = false; launchSession() } else denied = true
    }

    val crashes by app.crashes.state.collectAsStateWithLifecycle()
    Page("SpeakAssist AI", bottomBar = nav) {
        crashes.firstOrNull { !it.seen }?.let { c ->
            Panel {
                Text("La aplicación se cerró de forma inesperada", style = MaterialTheme.typography.titleMedium)
                Text("${c.reason}. ${c.stage?.let { "Se estaba ejecutando: $it." } ?: "La versión anterior no registraba las etapas, pero Android conservó datos del fallo."}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ go(Screen.DIAGNOSTICS) }) { Text("Ver diagnóstico") }
                    TextButton({ app.crashes.markSeen() }) { Text("Ignorar") }
                }
            }
        }
        if (app.session.running) Button({ go(Screen.LIVE) }, Modifier.fillMaxWidth().heightIn(min = 64.dp)) { Text("Volver a la conversación") }
        else Button(
            {
                if (app.probe.granted(Manifest.permission.RECORD_AUDIO)) launchSession()
                else ask.launch(buildList { add(Manifest.permission.RECORD_AUDIO); if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS) }.toTypedArray())
            },
            Modifier.fillMaxWidth().heightIn(min = 64.dp), enabled = hasAsr && diag == null,
        ) { Icon(Icons.Default.PlayArrow, null); Text("Iniciar conversación", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium) }
        if (denied) Note("Sin permiso de micrófono no puedo escuchar. Actívalo en los ajustes de Android para SpeakAssist AI.")
        if (!hasAsr) Panel {
            Text("Falta descargar los modelos", style = MaterialTheme.typography.titleMedium)
            Text("${asr.name} (${megabytes(asr.sizeBytes)}) para reconocer la voz y ${llm.name} (${megabytes(llm.sizeBytes)}) para traducir y sugerir. Después funciona sin conexión.")
            Button({ go(Screen.MODELS) }) { Text("Ir a Modelos") }
        }

        Panel {
            Choice("Modo", s.mode, SessionMode.entries, { it.label }, { it.description }) { m -> app.settings.update { it.copy(mode = m) } }
            if (s.mode == SessionMode.PROFESSIONAL) Choice("Contexto", s.context, ProfessionalContext.entries, { it.label }) { c -> app.settings.update { it.copy(context = c) } }
            Choice("Conversación en", s.profile.target, Language.entries.filter { it != s.profile.native }, { it.label }) { l -> app.settings.update { it.copy(profile = it.profile.copy(target = l), fixedLanguage = null) } }
            Choice("Idioma que escucho", s.fixedLanguage, listOf(null, s.profile.target, s.profile.native), { it?.label ?: "Detectar automáticamente" },
                { if (it == null) "Reconoce los dos idiomas" else "Más rápido, pero solo entiende este idioma" }) { l -> app.settings.update { it.copy(fixedLanguage = l) } }
            if (s.mode != SessionMode.INTERPRETER && s.mode != SessionMode.REVERSE) Choice("Nivel de ayuda", s.assist, AssistLevel.entries, { it.label }) { a -> app.settings.update { it.copy(assist = a) } }
            Choice("Mi nivel de ${s.profile.target.label.lowercase()}", s.profile.level, CefrLevel.entries, { it.name }) { l -> app.settings.update { it.copy(profile = it.profile.copy(level = l)) } }
            Toggle("Pulsar para escuchar", "Recomendado en lugares ruidosos", s.pushToTalk) { v -> app.settings.update { it.copy(pushToTalk = v) } }
        }

        Panel {
            Status("Auriculares", devices.privateOutput?.let { it.name.ifBlank { it.typeName } } ?: "No conectados: verás el texto, sin voz")
            Status("Voz", if (hasAsr) asr.name else "Sin instalar")
            Status("Traducción", if (hasLlm) llm.name else "Sin instalar")
            Status("Sin conexión", if (hasAsr && hasLlm) "Lista para usarse sin Internet" else "Disponible al instalar los modelos")
        }
        OutlinedButton({ go(Screen.EMERGENCY) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Default.Warning, null); Text("Frases de emergencia", Modifier.padding(start = 8.dp)) }
    }
}

@Composable
private fun Status(name: String, value: String) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(name, Modifier.weight(0.38f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, Modifier.weight(0.62f))
}
