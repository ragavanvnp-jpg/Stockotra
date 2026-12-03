package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val StockoraShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

fun parseBrandAccentOrDefault(hex: String?, fallback: Color = ElectricBlue): Color {
    if (hex.isNullOrBlank()) return fallback
    return try {
        val clean = hex.trim().removePrefix("#")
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
    darkTheme: Boolean = isSystemInDarkTheme(),
    companyAccentHex: String? = null,
    content: @Composable () -> Unit
) {
    val dynamicPrimary = if (darkTheme) {
        ElectricBlueDarkTheme
    } else {
        parseBrandAccentOrDefault(companyAccentHex, ElectricBlue)
    }

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = dynamicPrimary,
            onPrimary = Color.White,
            primaryContainer = RoyalBlue,
            onPrimaryContainer = ElectricBlueLight,
            secondary = OrangeDarkTheme,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFF431E0E),
            onSecondaryContainer = OrangeSoft,
            tertiary = EmeraldSuccess,
            background = DarkBackground,
            onBackground = DarkTextPrimary,
            surface = DarkSurface,
            onSurface = DarkTextPrimary,
            surfaceVariant = DarkSurfaceElevated,
            onSurfaceVariant = DarkTextMuted,
            outline = DarkBorder,
            error = CrimsonDanger,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = dynamicPrimary,
            onPrimary = Color.White,
            primaryContainer = ElectricBlueLight,
            onPrimaryContainer = RoyalBlue,
            secondary = PremiumOrange,
            onSecondary = Color.White,
            secondaryContainer = OrangeSoft,
            onSecondaryContainer = Color(0xFF7C2D12),
            tertiary = EmeraldSuccess,
            background = PlatinumWhite,
            onBackground = GraphiteGrey,
            surface = SurfaceWhite,
            onSurface = GraphiteGrey,
            surfaceVariant = SurfaceMuted,
            onSurfaceVariant = SlateTextMuted,
            outline = SlateBorder,
            error = CrimsonDanger,
            onError = Color.White
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StockoraTypography,
        shapes = StockoraShapes,
        content = content
    )
}
