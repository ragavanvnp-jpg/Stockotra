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

private val LegacyAccentHexes = setOf("2563EB", "0F2D6B", "FF6B2C", "059669", "7C3AED")

fun parseBrandAccentOrDefault(hex: String?, fallback: Color = LemonYellow): Color {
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
    val accent = parseBrandAccentOrDefault(companyAccentHex, LemonYellow)
    val onAccent = if (accent.luminance() > 0.45f) CharcoalBlack else TextWhite

    val colorScheme = if (darkTheme) {
        darkColorScheme(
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
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = LemonSoftOnLight,
            onPrimaryContainer = CharcoalBlack,
            secondary = ElectricLavenderDeep,
            onSecondary = PureWhite,
            secondaryContainer = LavenderSoftOnLight,
            onSecondaryContainer = LavenderTextOnLight,
            tertiary = EmeraldTextOnLight,
            onTertiary = PureWhite,
            tertiaryContainer = EmeraldSoftOnLight,
            onTertiaryContainer = EmeraldTextOnLight,
            background = LightGreyBg,
            onBackground = CharcoalTextPrimary,
            surface = LightGreySurface,
            onSurface = CharcoalTextPrimary,
            surfaceVariant = LightGreyElevated,
            onSurfaceVariant = CharcoalTextSecondary,
            surfaceContainerLowest = PureWhite,
            surfaceContainerLow = LightGreyCard,
            surfaceContainer = PureWhite,
            surfaceContainerHigh = LightGreyBg,
            surfaceContainerHighest = LightGreyElevated,
            outline = LightBorder,
            outlineVariant = LightBorderSubtle,
            error = CrimsonTextOnLight,
            onError = PureWhite,
            errorContainer = CrimsonSoftOnLight,
            onErrorContainer = CrimsonTextOnLight
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StockoraTypography,
        shapes = StockoraShapes,
        content = content
    )
}
