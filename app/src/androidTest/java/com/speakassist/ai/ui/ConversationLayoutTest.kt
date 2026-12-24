package com.speakassist.ai.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.speakassist.ai.data.ThemeChoice
import com.speakassist.core.AssistLevel
import com.speakassist.core.Language
import com.speakassist.core.SessionState
import com.speakassist.core.SessionView
import com.speakassist.core.Speaker
import com.speakassist.core.Suggestion
import com.speakassist.core.Turn
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** La traducción de lo último que se oyó debe quedar entera a la vista, haya la ayuda que haya debajo. */
class ConversationLayoutTest {
    @get:Rule val rule = createComposeRule()

    private val translation = "Tengo un problema con mi computadora: no enciende desde ayer por la mañana y mañana tengo que entregar un trabajo importante."
    private val history = List(6) { Turn(it + 1L, if (it % 2 == 0) Speaker.OTHER else Speaker.USER, Language.EN, "Earlier sentence number $it in this conversation.", "Frase anterior número $it de esta conversación.") }
    private val heard = Turn(50, Speaker.OTHER, Language.EN, "I have a problem with my computer: it has not turned on since yesterday morning and I have to deliver an important assignment tomorrow.")
    private val suggestion = Suggestion("Oh no, that sounds stressful. Did you check the power cable and try another outlet?", "Oh no, qué estrés. ¿Revisaste el cable de corriente y probaste otro enchufe?")
    private val others = listOf(
        Suggestion("Did you check the cable?", "¿Revisaste el cable?", Suggestion.Style.SHORT),
        Suggestion("I would recommend checking the power supply before anything else.", "Recomendaría revisar la fuente de alimentación antes que nada.", Suggestion.Style.PROFESSIONAL),
    )

    private var view by mutableStateOf(SessionView(state = SessionState.LISTENING, microphoneOpen = true, turns = history))

    private fun show(fontScale: Float = 1f) = rule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            // Espacio que queda en un teléfono de 6,67" entre la barra superior y los botones.
            SpeakAssistTheme(ThemeChoice.LIGHT) { Surface { Box(Modifier.requiredSize(390.dp, 600.dp).testTag("todo")) { ConversationBody(view, Language.EN, AssistLevel.FULL, false, null, false, {}, {}, {}) } } }
        }
    }

    private fun arrive(s: Suggestion = suggestion) {
        view = view.copy(turns = history + heard); rule.waitForIdle()
        view = view.copy(suggestion = s, suggestionComplete = true, alternatives = others); rule.waitForIdle()
        // La traducción llega por separado, sin que cambie el número de frases.
        view = view.copy(turns = history + heard.copy(translation = translation)); rule.waitForIdle()
    }

    private fun assertTranslationFullyVisible(shot: String) {
        rule.waitForIdle()
        val out = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "$shot.png")
        out.outputStream().use { rule.onNodeWithTag("todo").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        val t = rule.onNodeWithText(translation).getUnclippedBoundsInRoot()
        val area = rule.onNodeWithTag("conversacion").getUnclippedBoundsInRoot()
        val help = rule.onNodeWithTag("ayuda").getUnclippedBoundsInRoot()
        assertTrue("traducción $t fuera de $area", t.top >= area.top && t.bottom <= area.bottom)
        assertTrue("la ayuda $help tapa la traducción $t", t.bottom <= help.top)
    }

    @Test fun laSugerenciaNoTapaLaTraduccion() { show(); arrive(); assertTranslationFullyVisible("normal") }

    @Test fun tampocoConLasAlternativasAbiertas() {
        show(); arrive()
        rule.onNodeWithText("Otras formas").performScrollTo().performClick()
        assertTranslationFullyVisible("alternativas")
        rule.onNodeWithText(others.last().text).performScrollTo().assertIsDisplayed()
    }

    @Test fun tampocoConLetraGrandeYAviso() { show(1.3f); view = view.copy(notice = "Auriculares desconectados. Continúo con el micrófono del teléfono."); arrive(); assertTranslationFullyVisible("letra-grande") }

    @Test fun lasOpcionesParaElegirSeVenSinTocarNada() {
        show(); arrive(suggestion.copy(choice = true))
        rule.onNodeWithText(others.first().text).performScrollTo().assertIsDisplayed()
        assertTranslationFullyVisible("elegir")
    }
}
