package org.signalmap.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF14213D)
val Teal = Color(0xFF0F766E)
val RecordRed = Color(0xFFC62828)

private val Scheme = lightColorScheme(
    primary = Teal, onPrimary = Color.White, primaryContainer = Color(0xFFCDEEE9), onPrimaryContainer = Color(0xFF00201C),
    secondary = Ink, onSecondary = Color.White, secondaryContainer = Color(0xFFE2E7F0), onSecondaryContainer = Ink,
    background = Color(0xFFF5F6F8), onBackground = Ink, surface = Color(0xFFF5F6F8), onSurface = Ink,
    surfaceVariant = Color(0xFFE6E9EF), onSurfaceVariant = Color(0xFF4A5568),
    outline = Color(0xFF8A94A6), outlineVariant = Color(0xFFD7DCE3),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF1F4), surfaceContainer = Color(0xFFEAEDF1),
    surfaceContainerHigh = Color(0xFFE4E7EC), surfaceContainerHighest = Color(0xFFDEE2E8),
    error = RecordRed, onError = Color.White, errorContainer = Color(0xFFFDE8E8), onErrorContainer = Color(0xFF5F1010),
)

@Composable
fun SignalMapTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Scheme, content = content)
