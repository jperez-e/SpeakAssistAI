package com.speakassist.ai.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.speakassist.ai.App
import com.speakassist.core.EmergencyPhrases
import com.speakassist.core.Recall
import com.speakassist.core.Srs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private enum class Tab(val label: String) { REVIEW("Repasar"), PRONOUNCE("Pronunciar"), PHRASES("Frases"), PROGRESS("Progreso") }

@Composable
fun Learn(app: App, nav: @Composable () -> Unit) {
    val s by app.settings.settings.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.REVIEW) }
    Page("Aprender", bottomBar = nav) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tab.entries.forEach { t -> FilterChip(t == tab, { tab = t }, { Text(t.label) }) } }
        if (!s.saveLearning) Panel {
            Text("Tu progreso no se guarda", style = MaterialTheme.typography.titleMedium)
            Text("Si lo autorizas, guardaré en este teléfono las frases que practiques, las palabras difíciles y el tiempo de práctica. Puedes borrarlo cuando quieras.")
            Button({ app.settings.update { it.copy(saveLearning = true) } }) { Text("Guardar mi progreso") }
        }
        when (tab) {
            Tab.REVIEW -> Review(app)
            Tab.PRONOUNCE -> Pronounce(app)
            Tab.PHRASES -> Phrases(app, s.saveLearning)
            Tab.PROGRESS -> ProgressTab(app)
        }
    }
}

@Composable
private fun <T> dbValue(app: App, initial: T, key: Any? = null, load: () -> T): T {
    val version by app.db.version.collectAsStateWithLifecycle()
    val v by produceState(initial, version, key) { value = withContext(Dispatchers.IO) { load() } }
    return v
}

