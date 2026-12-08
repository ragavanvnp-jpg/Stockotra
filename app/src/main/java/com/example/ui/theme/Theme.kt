package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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

private val LegacyAccentHexes = setOf(
    "2563EB", "0F2D6B", "FF6B2C", "059669", "7C3AED",
    "FFF21A", "A66BFF", "171717"
)

fun parseBrandAccentOrDefault(hex: String?, fallback: Color = IndigoBlue): Color {
    if (hex.isNullOrBlank()) return fallback
    val clean = hex.trim().removePrefix("#").uppercase()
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
    darkTheme: Boolean = false,
    companyAccentHex: String? = null,
    content: @Composable () -> Unit
) {
    val accent = parseBrandAccentOrDefault(companyAccentHex, IndigoBlue)
    val onAccent = if (accent.luminance() > 0.55f) RoyalNavy else Color.White

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = IndigoContainerDark,
            onPrimaryContainer = Color(0xFFE3E7FC),
            secondary = SkyCyan,
            onSecondary = RoyalNavy,
            secondaryContainer = SkyCyanContainerDark,
            onSecondaryContainer = Color(0xFFBFEFF8),
            tertiary = StatusSuccessDarkText,
            onTertiary = RoyalDarkBg,
            tertiaryContainer = StatusSuccessDarkBg,
            onTertiaryContainer = StatusSuccessDarkText,
            background = RoyalDarkBg,
            onBackground = RoyalDarkTextPrimary,
            surface = RoyalDarkSurface,
            onSurface = RoyalDarkTextPrimary,
            surfaceVariant = RoyalDarkCard,
            onSurfaceVariant = RoyalDarkTextSecondary,
            surfaceContainerLowest = RoyalDarkBg,
            surfaceContainerLow = RoyalDarkSurface,
            surfaceContainer = RoyalDarkCard,
            surfaceContainerHigh = RoyalDarkElevated,
            surfaceContainerHighest = Color(0xFF424C7A),
            outline = RoyalDarkBorder,
            outlineVariant = RoyalDarkBorderSubtle,
            error = StatusErrorDarkText,
            onError = RoyalDarkBg,
            errorContainer = StatusErrorDarkBg,
            onErrorContainer = StatusErrorDarkText
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = IndigoContainerLight,
            onPrimaryContainer = RoyalNavy,
            secondary = SkyCyan,
            onSecondary = RoyalNavy,
            secondaryContainer = SkyCyanContainerLight,
            onSecondaryContainer = SkyCyanTextLight,
            tertiary = StatusSuccessLightText,
            onTertiary = Color.White,
            tertiaryContainer = StatusSuccessLightBg,
            onTertiaryContainer = StatusSuccessLightText,
            background = RoyalLightBg,
            onBackground = RoyalLightTextPrimary,
            surface = RoyalLightSurface,
            onSurface = RoyalLightTextPrimary,
            surfaceVariant = RoyalLightElevated,
            onSurfaceVariant = RoyalLightTextSecondary,
            surfaceContainerLowest = RoyalLightSurface,
            surfaceContainerLow = RoyalLightSurface,
            surfaceContainer = RoyalLightCard,
            surfaceContainerHigh = RoyalLightBg,
            surfaceContainerHighest = RoyalLightElevated,
            outline = RoyalLightBorder,
            outlineVariant = RoyalLightBorderSubtle,
            error = StatusErrorLightText,
            onError = Color.White,
            errorContainer = StatusErrorLightBg,
            onErrorContainer = StatusErrorLightText
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StockoraTypography,
        shapes = StockoraShapes,
        content = content
    )
}
