package com.speakassist.ai.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.speakassist.ai.data.ThemeChoice

private val Light = lightColorScheme(
    primary = Color(0xFF0F4C5C), onPrimary = Color.White, primaryContainer = Color(0xFFCDE7EE), onPrimaryContainer = Color(0xFF062A33),
    secondary = Color(0xFF4A6169), secondaryContainer = Color(0xFFDDE8EB), onSecondaryContainer = Color(0xFF17282D),
    tertiary = Color(0xFF9A4A1E), tertiaryContainer = Color(0xFFFFDFCF), onTertiaryContainer = Color(0xFF3A1602),
    background = Color(0xFFF7FAFA), onBackground = Color(0xFF162023), surface = Color(0xFFF7FAFA), onSurface = Color(0xFF162023),
    surfaceVariant = Color(0xFFE3EAEC), onSurfaceVariant = Color(0xFF465559), outline = Color(0xFF75858A), outlineVariant = Color(0xFFC6D1D4),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F5F6), surfaceContainer = Color(0xFFEAF0F1), surfaceContainerHigh = Color(0xFFE4EBED), surfaceContainerHighest = Color(0xFFDEE6E8),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8CD0E1), onPrimary = Color(0xFF00363F), primaryContainer = Color(0xFF124653), onPrimaryContainer = Color(0xFFCDE7EE),
    secondary = Color(0xFFB2C9D0), secondaryContainer = Color(0xFF33484F), onSecondaryContainer = Color(0xFFDDE8EB),
    tertiary = Color(0xFFFFB691), tertiaryContainer = Color(0xFF6B2F0C), onTertiaryContainer = Color(0xFFFFDFCF),
    background = Color(0xFF0E1517), onBackground = Color(0xFFDEE6E8), surface = Color(0xFF0E1517), onSurface = Color(0xFFDEE6E8),
    surfaceVariant = Color(0xFF3B484C), onSurfaceVariant = Color(0xFFBAC8CC), outline = Color(0xFF849296), outlineVariant = Color(0xFF3B484C),
    surfaceContainerLowest = Color(0xFF090F11), surfaceContainerLow = Color(0xFF151D20), surfaceContainer = Color(0xFF192225), surfaceContainerHigh = Color(0xFF232D30), surfaceContainerHighest = Color(0xFF2E383B),
)

private val Type = Typography().let { t ->
    t.copy(
        headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
        headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun SpeakAssistTheme(choice: ThemeChoice, content: @Composable () -> Unit) {
    val dark = when (choice) { ThemeChoice.SYSTEM -> isSystemInDarkTheme(); ThemeChoice.DARK -> true; ThemeChoice.LIGHT -> false }
    val view = LocalView.current
    SideEffect { (view.context as? Activity)?.window?.let { w -> WindowCompat.getInsetsController(w, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } } }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
}
