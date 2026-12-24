package com.speakassist.ai.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.speakassist.ai.App
import com.speakassist.ai.BuildConfig
import com.speakassist.ai.data.Accent
import com.speakassist.ai.data.MicChoice
import com.speakassist.ai.data.ThemeChoice
import com.speakassist.ai.diag.DeviceProbe
import com.speakassist.ai.diag.Component
import com.speakassist.ai.diag.Diagnostics
import com.speakassist.ai.diag.ManualCheck
import com.speakassist.ai.diag.Outcome
import com.speakassist.ai.models.ModelStatus
import com.speakassist.core.EmergencyPhrases
import androidx.compose.runtime.key
import com.speakassist.ai.data.voice
import com.speakassist.ai.data.withVoice
import com.speakassist.core.Formality
import com.speakassist.core.Language
import com.speakassist.core.ModelCatalog
import com.speakassist.core.ModelKind
import com.speakassist.core.ModelSpec
import com.speakassist.core.PerformanceProfile
import com.speakassist.core.SpeakResult
import com.speakassist.core.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Models(app: App, nav: @Composable () -> Unit) {
    val s by app.settings.settings.collectAsStateWithLifecycle()
    val status by app.models.status.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.models.refresh() }
    Page("Modelos", bottomBar = nav) {
        Note("Espacio libre: ${megabytes(app.filesDir.usableSpace)}. Se descargan de Hugging Face y se comprueba su huella SHA-256 antes de usarlos. Usa Wi-Fi.")
        val missing = listOf(ModelCatalog.recommended(ModelKind.SPEECH), ModelCatalog.recommended(ModelKind.LANGUAGE)).filter { status[it.id] is ModelStatus.NotInstalled }
        if (missing.isNotEmpty()) Button({ missing.forEach(app.models::download) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Descargar los recomendados (${megabytes(missing.sumOf { it.sizeBytes })})") }
        ModelKind.entries.forEach { k ->
            Section(k.label)
            ModelCatalog.all.filter { it.kind == k }.forEach { m ->
                val active = m.id == if (k == ModelKind.SPEECH) s.speechModel else s.languageModel
                ModelCard(app, m, status[m.id] ?: ModelStatus.NotInstalled, active) {
                    app.settings.update { if (k == ModelKind.SPEECH) it.copy(speechModel = m.id) else it.copy(languageModel = m.id) }
                }
            }
        }
    }
}

@Composable
private fun ModelCard(app: App, m: ModelSpec, st: ModelStatus, active: Boolean, select: () -> Unit) {
    val scope = rememberCoroutineScope()
    var deleting by rememberSaveable { mutableStateOf(false) }
    val busy = app.session.running || app.hub.inUse
    Panel {
        Text(m.name + if (m.recommended) " · recomendado" else "", style = MaterialTheme.typography.titleMedium)
        Text(m.description)
        Note("${megabytes(m.sizeBytes)} · unos ${m.ramMb} MB de RAM · ${m.version} · ${m.license}\n${m.source}")
        when (st) {
            ModelStatus.NotInstalled -> Button({ app.models.download(m) }) { Text("Descargar") }
            ModelStatus.Queued -> { Text("En espera"); TextButton({ app.models.pause(m) }) { Text("Cancelar") } }
            is ModelStatus.Downloading -> {
                LinearProgressIndicator({ st.bytes.toFloat() / st.total }, Modifier.fillMaxWidth())
                Text("${megabytes(st.bytes)} de ${megabytes(st.total)}" + if (st.bytesPerSecond > 0) " · ${"%.1f".format(st.bytesPerSecond / 1e6)} MB/s" else "")
                OutlinedButton({ app.models.pause(m) }) { Text("Pausar") }
            }
            is ModelStatus.Paused -> { Text("En pausa: ${megabytes(st.bytes)} descargados"); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ app.models.download(m) }) { Text("Reanudar") }; TextButton({ app.models.delete(m) }) { Text("Descartar") } } }
            is ModelStatus.Verifying -> { LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth()); Text("Comprobando integridad…") }
            is ModelStatus.Failed -> { Text(st.message, color = MaterialTheme.colorScheme.error); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ app.models.download(m) }) { Text(if (st.bytes > 0) "Reanudar" else "Descargar de nuevo") }; TextButton({ app.models.delete(m) }) { Text("Eliminar") } } }
            ModelStatus.Installed -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) FilterChip(true, {}, { Text("En uso") }) else Button(select, enabled = !busy) { Text("Usar") }
                TextButton({ scope.launch { app.models.verify(m) } }, enabled = !busy) { Text("Verificar") }
                TextButton({ deleting = true }, enabled = !busy) { Text("Eliminar") }
            }
        }
    }
    if (deleting) Confirm("¿Eliminar ${m.name}?", "Tendrás que descargar de nuevo ${megabytes(m.sizeBytes)} para usarlo.", "Eliminar", { deleting = false }) { app.scope.launch { app.hub.release(); app.models.delete(m) } }
}

