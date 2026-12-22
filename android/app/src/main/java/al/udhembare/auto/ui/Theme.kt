package al.udhembare.auto.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import al.udhembare.auto.ev.ThemeMode

val BrandBlue = Color(0xFF0758D6)
val BrandBlueLight = Color(0xFF4C8DF6)
val BrandNavy = Color(0xFF0F2540)
val EvGreen = Color(0xFF10B981)
val EvGreenDark = Color(0xFF059669)
val EvAmber = Color(0xFFF59E0B)
val EvRed = Color(0xFFEF4444)
val EvPurple = Color(0xFF7C3AED)

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0ECFF),
    onPrimaryContainer = Color(0xFF0A2E6E),
    secondary = EvGreenDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    background = Color(0xFFF3F6FB),
    onBackground = BrandNavy,
    surface = Color.White,
    onSurface = BrandNavy,
    surfaceVariant = Color(0xFFE9EFF7),
    onSurfaceVariant = Color(0xFF4B5F78),
    outline = Color(0xFFD0DAE8),
    outlineVariant = Color(0xFFE4EBF3),
    error = EvRed,
)

private val DarkColors = darkColorScheme(
    primary = BrandBlueLight,
    onPrimary = Color(0xFF061B3A),
    primaryContainer = Color(0xFF133364),
    onPrimaryContainer = Color(0xFFD7E6FF),
    secondary = EvGreen,
    onSecondary = Color(0xFF022C22),
    secondaryContainer = Color(0xFF0D4434),
    onSecondaryContainer = Color(0xFFD1FAE5),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFE7EEF8),
    surface = Color(0xFF131C2E),
    onSurface = Color(0xFFE7EEF8),
    surfaceVariant = Color(0xFF1D2940),
    onSurfaceVariant = Color(0xFFA0B0C6),
    outline = Color(0xFF2D3C58),
    outlineVariant = Color(0xFF1E2B42),
    error = Color(0xFFF87171),
)

@Composable
fun UdhembareTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        content = content,
    )
}

fun socColor(soc: Double, reserve: Double = 15.0): Color = when {
    soc < reserve + 5.0 -> EvRed
    soc < 30.0 -> EvAmber
    else -> EvGreen
}

fun powerTierColor(powerKw: Double): Color = when {
    powerKw >= 150.0 -> EvPurple
    powerKw >= 50.0 -> BrandBlue
    powerKw >= 22.0 -> EvGreen
    powerKw > 0.0 -> EvAmber
    else -> Color(0xFF64748B)
}

fun powerTierLabel(powerKw: Double): String = when {
    powerKw >= 150.0 -> "Ultra"
    powerKw >= 50.0 -> "Shpejtë"
    powerKw >= 22.0 -> "Mesatar"
    powerKw > 0.0 -> "Ngadaltë"
    else -> "kW ?"
}
