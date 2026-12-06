package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

// STOCKORA Official Brand Palette — Lemon Yellow, Charcoal Black, Electric Lavender
val LemonYellow = Color(0xFFFFF21A)
val LemonYellowPressed = Color(0xFFE0D400)
val LemonYellowSoft = Color(0xFF2D2A0D)
val LemonYellowTint = Color(0xFFFFF66B)

val CharcoalBlack = Color(0xFF171717)
val CharcoalSurface = Color(0xFF1E1E1E)
val CharcoalCard = Color(0xFF242424)
val CharcoalElevated = Color(0xFF2C2C2C)
val CharcoalBorder = Color(0xFF383838)
val CharcoalBorderSubtle = Color(0xFF2E2E2E)

val ElectricLavender = Color(0xFFA66BFF)
val ElectricLavenderDeep = Color(0xFF7D3BF2)
val ElectricLavenderSoft = Color(0xFF291C3D)
val ElectricLavenderLight = Color(0xFFE5D0FF)

// Light Theme White & Light-Grey Enterprise Surfaces
val PureWhite = Color(0xFFFFFFFF)
val LightGreyBg = Color(0xFFF4F4F5)
val LightGreySurface = Color(0xFFFFFFFF)
val LightGreyCard = Color(0xFFFAFAFA)
val LightGreyElevated = Color(0xFFEEEEF1)
val LightBorder = Color(0xFFE4E4E7)
val LightBorderSubtle = Color(0xFFECECF0)

// Readable Text Hierarchy (Dark & Light)
val TextWhite = Color(0xFFFFFFFF)
val TextLightGrey = Color(0xFFD4D4D8)
val TextMutedGrey = Color(0xFFA1A1AA)
val CharcoalTextPrimary = Color(0xFF171717)
val CharcoalTextSecondary = Color(0xFF52525B)
val CharcoalTextMuted = Color(0xFF71717A)

// Light-Safe Semantic & Accent Containers
val LemonSoftOnLight = Color(0xFFFFFBE6)
val LemonTextOnLight = Color(0xFF7A6500)
val LavenderSoftOnLight = Color(0xFFF3EBFF)
val LavenderTextOnLight = Color(0xFF6D28D9)

// Semantic Status Colors (Dark & Light)
val EmeraldSuccess = Color(0xFF34D399)
val EmeraldSoft = Color(0xFF132D23)
val EmeraldOnSoft = Color(0xFF6EE7B7)
val EmeraldSoftOnLight = Color(0xFFECFDF5)
val EmeraldTextOnLight = Color(0xFF047857)

val AmberWarning = Color(0xFFFBBF24)
val AmberSoft = Color(0xFF2D220D)
val AmberOnSoft = Color(0xFFFDE68A)
val AmberSoftOnLight = Color(0xFFFFFBEB)
val AmberTextOnLight = Color(0xFFB45309)

val CrimsonDanger = Color(0xFFF87171)
val CrimsonSoft = Color(0xFF35191A)
val CrimsonOnSoft = Color(0xFFFCA5A5)
val CrimsonSoftOnLight = Color(0xFFFEF2F2)
val CrimsonTextOnLight = Color(0xFFB91C1C)

@Composable
fun isStockoraLightTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() > 0.5f

@Composable
fun stockoraHighlightTextColor(): Color =
    if (isStockoraLightTheme()) CharcoalBlack else LemonYellow

@Composable
fun stockoraAccentSubtextColor(): Color =
    if (isStockoraLightTheme()) LavenderTextOnLight else LemonYellow

@Composable
fun stockoraLavenderTextColor(): Color =
    if (isStockoraLightTheme()) LavenderTextOnLight else ElectricLavender

@Composable
fun stockoraLavenderChipBg(): Color =
    if (isStockoraLightTheme()) LavenderSoftOnLight else ElectricLavenderSoft

@Composable
fun stockoraLemonBannerBg(): Color =
    if (isStockoraLightTheme()) LemonSoftOnLight else LemonYellowSoft

@Composable
fun stockoraSuccessColor(): Color =
    if (isStockoraLightTheme()) EmeraldTextOnLight else EmeraldSuccess

@Composable
fun stockoraSuccessBg(): Color =
    if (isStockoraLightTheme()) EmeraldSoftOnLight else EmeraldSoft

@Composable
fun stockoraWarningColor(): Color =
    if (isStockoraLightTheme()) AmberTextOnLight else AmberWarning

@Composable
fun stockoraWarningBg(): Color =
    if (isStockoraLightTheme()) AmberSoftOnLight else AmberSoft

@Composable
fun stockoraDangerColor(): Color =
    if (isStockoraLightTheme()) CrimsonTextOnLight else CrimsonDanger

@Composable
fun stockoraDangerBg(): Color =
    if (isStockoraLightTheme()) CrimsonSoftOnLight else CrimsonSoft