@Composable
fun SettingsScreen(app: App, nav: @Composable () -> Unit, go: (Screen) -> Unit) {
    val s by app.settings.settings.collectAsStateWithLifecycle()
    fun profile(f: (UserProfile) -> UserProfile) = app.settings.update { it.copy(profile = f(it.profile)) }
    var erasing by rememberSaveable { mutableStateOf(false) }
    var ttsMissing by rememberSaveable { mutableStateOf(false) }
    val ctx = LocalContext.current
    Page("Ajustes", bottomBar = nav) {
        Section("Tu perfil")
        Note("Se guarda solo en este teléfono. Marca qué datos puede usar la IA en las respuestas.")
        Field("Nombre", s.profile.name) { v -> profile { it.copy(name = v) } }
        Toggle("Usar mi nombre", null, s.profile.shareName) { v -> profile { it.copy(shareName = v) } }
        Field("Profesión", s.profile.profession) { v -> profile { it.copy(profession = v) } }
        Toggle("Usar mi profesión", null, s.profile.shareProfession) { v -> profile { it.copy(shareProfession = v) } }
        Field("Intereses", s.profile.interests) { v -> profile { it.copy(interests = v) } }
        Toggle("Usar mis intereses", null, s.profile.shareInterests) { v -> profile { it.copy(shareInterests = v) } }
        Field("Otros datos autorizados (uno por línea)", s.profile.authorizedFacts, lines = 3) { v -> profile { it.copy(authorizedFacts = v) } }
        Field("Objetivos de aprendizaje", s.profile.goals) { v -> profile { it.copy(goals = v) } }
        if (s.profile == UserProfile(level = s.profile.level)) OutlinedButton({
            profile { it.copy(profession = "IT support", authorizedFacts = "I study software engineering", shareProfession = true, goals = "Entender y hablar inglés con naturalidad, con frases completas") }
        }) { Text("Rellenar con un perfil de ejemplo") }

        Section("Idiomas")
        Choice("Idioma que traduzco y aprendo", s.profile.target, Language.entries.filter { it != s.profile.native }, { it.label }) { l -> profile { it.copy(target = l) }; app.settings.update { it.copy(fixedLanguage = null) } }
        Choice("Mi idioma", s.profile.native, listOf(Language.ES, Language.EN), { it.label }) { l -> profile { it.copy(native = l, target = if (it.target == l) it.native else it.target) }; app.settings.update { it.copy(fixedLanguage = null) } }
        Choice("Tono de las respuestas", s.profile.formality, Formality.entries, { it.label }) { f -> profile { it.copy(formality = f) } }
        Toggle("Proponer alternativas", "Respuesta corta y profesional además de la natural", s.alternatives) { v -> app.settings.update { it.copy(alternatives = v) } }

        Section("Voz")
        Toggle("Leer las sugerencias", "Solo por auriculares", s.autoSpeak) { v -> app.settings.update { it.copy(autoSpeak = v) } }
        Toggle("Permitir el altavoz", "Otras personas oirán las sugerencias", s.allowSpeaker) { v -> app.settings.update { it.copy(allowSpeaker = v) } }
        var rate by remember { mutableFloatStateOf(s.speechRate) }
        Text("Velocidad: ${"%.2f".format(rate)}×")
        Slider(rate, { rate = it }, valueRange = 0.5f..1.3f, steps = 15, onValueChangeFinished = { app.settings.update { it.copy(speechRate = rate) } })
        if (Language.EN in setOf(s.profile.native, s.profile.target)) Choice("Acento inglés", s.accent, Accent.entries, { it.label }) { a -> app.settings.update { it.copy(accent = a, voiceEn = null) } }
        listOf(s.profile.target, s.profile.native).forEach { l -> key(l) { Voices(app, l, s.voice(l)) { v -> app.settings.update { it.withVoice(l, v) } } } }
        OutlinedButton({ try { ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } catch (_: ActivityNotFoundException) { ttsMissing = true } }) { Text("Instalar voces en Android") }
        if (ttsMissing) Note("Abre Ajustes de Android y busca «texto a voz».")

        Section("Audio")
        Choice("Micrófono", s.mic, MicChoice.entries, { it.label }, {
            when (it) { MicChoice.AUTO -> "Usa el del teléfono: capta mejor a la otra persona y conserva la calidad de los auriculares"; MicChoice.HEADSET -> "Capta sobre todo tu voz; con Bluetooth baja la calidad del sonido"; else -> null }
        }) { m -> app.settings.update { it.copy(mic = m) } }
        Toggle("Reducción de ruido y eco", "Si el teléfono la ofrece", s.audioEffects) { v -> app.settings.update { it.copy(audioEffects = v) } }

        Section("Rendimiento y energía")
        Choice("Perfil", s.performance, PerformanceProfile.entries, { it.label }, {
            when (it) { PerformanceProfile.PERFORMANCE -> "Más hilos; gasta y calienta más"; PerformanceProfile.BALANCED -> "Hasta 4 hilos en los núcleos rápidos"; PerformanceProfile.BATTERY -> "2 hilos, sin texto parcial ni alternativas" }
        }) { p -> app.settings.update { it.copy(performance = p) } }
        Choice("Apariencia", s.theme, ThemeChoice.entries, { it.label }) { t -> app.settings.update { it.copy(theme = t) } }

        Section("Privacidad")
        Toggle("Guardar mi aprendizaje", "Frases, palabras difíciles y tiempo de práctica", s.saveLearning) { v -> app.settings.update { it.copy(saveLearning = v) } }
        Toggle("Guardar conversaciones", "Solo texto, solo en este teléfono. Pide permiso a los demás", s.saveHistory) { v -> app.settings.update { it.copy(saveHistory = v) } }
        OutlinedButton({ erasing = true }, enabled = !app.session.running) { Text("Borrar todos mis datos") }

        Section("Acerca de")
        OutlinedButton({ go(Screen.DIAGNOSTICS) }, Modifier.fillMaxWidth()) { Text("Diagnóstico del dispositivo") }
        OutlinedButton({ go(Screen.LICENSES) }, Modifier.fillMaxWidth()) { Text("Información y licencias") }
        Note("Versión ${BuildConfig.VERSION_NAME}")
    }
    if (erasing) Confirm("¿Borrar todos tus datos?", "Se eliminan perfil, ajustes, frases, historial, informes y registros. Los modelos descargados se conservan.", "Borrar", { erasing = false }) { app.scope.launch(Dispatchers.IO) { app.eraseUserData() } }
}

