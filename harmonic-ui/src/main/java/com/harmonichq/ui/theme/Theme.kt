package com.harmonichq.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val Colors = darkColorScheme(
    primary = HarmonicColors.Primary,
    onPrimary = HarmonicColors.OnPrimary,
    secondaryContainer = HarmonicColors.NavIndicator,
    onSecondaryContainer = HarmonicColors.Primary,
    background = HarmonicColors.Canvas,
    onBackground = HarmonicColors.Ink,
    surface = HarmonicColors.Canvas,
    onSurface = HarmonicColors.Ink,
    surfaceVariant = HarmonicColors.Surface,
    onSurfaceVariant = HarmonicColors.Meta,
    surfaceContainer = HarmonicColors.Surface,
    surfaceContainerHigh = HarmonicColors.Rail,
    outline = HarmonicColors.Rule,
    outlineVariant = HarmonicColors.Rule,
    error = HarmonicColors.GlucoseLow,
    onError = HarmonicColors.OnLow,
    scrim = HarmonicColors.Scrim,
)

private val Type = Typography(
    titleLarge = HarmonicType.Title,
    titleMedium = HarmonicType.PanelTitle,
    bodyLarge = HarmonicType.Body,
    bodyMedium = HarmonicType.Secondary,
    labelLarge = HarmonicType.Button,
    labelMedium = HarmonicType.Tab,
    labelSmall = HarmonicType.Label,
)

/** Harmonic's look: Material 3 components in Harmonic's colours and Inter, dark only. */
@Composable
fun HarmonicTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = Type, content = content)
}