@Composable
private fun Review(app: App) {
    val s by app.settings.settings.collectAsStateWithLifecycle()
    val due = dbValue(app, null, s.profile.target) { app.db.due(language = s.profile.target) }
    val scope = rememberCoroutineScope()
    val recent = dbValue(app, emptyList()) { app.db.recentRecalls() }
    val next = Srs.suggestLevel(s.assist, recent)
    if (next != s.assist) Panel {
        Text(if (next > s.assist) "Vas muy bien: prueba con menos ayuda" else "Un poco más de ayuda puede venirte bien", style = MaterialTheme.typography.titleMedium)
        Text(next.label)
        OutlinedButton({ app.settings.update { it.copy(assist = next) } }) { Text("Cambiar nivel de ayuda") }
    }
    val p = due?.firstOrNull()
    if (due == null) return
    if (p == null) { Text("No hay frases por repasar", style = MaterialTheme.typography.titleLarge); Note("Guarda frases en la pestaña Frases o repite las sugerencias durante una conversación."); return }
    var shown by rememberSaveable(p.id, p.srs.dueAt) { mutableStateOf(false) }
    Note("Quedan ${due.size}")
    Panel {
        Text("¿Cómo lo dices en ${s.profile.target.label.lowercase()}?", style = MaterialTheme.typography.labelLarge)
        Text(p.meaning.ifEmpty { "(sin traducción)" }, style = MaterialTheme.typography.headlineSmall)
        if (shown) { HorizontalDivider(); Text(p.text, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary) }
    }
    if (!shown) Button({ shown = true }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Ver respuesta") }
    else {
        OutlinedButton({ scope.launch { speak(app, p.text) } }, Modifier.fillMaxWidth()) { Text("Escuchar") }
        Recall.entries.forEach { r -> Button({ scope.launch(Dispatchers.IO) { app.db.review(p, r) } }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(r.label) } }
    }
}

private suspend fun speak(app: App, text: String): String? = when (val r = runCatching { app.speech.speak(text, app.settings.current.profile.target) }.getOrElse { app.log.add("voz", it); return "No se pudo reproducir la voz." }) {
    com.speakassist.core.SpeakResult.NoPrivateOutput -> "Conecta auriculares o permite el altavoz en Ajustes."
    is com.speakassist.core.SpeakResult.Unavailable -> r.reason
    else -> null
}

@Composable
private fun Pronounce(app: App) {
    val v by app.practice.view.collectAsStateWithLifecycle()
    val language = app.settings.settings.collectAsStateWithLifecycle().value.profile.target
    val saved = dbValue(app, emptyList(), language) { app.db.phrases(language).take(20) }
    var target by rememberSaveable(language) { mutableStateOf(EmergencyPhrases.categories[0].phrases[0].text(language)) }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { note = if (it) null else "Sin permiso de micrófono no puedo escucharte." }
    LaunchedEffect(target) { app.practice.reset() }
    OutlinedTextField(target, { target = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("Frase en ${language.label.lowercase()} para practicar") })
    OutlinedButton({ scope.launch { note = speak(app, target) } }, Modifier.fillMaxWidth(), enabled = target.isNotBlank()) { Text("Escuchar la frase") }
    fun down() { if (app.probe.granted(Manifest.permission.RECORD_AUDIO)) app.practice.record(target) else ask.launch(Manifest.permission.RECORD_AUDIO) }
    Surface(
        Modifier.fillMaxWidth().heightIn(min = 72.dp)
            .semantics { contentDescription = if (v.recording) "Grabando. Toca para terminar" else "Grabar mi voz"; onClick { if (v.recording) app.practice.finishRecording() else down(); true } }
            .pointerInput(target) { detectTapGestures(onPress = { down(); tryAwaitRelease(); app.practice.finishRecording() }) },
        shape = MaterialTheme.shapes.large, color = if (v.recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    ) { Box(contentAlignment = Alignment.Center) { Text(when { v.recording -> "Micrófono abierto: suelta al terminar"; v.working -> "Reconociendo…"; else -> "Mantén pulsado y di la frase" }, Modifier.padding(20.dp), style = MaterialTheme.typography.titleMedium) } }
    (note ?: v.message)?.let { Note(it) }
    v.heard?.let { heard ->
        Panel {
            val good = MaterialTheme.colorScheme.primary; val bad = MaterialTheme.colorScheme.tertiary
            Text("El reconocedor entendió ${v.matches.count { it.recognized }} de ${v.matches.size} palabras", style = MaterialTheme.typography.titleMedium)
            Text(buildAnnotatedString {
                v.matches.forEach { m -> withStyle(SpanStyle(color = if (m.recognized) good else bad, textDecoration = if (m.recognized) null else TextDecoration.Underline)) { append(m.word) }; append(" ") }
            }, style = MaterialTheme.typography.titleLarge)
            Note("Oyó: $heard")
            Note("Las palabras subrayadas no se reconocieron. Esto no evalúa tu fonética: el reconocedor puede entender una pronunciación imperfecta o fallar con una correcta.")
        }
    }
    if (saved.isNotEmpty()) { Section("Tus frases"); saved.forEach { p -> TextButton({ target = p.text }, Modifier.fillMaxWidth()) { Text(p.text, Modifier.fillMaxWidth()) } } }
}

@Composable
private fun Phrases(app: App, canSave: Boolean) {
    val language = app.settings.settings.collectAsStateWithLifecycle().value.profile.target
    val list = dbValue(app, emptyList(), language) { app.db.phrases(language) }
    val scope = rememberCoroutineScope()
    var en by rememberSaveable { mutableStateOf("") }; var es by rememberSaveable { mutableStateOf("") }
    if (canSave) Panel {
        Text("Añadir frase", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(en, { en = it.take(200) }, Modifier.fillMaxWidth(), label = { Text(language.label) })
        OutlinedTextField(es, { es = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Significado") })
        Button({ val a = en; val b = es; en = ""; es = ""; scope.launch(Dispatchers.IO) { app.db.savePhrase(a, b, false, language) } }, enabled = en.isNotBlank() && es.isNotBlank()) { Text("Guardar") }
    }
    if (list.isEmpty()) Note("Aún no hay frases guardadas en ${language.label.lowercase()}.")
    list.forEach { p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(p.text, style = MaterialTheme.typography.bodyLarge); Note(p.meaning) }
            TextButton({ scope.launch { speak(app, p.text) } }) { Text("Oír") }
            TextButton({ scope.launch(Dispatchers.IO) { app.db.deletePhrase(p.id) } }) { Text("Borrar") }
        }
        HorizontalDivider()
    }
}

@Composable
private fun ProgressTab(app: App) {
    val p = dbValue(app, null) { app.db.progress() } ?: return
    val hard = dbValue(app, emptyList()) { app.db.difficulties() }
    val vocabulary = dbValue(app, emptyList()) { app.db.vocabulary() }
    val history = dbValue(app, emptyList()) { app.db.history() }
    Panel {
        Text("${p.minutes} min de práctica", style = MaterialTheme.typography.headlineSmall)
        Text("${p.phrases} frases guardadas, ${p.learned} consolidadas (intervalo de 21 días o más)")
        Text(if (p.reviews == 0) "Aún no hay repasos" else "${p.reviews} repasos, ${p.goodRate} % recordadas sin esfuerzo")
    }
    if (hard.isNotEmpty()) { Section("Palabras que más cuestan"); hard.forEach { Text("${it.word} · no reconocida ${it.misses} de ${it.total} veces") } }
    if (vocabulary.isNotEmpty()) { Section("Vocabulario practicado"); Text(vocabulary.joinToString(", ") { it.word }) }
    if (history.isNotEmpty()) {
        Section("Conversaciones guardadas")
        history.groupBy { it.sessionAt }.forEach { (at, turns) ->
            Panel { Note(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))); turns.forEach { t -> Text("${if (t.speaker == "USER") "Tú" else "Otra persona"}: ${t.text}"); if (t.translation.isNotEmpty()) Note(t.translation) } }
        }
    }
}