@Composable
private fun Field(label: String, value: String, lines: Int = 1, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    LaunchedEffect(value) { if (value != text.take(400)) text = value }
    OutlinedTextField(text, { text = it.take(400); onChange(text) }, Modifier.fillMaxWidth(), label = { Text(label) }, minLines = lines, singleLine = lines == 1)
}

@Composable
private fun Voices(app: App, l: Language, selected: String?, onChange: (String?) -> Unit) {
    val voices by produceState<List<com.speakassist.ai.audio.VoiceInfo>?>(null) { value = app.speech.offlineVoices(l) }
    val list = voices ?: return
    if (list.isEmpty()) Note("No hay voces sin conexión en ${l.label.lowercase()}. Instálalas con el botón de abajo.")
    else Choice("Voz en ${l.label.lowercase()}", selected?.takeIf { id -> list.any { it.id == id } }, listOf<String?>(null) + list.map { it.id }, { id -> list.firstOrNull { it.id == id }?.let { "${it.locale} · ${it.id}" } ?: "Automática" }, onChange = onChange)
}

@Composable
fun Emergency(app: App, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val s by app.settings.settings.collectAsStateWithLifecycle()
    val l = s.profile.target.takeIf { it != Language.ES } ?: Language.EN
    var big by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    Page("Frases de emergencia", onBack) {
        Note("En ${l.label.lowercase()}. Toca una frase para mostrarla en grande. Funcionan sin modelos ni conexión.")
        big?.let { t ->
            Panel {
                Text(t, style = MaterialTheme.typography.headlineMedium)
                Button({ scope.launch {
                    note = when (val r = runCatching { app.speech.speak(t, l) }.getOrNull()) { is SpeakResult.Played -> null; is SpeakResult.Unavailable -> r.reason; SpeakResult.NoPrivateOutput -> "Conecta auriculares o activa el altavoz aquí abajo."; null -> "No se pudo reproducir la voz." }
                } }) { Text("Reproducir") }
                note?.let { Note(it) }
                Toggle("Permitir el altavoz", "Para que la otra persona la oiga", s.allowSpeaker) { v -> app.settings.update { it.copy(allowSpeaker = v) } }
            }
        }
        EmergencyPhrases.categories.forEach { c ->
            Section(c.title)
            c.phrases.forEach { p -> TextButton({ big = p.text(l); note = null }, Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth()) { Text(p.meaning(l), style = MaterialTheme.typography.bodyLarge); Note(p.text(l)) } } }
        }
    }
}

