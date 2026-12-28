package com.brill.locker.ui.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import ui.feice.mochi.theme.MochiColorScheme
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.PaletteStyle
import ui.feice.mochi.theme.lightColorScheme

private val LockerColorScheme: MochiColorScheme by lazy(LazyThreadSafetyMode.PUBLICATION) {
    lightColorScheme(
        keyColor = LockerMainPink,
        style = PaletteStyle.Fidelity,
    ).copy(
        primary = LockerMainPink,
        onPrimary = Color.White,
        secondary = LockerLightPink,
        onSecondary = Color.White,
        secondaryContainer = LockerLightPink,
        onSecondaryContainer = Color.White,
        tertiary = LockerTextSecondary,
        onTertiary = Color.White,
        background = LockerBackground,
        onBackground = LockerTextPrimary,
        surface = LockerBackground,
        onSurface = LockerTextPrimary,
        surfaceVariant = Color.White,
        onSurfaceVariant = LockerTextSecondary,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFFFF7FA),
        surfaceContainer = LockerBackground,
        surfaceContainerHigh = Color(0xFFFFE4EC),
        surfaceContainerHighest = Color(0xFFFFD6E2),
    )
}

private val LockerTextSelectionColors = TextSelectionColors(
    handleColor = LockerMainPink,
    backgroundColor = LockerMainPink.copy(alpha = 0.28f),
)

@Composable
fun LockerTheme(
    content: @Composable () -> Unit,
) {
    MochiTheme(
        colors = LockerColorScheme,
        textStyles = LockerTextStyles,
    ) {
        CompositionLocalProvider(
            LocalTextSelectionColors provides LockerTextSelectionColors,
            content = content,
        )
    }
}
