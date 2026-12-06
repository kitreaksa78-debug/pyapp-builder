package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val PoolDarkColorScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color(0xFF002110),
    primaryContainer = Color(0xFF0A3823),
    onPrimaryContainer = Color(0xFF9DF7C0),
    secondary = CyanAccent,
    onSecondary = Color(0xFF002026),
    secondaryContainer = Color(0xFF0B353F),
    onSecondaryContainer = Color(0xFF9BF0FF),
    tertiary = AmberWarning,
    onTertiary = Color(0xFF281A00),
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = FeltSurface,
    onSurface = TextPrimary,
    surfaceVariant = FeltSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    outline = FeltCardBorder,
    error = CoralDanger,
    onError = Color(0xFF2D0000)
)

@Composable
fun PoolAimAssistTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = PoolDarkColorScheme,
        typography = Typography,
        content = content
    )
}
