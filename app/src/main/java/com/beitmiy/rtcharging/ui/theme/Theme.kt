package com.beitmiy.rtcharging.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Miuix 风格调色板
private val MiuixBackground = Color(0xFFF5F5F7)
private val MiuixSurface = Color(0xFFFFFFFF)
private val MiuixSurfaceVariant = Color(0xFFEFEFF1)
private val MiuixPrimary = Color(0xFF5B8DEF)
private val MiuixOnPrimary = Color.White
private val MiuixPrimaryContainer = Color(0xFFDCE6FF)
private val MiuixOnPrimaryContainer = Color(0xFF1A3A6E)
private val MiuixSecondary = Color(0xFF8B6FD4)
private val MiuixOnSecondary = Color.White
private val MiuixSecondaryContainer = Color(0xFFE8E0F8)
private val MiuixOnSecondaryContainer = Color(0xFF3D2D6E)
private val MiuixOnSurface = Color(0xFF1C1C1E)
private val MiuixOnSurfaceVariant = Color(0xFF6B6B6B)
private val MiuixOutline = Color(0xFFD0D0D4)
private val MiuixError = Color(0xFFE53935)
private val MiuixErrorContainer = Color(0xFFFFDAD6)
private val MiuixOnErrorContainer = Color(0xFF410002)

private val MiuixColorScheme = lightColorScheme(
    primary = MiuixPrimary,
    onPrimary = MiuixOnPrimary,
    primaryContainer = MiuixPrimaryContainer,
    onPrimaryContainer = MiuixOnPrimaryContainer,
    secondary = MiuixSecondary,
    onSecondary = MiuixOnSecondary,
    secondaryContainer = MiuixSecondaryContainer,
    onSecondaryContainer = MiuixOnSecondaryContainer,
    background = MiuixBackground,
    surface = MiuixSurface,
    surfaceVariant = MiuixSurfaceVariant,
    onSurface = MiuixOnSurface,
    onSurfaceVariant = MiuixOnSurfaceVariant,
    outline = MiuixOutline,
    error = MiuixError,
    errorContainer = MiuixErrorContainer,
    onErrorContainer = MiuixOnErrorContainer,
)

@Composable
fun RTChargingTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = MiuixColorScheme,
        shapes = MaterialTheme.shapes.copy(
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(28.dp),
            extraLarge = RoundedCornerShape(36.dp),
        ),
        content = content,
    )
}
