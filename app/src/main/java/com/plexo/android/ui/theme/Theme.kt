package com.plexo.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = WifiCyan,
    onPrimary = DarkBackground,
    secondary = CellularViolet,
    onSecondary = DarkBackground,
    tertiary = CombinedEmerald,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnBackground,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceMuted,
    outline = DarkOutline,
    error = ErrorRose
)

private val LightColorScheme = lightColorScheme(
    primary = WifiCyanDark,
    onPrimary = LightSurface,
    secondary = CellularVioletDark,
    onSecondary = LightSurface,
    tertiary = CombinedEmerald,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnBackground,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceMuted,
    outline = LightOutline,
    error = ErrorRose
)

@Composable
fun PlexoTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = PlexoTypography,
        content = content
    )
}
