package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

// STOCKORA Official Royal Indigo Brand Palette
val RoyalNavy = Color(0xFF20264D)
val RoyalNavySoft = Color(0xFF2A3264)
val IndigoBlue = Color(0xFF5367D9)
val IndigoBluePressed = Color(0xFF4254C2)
val IndigoContainerLight = Color(0xFFE8ECFC)
val IndigoContainerDark = Color(0xFF2B3569)
val SkyCyan = Color(0xFF63C5DA)
val SkyCyanTextLight = Color(0xFF0E687B)
val SkyCyanContainerLight = Color(0xFFE3F6FA)
val SkyCyanContainerDark = Color(0xFF1B3B4D)

// Light Mode Surface & Text Hierarchy
val RoyalLightBg = Color(0xFFF3F4FA)
val RoyalLightSurface = Color(0xFFFFFFFF)
val RoyalLightCard = Color(0xFFFFFFFF)
val RoyalLightElevated = Color(0xFFEBEFF8)
val RoyalLightTextPrimary = Color(0xFF20264D)
val RoyalLightTextSecondary = Color(0xFF596174)
val RoyalLightBorder = Color(0xFFE1E5F0)
val RoyalLightBorderSubtle = Color(0xFFD4DAE8)
val RoyalLightDisabled = Color(0xFFA8AEC0)

// Dark Mode Surface & Text Hierarchy
val RoyalDarkBg = Color(0xFF171B2E)
val RoyalDarkSurface = Color(0xFF252B45)
val RoyalDarkCard = Color(0xFF30385E)
val RoyalDarkElevated = Color(0xFF39426E)
val RoyalDarkTextPrimary = Color(0xFFFFFFFF)
val RoyalDarkTextSecondary = Color(0xFFD5D9EB)
val RoyalDarkBorder = Color(0xFF414A6B)
val RoyalDarkBorderSubtle = Color(0xFF343C5B)
val RoyalDarkDisabled = Color(0xFF858DA8)

// Status Colors (Light & Dark accessible variants)
val StatusSuccess = Color(0xFF229B72)
val StatusSuccessLightText = Color(0xFF167454)
val StatusSuccessLightBg = Color(0xFFE8F7F2)
val StatusSuccessDarkText = Color(0xFF5CE0B3)
val StatusSuccessDarkBg = Color(0xFF16362F)

val StatusWarning = Color(0xFFE6A23C)
val StatusWarningLightText = Color(0xFF9E630B)
val StatusWarningLightBg = Color(0xFFFDF4E6)
val StatusWarningDarkText = Color(0xFFF3BE6B)
val StatusWarningDarkBg = Color(0xFF382B19)

val StatusError = Color(0xFFD9534F)
val StatusErrorLightText = Color(0xFFB3322E)
val StatusErrorLightBg = Color(0xFFFBECEB)
val StatusErrorDarkText = Color(0xFFF18A87)
val StatusErrorDarkBg = Color(0xFF3B1E24)

val StatusInfo = Color(0xFF3988D8)
val StatusInfoLightText = Color(0xFF1E63A8)
val StatusInfoLightBg = Color(0xFFEAF3FC)
val StatusInfoDarkText = Color(0xFF7BB8F5)
val StatusInfoDarkBg = Color(0xFF1A2E4C)

@Composable
fun isStockoraLightTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() > 0.5f

@Composable
fun stockoraHighlightTextColor(): Color =
    if (isStockoraLightTheme()) IndigoBlue else SkyCyan

@Composable
fun stockoraAccentSubtextColor(): Color =
    if (isStockoraLightTheme()) IndigoBluePressed else SkyCyan

@Composable
fun stockoraSecondaryAccentColor(): Color =
    if (isStockoraLightTheme()) SkyCyanTextLight else SkyCyan

@Composable
fun stockoraSecondaryChipBg(): Color =
    if (isStockoraLightTheme()) SkyCyanContainerLight else SkyCyanContainerDark

@Composable
fun stockoraIndigoBannerBg(): Color =
    if (isStockoraLightTheme()) IndigoContainerLight else IndigoContainerDark

@Composable
fun stockoraPrimaryActionColor(): Color = IndigoBlue

@Composable
fun stockoraSuccessColor(): Color =
    if (isStockoraLightTheme()) StatusSuccessLightText else StatusSuccessDarkText

@Composable
fun stockoraSuccessBg(): Color =
    if (isStockoraLightTheme()) StatusSuccessLightBg else StatusSuccessDarkBg

@Composable
fun stockoraWarningColor(): Color =
    if (isStockoraLightTheme()) StatusWarningLightText else StatusWarningDarkText

@Composable
fun stockoraWarningBg(): Color =
    if (isStockoraLightTheme()) StatusWarningLightBg else StatusWarningDarkBg

@Composable
fun stockoraDangerColor(): Color =
    if (isStockoraLightTheme()) StatusErrorLightText else StatusErrorDarkText

@Composable
fun stockoraDangerBg(): Color =
    if (isStockoraLightTheme()) StatusErrorLightBg else StatusErrorDarkBg

@Composable
fun stockoraInfoColor(): Color =
    if (isStockoraLightTheme()) StatusInfoLightText else StatusInfoDarkText

@Composable
fun stockoraInfoBg(): Color =
    if (isStockoraLightTheme()) StatusInfoLightBg else StatusInfoDarkBg

@Composable
fun stockoraDisabledColor(): Color =
    if (isStockoraLightTheme()) RoyalLightDisabled else RoyalDarkDisabled
