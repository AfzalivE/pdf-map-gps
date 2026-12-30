package com.pdfmapgps.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val PineTeal = Color(0xFF0F5C6E)
val PineTealLight = Color(0xFF4CA3B6)
val PineTealContainer = Color(0xFFCDEAF0)
val OnPineTealContainer = Color(0xFF042A33)

val Terracotta = Color(0xFFD95D39)
val TerracottaContainer = Color(0xFFFFDBD0)
val OnTerracottaContainer = Color(0xFF3D1105)

val ForestGreen = Color(0xFF2E7D32)
val GpsBlue = Color(0xFF1A73E8)
val WarningAmber = Color(0xFFE68A00)

private val LightColors = lightColorScheme(
    primary = PineTeal,
    onPrimary = Color.White,
    primaryContainer = PineTealContainer,
    onPrimaryContainer = OnPineTealContainer,
    secondary = Terracotta,
    onSecondary = Color.White,
    secondaryContainer = TerracottaContainer,
    onSecondaryContainer = OnTerracottaContainer,
    background = Color(0xFFF6F7F5),
    onBackground = Color(0xFF191C1B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF191C1B),
    surfaceVariant = Color(0xFFE6ECEA),
    onSurfaceVariant = Color(0xFF414947)
)

private val DarkColors = darkColorScheme(
    primary = PineTealLight,
    onPrimary = Color(0xFF003640),
    primaryContainer = Color(0xFF0A4A59),
    onPrimaryContainer = Color(0xFFCDEAF0),
    secondary = Color(0xFFFFB59D),
    onSecondary = Color(0xFF5D1906),
    secondaryContainer = Color(0xFF7D2B13),
    onSecondaryContainer = Color(0xFFFFDBD0),
    background = Color(0xFF111516),
    onBackground = Color(0xFFE2E6E5),
    surface = Color(0xFF181E20),
    onSurface = Color(0xFFE2E6E5),
    surfaceVariant = Color(0xFF263033),
    onSurfaceVariant = Color(0xFFBFC9C6)
)

@Composable
fun PdfMapGpsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
