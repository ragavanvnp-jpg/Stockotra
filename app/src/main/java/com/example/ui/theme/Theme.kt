package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

val StockoraShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val LegacyAccentHexes = setOf("2563EB", "0F2D6B", "FF6B2C", "059669", "7C3AED")

fun parseBrandAccentOrDefault(hex: String?, fallback: Color = LemonYellow): Color {
    if (hex.isNullOrBlank()) return fallback
    val clean = hex.trim().removePrefix("#").uppercase()
    // Automatically upgrade legacy palette hexes to the official Lemon Yellow identity
    if (clean in LegacyAccentHexes) return fallback
    return try {
        val value = when (clean.length) {
            6 -> ("FF$clean").toLong(16)
            8 -> clean.toLong(16)
            else -> return fallback
        }
        Color(value)
    } catch (_: Exception) {
        fallback
    }
}

@Composable
fun StockoraTheme(
    darkTheme: Boolean = true,
    companyAccentHex: String? = null,
    content: @Composable () -> Unit
) {
    val accent = parseBrandAccentOrDefault(companyAccentHex, LemonYellow)
    val onAccent = if (accent.luminance() > 0.45f) CharcoalBlack else TextWhite

    // Unified Charcoal Black (#171717), Lemon Yellow (#FFF21A), and Electric Lavender (#A66BFF) identity
    val colorScheme = darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = LemonYellowSoft,
        onPrimaryContainer = LemonYellow,
        secondary = ElectricLavender,
        onSecondary = CharcoalBlack,
        secondaryContainer = ElectricLavenderSoft,
        onSecondaryContainer = ElectricLavenderLight,
        tertiary = EmeraldSuccess,
        onTertiary = CharcoalBlack,
        tertiaryContainer = EmeraldSoft,
        onTertiaryContainer = EmeraldOnSoft,
        background = CharcoalBlack,
        onBackground = TextWhite,
        surface = CharcoalSurface,
        onSurface = TextWhite,
        surfaceVariant = CharcoalElevated,
        onSurfaceVariant = TextLightGrey,
        surfaceContainerLowest = CharcoalBlack,
        surfaceContainerLow = CharcoalSurface,
        surfaceContainer = CharcoalCard,
        surfaceContainerHigh = CharcoalElevated,
        surfaceContainerHighest = Color(0xFF333333),
        outline = CharcoalBorder,
        outlineVariant = CharcoalBorderSubtle,
        error = CrimsonDanger,
        onError = CharcoalBlack,
        errorContainer = CrimsonSoft,
        onErrorContainer = CrimsonOnSoft
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StockoraTypography,
        shapes = StockoraShapes,
        content = content
    )
}
