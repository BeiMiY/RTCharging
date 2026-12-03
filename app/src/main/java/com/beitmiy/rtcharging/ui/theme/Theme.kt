package com.beitmiy.rtcharging.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Blue80 = Color(0xFF1A73E8)
private val Blue40 = Color(0xFF4A9EF5)

private val DarkColors = darkColorScheme(
    primary = Blue80,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0D47A1),
)

private val LightColors = lightColorScheme(
    primary = Blue80,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFBBDEFB),
)

@Composable
fun RTChargingTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