@Composable
fun DiagnosticsScreen(app: App, onBack: () -> Unit) {
    val d by app.diagnostics.state.collectAsStateWithLifecycle()
    val running by app.diagnostics.running.collectAsStateWithLifecycle()
    val devices by app.router.devices.collectAsStateWithLifecycle()
    val engines by app.hub.status.collectAsStateWithLifecycle()
    val models by app.models.status.collectAsStateWithLifecycle()
    val vitals by produceState(app.probe.vitals()) { while (true) { delay(3_000); value = withContext(Dispatchers.IO) { app.probe.vitals() } } }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    val askMic = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { if (it) app.diagnostics.runComponent(Component.MIC) else message = "Sin permiso no se puede probar el micrófono." }
    Page("Diagnóstico del dispositivo", onBack) {
        Text("Ejecuta las pruebas, mide el rendimiento y comparte los resultados. No incluyen audio, transcripciones ni datos personales.")
        running?.let { Panel { Text("$it…", style = MaterialTheme.typography.titleMedium); LinearProgressIndicator(Modifier.fillMaxWidth()); TextButton({ app.diagnostics.cancel() }) { Text("Detener") } } }
        val free = running == null && !app.session.running
        CrashPanel(app)
        Section("Probar por partes")
        Note("Esta pantalla no carga la IA por sí sola. Prueba de arriba abajo: cada componente se carga solo, en un proceso separado, y se libera al terminar.")
        Component.entries.forEach { c ->
            val r = d.components.firstOrNull { it.id == c.name }
            Panel {
                Text(c.title, style = MaterialTheme.typography.titleMedium)
                Note(c.how)
                if (r != null) { Text(r.outcome.label + if (r.ms > 0) " · ${r.ms} ms" else "", style = MaterialTheme.typography.labelLarge, color = outcomeColor(r.outcome)); if (r.detail.isNotEmpty()) Note(r.detail) }
                OutlinedButton({ if (c == Component.MIC && !app.probe.granted(android.Manifest.permission.RECORD_AUDIO)) askMic.launch(android.Manifest.permission.RECORD_AUDIO) else app.diagnostics.runComponent(c) }, enabled = free) { Text("Probar ${c.title}") }
            }
        }
        Section("Pruebas completas")
        Note("Cárgalas cuando todas las anteriores funcionen.")
        Button({ app.diagnostics.runTests() }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = free) { Text("Ejecutar pruebas") }
        OutlinedButton({ app.diagnostics.runBenchmark() }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = free) { Text("Medir rendimiento (varios minutos)") }
        OutlinedButton({ scope.launch { runCatching { ctx.startActivity(app.diagnostics.shareIntent()) }.onFailure { app.log.add("exportación", it); message = "No se pudo compartir: ${it.message}" } } }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = free) { Text("Compartir resultados") }
        OutlinedButton({ scope.launch { message = runCatching { "${app.diagnostics.saveToDownloads()} archivos guardados en Descargas/SpeakAssist" }.getOrElse { app.log.add("exportación", it); "No se pudieron guardar: ${it.message}" } } }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = free) { Text("Guardar en Descargas") }
        message?.let { Note(it) }

        if (d.tests.isNotEmpty()) {
            Section("Pruebas automáticas: ${d.tests.count { it.outcome == Outcome.PASS }} correctas, ${d.tests.count { it.outcome == Outcome.FAIL }} fallidas, ${d.tests.count { it.outcome == Outcome.SKIPPED }} omitidas")
            d.tests.forEach { t ->
                Column {
                    Text(t.name)
                    Text(t.outcome.label + if (t.ms > 0) " · ${t.ms} ms" else "", style = MaterialTheme.typography.labelLarge, color = outcomeColor(t.outcome))
                    if (t.detail.isNotEmpty()) Note(t.detail)
                }
                HorizontalDivider()
            }
        }
        if (d.bench.isNotEmpty()) { Section("Rendimiento medido"); Panel { d.bench.filter { it.component != "Sistema" }.forEach { b -> Note("${b.model} · ${if (b.threads > 0) "${b.threads} hilos · " else ""}${b.metric}: ${"%.1f".format(b.value)} ${b.unit}") } } }

        Section("Pruebas con personas y auriculares")
        Note("Hazlas tú y marca el resultado.")
        ManualCheck.entries.forEach { m ->
            val r = d.manual[m.name]
            Column {
                Text(m.title); Note(m.how)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(r == Outcome.PASS, { app.diagnostics.mark(m.name, if (r == Outcome.PASS) Outcome.PENDING else Outcome.PASS) }, { Text("Funciona") })
                    FilterChip(r == Outcome.FAIL, { app.diagnostics.mark(m.name, if (r == Outcome.FAIL) Outcome.PENDING else Outcome.FAIL) }, { Text("Falla") })
                }
            }
        }

        Section("Estado actual")
        Panel {
            Fact("RAM", "${vitals.availMb} MB libres de ${vitals.totalMb} MB"); Fact("Memoria de la app", "${vitals.pssMb} MB")
            Fact("Batería", "${vitals.batteryPct} %" + (vitals.batteryTempC?.let { " · $it °C" } ?: "")); Fact("Temperatura", DeviceProbe.thermalName(vitals.thermal))
            Fact("Motores", engines); Fact("Modelos", models.filterValues { it is ModelStatus.Installed }.keys.joinToString().ifEmpty { "Ninguno instalado" })
            app.probe.permissions().forEach { (k, v) -> Fact("Permiso: ${k.lowercase()}", if (v) "Concedido" else "No concedido") }
        }
        Section("Audio")
        Panel {
            Fact("Salida privada", Diagnostics.routeName(devices.privateOutput)); app.speech.lastRoute?.let { Fact("Última voz sonó por", it) }
            Fact("Micrófonos", devices.inputs.joinToString("\n") { Diagnostics.routeName(it) }); Fact("Salidas", devices.outputs.joinToString("\n") { Diagnostics.routeName(it) })
        }
        Section("Dispositivo")
        Panel { app.probe.facts().forEach { (k, v) -> Fact(k, v) } }
    }
}

