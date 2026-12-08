package org.signalmap.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import org.signalmap.R

// Same identity as the web dashboard: ink, drafting-table grey, white plan sheets, survey teal.
val Ink = Color(0xFF1B1F3B)
val Ink2 = Color(0xFF4B5170)
val Teal = Color(0xFF0F766E)
val RecordRed = Color(0xFFC62828)
val Table = Color(0xFFE4E8EC)

/** Barlow: DIN-lineage grotesque, the lettering of engineering drawings. */
val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal), Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold), Font(R.font.barlow_bold, FontWeight.Bold),
)

private val Scheme = lightColorScheme(
    primary = Teal, onPrimary = Color.White, primaryContainer = Color(0xFFD6EFEB), onPrimaryContainer = Color(0xFF0B4F49),
    secondary = Ink, onSecondary = Color.White, secondaryContainer = Color(0xFFDDE1EA), onSecondaryContainer = Ink,
    background = Table, onBackground = Ink, surface = Table, onSurface = Ink,
    surfaceVariant = Color(0xFFE3E6EC), onSurfaceVariant = Ink2,
    outline = Color(0xFF8A90A6), outlineVariant = Color(0xFFD3D8E0),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF3F5F7), surfaceContainer = Color(0xFFEDF0F3),
    surfaceContainerHigh = Color(0xFFE6E9ED), surfaceContainerHighest = Color(0xFFDFE3E8),
    error = RecordRed, onError = Color.White, errorContainer = Color(0xFFFBE3E3), onErrorContainer = Color(0xFF5F1010),
)

private val Base = Typography()
private fun TextStyle.b() = copy(fontFamily = Barlow)
private val Type = Typography(
    displayLarge = Base.displayLarge.b(), displayMedium = Base.displayMedium.b(), displaySmall = Base.displaySmall.b(),
    headlineLarge = Base.headlineLarge.b(), headlineMedium = Base.headlineMedium.b(), headlineSmall = Base.headlineSmall.b(),
    titleLarge = Base.titleLarge.b().copy(fontWeight = FontWeight.Bold), titleMedium = Base.titleMedium.b(), titleSmall = Base.titleSmall.b(),
    bodyLarge = Base.bodyLarge.b(), bodyMedium = Base.bodyMedium.b(), bodySmall = Base.bodySmall.b(),
    labelLarge = Base.labelLarge.b(), labelMedium = Base.labelMedium.b(), labelSmall = Base.labelSmall.b(),
)

@Composable
fun SignalMapTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Scheme, typography = Type, content = content)
