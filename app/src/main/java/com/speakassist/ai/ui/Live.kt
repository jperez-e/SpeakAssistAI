package com.speakassist.ai.ui

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.speakassist.ai.App
import com.speakassist.ai.data.MicChoice
import com.speakassist.ai.session.SessionService
import com.speakassist.core.AssistLevel
import com.speakassist.core.SessionMode
import com.speakassist.core.SessionState
import com.speakassist.core.SessionView
import com.speakassist.core.Speaker
import com.speakassist.core.Suggestion
import com.speakassist.core.TextTools

@Composable
fun Live(app: App, onExit: () -> Unit) {
    val s by app.settings.settings.collectAsStateWithLifecycle()
    val engine by app.session.engine.collectAsState()
    val v by remember(engine) { app.session.view }.collectAsState()
    val loading by app.hub.status.collectAsState()
    val mic by app.mic.status.collectAsState()
    var reveal by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    val window = (LocalView.current.context as? Activity)?.window
    DisposableEffect(Unit) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val lastId = v.turns.lastOrNull()?.id
    LaunchedEffect(lastId) { reveal = false }

    fun end() { SessionService.stop(app); onExit() }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        StatusBar(v, if (engine == null && v.state == SessionState.INITIALIZING) loading else null, mic?.device?.substringBefore(" ·"), mic?.silenced == true, ::end)
        val list = rememberLazyListState()
        LaunchedEffect(v.turns.size, v.partial.isNotEmpty()) { val n = list.layoutInfo.totalItemsCount; if (n > 0) list.animateScrollToItem(n - 1) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (v.turns.isEmpty() && v.partial.isEmpty()) item { Empty(v, s.pushToTalk) }
            items(v.turns, key = { it.id }) { t ->
                val current = t.id == lastId
                Column {
                    Text(if (t.speaker == Speaker.USER) "Tú" else "Otra persona", style = MaterialTheme.typography.labelMedium, color = if (t.speaker == Speaker.USER) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
                    Text(t.text, style = if (current) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge)
                    if (t.translation.isNotEmpty()) Text(t.translation, style = if (current) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (v.partial.isNotEmpty()) item { Text(v.partial + " …", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val notice = v.notice ?: mic?.notice
            if (notice != null) Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
                Text(notice, Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            v.correction?.let { (fixed, why) -> Panel { Text("Mejor así", style = MaterialTheme.typography.labelLarge); Text(fixed, style = MaterialTheme.typography.titleLarge); if (why.isNotEmpty()) Note(why) } }
            v.suggestion?.let { SuggestionCard(it, v, s.assist, reveal, { reveal = true }, { engine?.repeatLast() }, { a -> engine?.speakSuggestion(a) }) }
            if (typing) {
                var text by rememberSaveable { mutableStateOf("") }
                // Sin esto, un teclado físico seguiría actuando sobre el botón enfocado (Finalizar).
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text("Escribe en ${s.profile.native.label.lowercase()} lo que quieres decir") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ engine?.composeFromText(text); reveal = true; typing = false }, enabled = text.isNotBlank() && engine != null) { Text("Traducir") }
                    TextButton({ typing = false }) { Text("Cerrar") }
                }
            }
            Controls(app, v, s.mic, s.pushToTalk, s.mode, engine != null, { reveal = true; engine?.requestSuggestion() }, { typing = !typing }, ::end)
        }
    }
}

@Composable
private fun Empty(v: SessionView, ptt: Boolean) = Column(Modifier.fillMaxWidth().padding(top = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    when {
        v.state == SessionState.INITIALIZING -> Text("Preparando los modelos…", style = MaterialTheme.typography.headlineSmall)
        v.microphoneOpen -> {
            Text(if (ptt) "Mantén pulsado el botón mientras hablan." else "Te escucho. Acerca el teléfono a quien habla.", style = MaterialTheme.typography.headlineSmall)
            Note("Lo que se diga aparecerá aquí con su traducción.")
        }
    }
}

@Composable
private fun StatusBar(v: SessionView, loading: String?, device: String?, silenced: Boolean, end: () -> Unit) {
    val level by animateFloatAsState(if (v.microphoneOpen) v.level else 0f, label = "nivel")
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(12.dp), shape = CircleShape, color = if (v.microphoneOpen && !silenced) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant) {}
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(loading ?: v.state.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    when { silenced -> "Android silenció el micrófono (llamada u otra app)"; v.microphoneOpen -> "Micrófono abierto" + (device?.let { " · $it" } ?: ""); else -> "Micrófono cerrado" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (v.processing || v.state == SessionState.INITIALIZING) CircularProgressIndicator(Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp)
            TextButton(end) { Text("Finalizar", color = MaterialTheme.colorScheme.error) }
        }
        LinearProgressIndicator({ level }, Modifier.fillMaxWidth().padding(top = 6.dp).semantics { contentDescription = "Nivel del micrófono" }, drawStopIndicator = {}, gapSize = 0.dp)
    }
}

@Composable
private fun SuggestionCard(s: Suggestion, v: SessionView, assist: AssistLevel, reveal: Boolean, onReveal: () -> Unit, onRepeat: () -> Unit, onSpeak: (Suggestion) -> Unit) {
    val full = reveal || s.hasSlot || s.choice || s.requiresDecision || assist == AssistLevel.FULL || assist == AssistLevel.CORRECTION || assist == AssistLevel.INDEPENDENT || v.turns.lastOrNull()?.speaker == Speaker.USER
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                s.requiresDecision -> Text("Esta respuesta la decides tú. Para ganar tiempo:", style = MaterialTheme.typography.labelLarge)
                s.choice -> Text("Elige tu respuesta", style = MaterialTheme.typography.labelLarge)
                s.hasSlot -> Text("Completa tú la frase", style = MaterialTheme.typography.labelLarge)
                !full && assist == AssistLevel.KEYWORDS -> Text("Palabras clave", style = MaterialTheme.typography.labelLarge)
                !full -> Text("Pista", style = MaterialTheme.typography.labelLarge)
                else -> Text("Puedes decir", style = MaterialTheme.typography.labelLarge)
            }
            Text(
                when { full -> s.text; assist == AssistLevel.KEYWORDS -> TextTools.keywords(s.text).joinToString(" · ").ifEmpty { "…" }; else -> TextTools.hint(s.text) },
                Modifier.semantics { if (v.suggestionComplete) liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineSmall,
            )
            if (s.meaning.isNotEmpty() && (full || assist == AssistLevel.HINTS)) Text(s.meaning, style = MaterialTheme.typography.bodyLarge)
            if (s.hasSlot) Text("Puedes añadir este dato en Ajustes para que la IA lo use.", style = MaterialTheme.typography.bodySmall)
            if (s.unverified.isNotEmpty() && full) Text("Comprueba antes de decirlo: ${s.unverified.joinToString()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (full) FilledTonalButton(onRepeat, enabled = v.suggestionComplete && !s.hasSlot) { Text(if (s.choice) "Oír" else "Repetir") } else FilledTonalButton(onReveal) { Text("Mostrar frase") }
            }
            if (full) v.alternatives.forEach { a ->
                Column {
                    Text(a.style.label, style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(a.text); Text(a.meaning, style = MaterialTheme.typography.bodySmall) }
                        TextButton({ onSpeak(a) }) { Text("Oír") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Controls(app: App, v: SessionView, mic: MicChoice, ptt: Boolean, mode: SessionMode, ready: Boolean, onSuggest: () -> Unit, onType: () -> Unit, end: () -> Unit) {
    val engine by app.session.engine.collectAsState()
    var micMenu by remember { mutableStateOf(false) }
    Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ptt && v.state.active) {
            var down by remember { mutableStateOf(false) }
            Surface(
                Modifier.fillMaxWidth().heightIn(min = 72.dp)
                    .semantics { contentDescription = if (down) "Escuchando. Toca para terminar" else "Escuchar"; onClick { down = !down; engine?.setTalking(down); true } }
                    .pointerInput(engine) { detectTapGestures(onPress = { down = true; engine?.setTalking(true); tryAwaitRelease(); down = false; engine?.setTalking(false) }) },
                shape = MaterialTheme.shapes.large, color = if (down) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            ) { Box(contentAlignment = Alignment.Center) { Text(if (down) "Suelta para terminar" else "Mantén pulsado para escuchar", Modifier.padding(20.dp), style = MaterialTheme.typography.titleMedium) } }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(v.nextIsUser, { engine?.markNextAsUser(!v.nextIsUser) }, { Text("Voy a hablar yo") }, enabled = v.state.active)
            AssistChip({ micMenu = true }, { Text("Micrófono") }, enabled = ready)
            AssistChip(onType, { Text("Escribir") }, enabled = ready)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val stopped = v.state == SessionState.PAUSED || v.state == SessionState.RECOVERABLE_ERROR
            when {
                v.state == SessionState.RECOVERABLE_ERROR && !ready -> Button(end, Modifier.weight(1f).heightIn(min = 56.dp)) { Text("Volver") }
                stopped -> Button({ engine?.resume() }, Modifier.weight(1f).heightIn(min = 56.dp)) { Text(if (v.state == SessionState.PAUSED) "Reanudar" else "Reintentar") }
                else -> OutlinedButton({ engine?.pause() }, Modifier.weight(1f).heightIn(min = 56.dp), enabled = v.state.active) { Text("Pausar") }
            }
            if (mode != SessionMode.INTERPRETER && mode != SessionMode.REVERSE)
                Button(onSuggest, Modifier.weight(1f).heightIn(min = 56.dp), enabled = v.state.active && !v.processing, colors = ButtonDefaults.buttonColors()) { Text("Sugerir") }
        }
    }
    if (micMenu) androidx.compose.material3.AlertDialog({ micMenu = false }, confirmButton = { TextButton({ micMenu = false }) { Text("Cerrar") } }, title = { Text("Micrófono") }, text = {
        Column { MicChoice.entries.forEach { c -> FilterChip(c == mic, { micMenu = false; app.session.changeMicrophone(c) }, { Text(c.label) }) } }
    })
}
