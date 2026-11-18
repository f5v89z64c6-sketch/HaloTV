package com.ambilight.tv.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NightColorScheme = darkColorScheme(
    primary = HaloCyan,
    onPrimary = NightBackground,
    secondary = HaloViolet,
    tertiary = HaloAmber,
    background = NightBackground,
    onBackground = NightText,
    surface = NightBackground,
    onSurface = NightText,
    surfaceVariant = NightCard,
    onSurfaceVariant = NightTextSecondary,
    outline = NightOutline
)

/** Thème unique, toujours sombre (une TV se regarde dans le noir). */
@Composable
fun TVAmbilightTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NightColorScheme,
        typography = Typography,
        content = content
    )
}
