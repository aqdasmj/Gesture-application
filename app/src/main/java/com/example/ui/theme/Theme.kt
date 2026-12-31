package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = ElectricAmber,
    onPrimary = OnElectricAmber,
    primaryContainer = ElectricAmberContainer,
    onPrimaryContainer = ElectricAmberBright,
    secondary = KineticTeal,
    onSecondary = OnKineticTeal,
    secondaryContainer = KineticTealContainer,
    onSecondaryContainer = KineticTealBright,
    tertiary = PocketIndigo,
    onTertiary = OnPocketIndigo,
    tertiaryContainer = PocketIndigoContainer,
    onTertiaryContainer = SlateTextPrimary,
    background = ObsidianBackground,
    onBackground = SlateTextPrimary,
    surface = ObsidianSurface,
    onSurface = SlateTextPrimary,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = SlateTextSecondary,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceElevated,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineVariant,
)

private val LightColorScheme = lightColorScheme(
    primary = LightAmber,
    onPrimary = LightSurface,
    primaryContainer = LightAmberContainer,
    onPrimaryContainer = OnLightAmberContainer,
    secondary = LightTeal,
    onSecondary = LightSurface,
    secondaryContainer = LightTealContainer,
    onSecondaryContainer = OnLightTealContainer,
    tertiary = LightIndigo,
    onTertiary = LightSurface,
    tertiaryContainer = LightIndigoContainer,
    onTertiaryContainer = OnLightIndigoContainer,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurfaceElevated,
    surfaceContainerHigh = LightOutlineVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
)

@Composable
fun FlickTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = FlickTypography,
        content = content,
    )
}
