package com.sahil.offlinemessenger.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val SahilLightColorScheme = lightColorScheme(
    primary = SahilRoyalBlue,
    onPrimary = PureWhite,
    primaryContainer = SahilIceBlue,
    onPrimaryContainer = SahilDeepBlue,
    secondary = SahilSkyBlue,
    onSecondary = PureWhite,
    background = SoftCanvas,
    onBackground = SlateInk,
    surface = PureWhite,
    onSurface = SlateInk,
    surfaceVariant = SahilIceBlue,
    onSurfaceVariant = SlateMuted,
    outline = HairlineSlate
)

private val SahilTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun SahilOfflineMessengerTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = SahilLightColorScheme,
        typography = SahilTypography,
        content = content
    )
}
