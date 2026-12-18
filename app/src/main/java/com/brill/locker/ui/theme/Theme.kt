package com.brill.locker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LockerColorScheme = lightColorScheme(
    primary = LockerMainPink,
    onPrimary = Color.White,
    secondary = LockerLightPink,
    onSecondary = Color.White,
    tertiary = LockerTextSecondary,
    onTertiary = Color.White,
    background = LockerBackground,
    onBackground = LockerTextPrimary,
    surface = LockerBackground,
    onSurface = LockerTextPrimary,
    surfaceVariant = Color.White,
    onSurfaceVariant = LockerTextSecondary
)

@Composable
fun LockerTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = LockerColorScheme,
        typography = Typography,
        content = content
    )
}
