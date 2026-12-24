package com.speakassist.ai

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class UiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun fresh() { rule.runOnUiThread { rule.activity.app.settings.update { it.copy(captureConsent = false) } } }

    @Test fun recorridoPorLasPantallas() {
        rule.onNodeWithText("Entiendo y acepto").performScrollTo().performClick()
        rule.onNodeWithText("Copiloto").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Frases de emergencia").performScrollTo().performClick()
        rule.onNodeWithText("Necesito ayuda, por favor.").performScrollTo().performClick()
        rule.onAllNodesWithText("I need help, please.")[0].performScrollTo().assertIsDisplayed()
        back()
        rule.onNodeWithText("Modelos").performClick()
        rule.onNodeWithText("Whisper Tiny").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Aprender").performClick()
        rule.onNodeWithText("Progreso").performClick()
        rule.onNodeWithText("0 min de práctica").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Ajustes").performClick()
        rule.onNodeWithText("Diagnóstico del dispositivo").performScrollTo().performClick()
        rule.onNodeWithText("Probar Whisper").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Ejecutar pruebas").performScrollTo().assertIsDisplayed()
        back()
        rule.onNodeWithText("Información y licencias").performScrollTo().performClick()
        rule.onNodeWithText("Modelos").assertIsDisplayed()
    }

    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
}
