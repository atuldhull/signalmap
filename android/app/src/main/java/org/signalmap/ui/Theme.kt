package org.signalmap.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import org.signalmap.R

// Same identity as the web site and pitch deck: dark ink ground, warm off-white text, mint for measured / live.
// The plan is drawn like the web site's: brightness inverted (hues kept) and screened onto a navy sheet, so white
// paper becomes the sheet and dark lines become light. Ink is kept for anything drawn on a white background.
val Ink = Color(0xFF1B1F3B)
val PlanSheet = Color(0xFF151C30)
/** Inverts brightness and keeps hue: c + 255 − 2·luma, per channel. */
val PlanInvert = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
    0.402f, -1.174f, -0.228f, 0f, 255f,
    -0.598f, -0.174f, -0.228f, 0f, 255f,
    -0.598f, -1.174f, 0.772f, 0f, 255f,
    0f, 0f, 0f, 1f, 0f)))
val Night = Color(0xFF0D1220)
val Night2 = Color(0xFF131A2D)
val Night3 = Color(0xFF1B2340)
val Line = Color(0xFF283157)
val Paper = Color(0xFFEEE9DF)
val Mint = Color(0xFF62E3B5)
val Ink2 = Color(0xFF4B5170)
val Teal = Color(0xFF0F766E)
val RecordRed = Color(0xFFC62828)
val Table = Color(0xFFE4E8EC)

/** Barlow: DIN-lineage grotesque, the lettering of engineering drawings. */
val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal), Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold), Font(R.font.barlow_bold, FontWeight.Bold),
)

private val Scheme = darkColorScheme(
    primary = Mint, onPrimary = Night, primaryContainer = Color(0xFF173F37), onPrimaryContainer = Color(0xFFC9F5E4),
    secondary = Paper, onSecondary = Night, secondaryContainer = Night3, onSecondaryContainer = Paper,
    background = Night, onBackground = Paper, surface = Night, onSurface = Paper,
    surfaceVariant = Night3, onSurfaceVariant = Color(0xFFA6ACC2),
    outline = Color(0xFF5A6390), outlineVariant = Line,
    inverseSurface = Paper, inverseOnSurface = Night,
    surfaceContainerLowest = Color(0xFF0A0E1A), surfaceContainerLow = Night2, surfaceContainer = Color(0xFF161D33),
    surfaceContainerHigh = Night3, surfaceContainerHighest = Color(0xFF232C4D),
    error = Color(0xFFFF6B5E), onError = Night, errorContainer = Color(0xFF3A1820), onErrorContainer = Color(0xFFFFC9C3),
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