@Composable
private fun outcomeColor(o: Outcome) = when (o) { Outcome.PASS -> MaterialTheme.colorScheme.primary; Outcome.FAIL -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant }

/** Cierres inesperados registrados: qué se hacía, qué informó Android y cómo exportarlo. */
@Composable
private fun CrashPanel(app: App) {
    val crashes by app.crashes.state.collectAsStateWithLifecycle()
    LaunchedEffect(crashes) { if (crashes.any { !it.seen }) app.crashes.markSeen() }
    if (crashes.isEmpty()) return
    Section("Cierres inesperados")
    crashes.take(3).forEach { c ->
        var open by rememberSaveable(c.at) { mutableStateOf(false) }
        Panel {
            Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(c.at)), style = MaterialTheme.typography.titleMedium)
            Text("${c.reason}${if (c.process == "ia") " (proceso de IA)" else ""}")
            Note("Se estaba ejecutando: ${c.stage ?: "sin registro (versión anterior)"}")
            c.trace.firstOrNull()?.let { Note(it) }
            TextButton({ open = !open }) { Text(if (open) "Ocultar detalles" else "Ver detalles") }
            if (open) Text(com.speakassist.ai.diag.CrashReports.describe(c), style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
    }
    Note("Usa «Guardar en Descargas» o «Compartir resultados»: el informe completo va en Registro-Errores.txt.")
}

@Composable
private fun Fact(k: String, v: String) = Column { Note(k); Text(v) }

@Composable
fun Licenses(app: App, onBack: () -> Unit) = Page("Información y licencias", onBack) {
    val text = remember { app.assets.open("licencias.txt").bufferedReader().readText() }
    Section("Modelos")
    ModelCatalog.all.forEach { Text("${it.name}: ${it.license}"); Note("${it.source}\n${it.licenseUrl}") }
    Section("Software")
    Text(text, style = MaterialTheme.typography.bodySmall)
}
