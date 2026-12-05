package com.goldrift.librora.core.design

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val BaselineTypography = Typography()

// Keep the standard 15 M3 styles clean for dense UI and supporting copy, while
// giving the 15 emphasized styles clear weight and tracking contrast for hero
// titles, section headers, and primary controls.
private val NormalTypography = BaselineTypography.copy(
    displayLargeEmphasized = BaselineTypography.displayLarge.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
    ),
    displayMediumEmphasized = BaselineTypography.displayMedium.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp,
    ),
    displaySmallEmphasized = BaselineTypography.displaySmall.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.25).sp,
    ),
    headlineLargeEmphasized = BaselineTypography.headlineLarge.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.25).sp,
    ),
    headlineMediumEmphasized = BaselineTypography.headlineMedium.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
    ),
    headlineSmallEmphasized = BaselineTypography.headlineSmall.copy(
        fontWeight = FontWeight.Bold,
    ),
    titleLargeEmphasized = BaselineTypography.titleLarge.copy(
        fontWeight = FontWeight.Bold,
    ),
    titleMediumEmphasized = BaselineTypography.titleMedium.copy(
        fontWeight = FontWeight.SemiBold,
    ),
    titleSmallEmphasized = BaselineTypography.titleSmall.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.1.sp,
    ),
    bodyLargeEmphasized = BaselineTypography.bodyLarge.copy(
        fontWeight = FontWeight.Medium,
    ),
    bodyMediumEmphasized = BaselineTypography.bodyMedium.copy(
        fontWeight = FontWeight.Medium,
    ),
    bodySmallEmphasized = BaselineTypography.bodySmall.copy(
        fontWeight = FontWeight.Medium,
    ),
    labelLargeEmphasized = BaselineTypography.labelLarge.copy(
        fontWeight = FontWeight.SemiBold,
    ),
    labelMediumEmphasized = BaselineTypography.labelMedium.copy(
        fontWeight = FontWeight.SemiBold,
    ),
    labelSmallEmphasized = BaselineTypography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold,
    ),
)

private val EinkTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 38.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 26.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 18.sp,
        lineHeight = 28.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 22.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
    ),
).withoutExpressiveStyles()

private fun Typography.withoutExpressiveStyles(): Typography = copy(
    displayLargeEmphasized = displayLarge,
    displayMediumEmphasized = displayMedium,
    displaySmallEmphasized = displaySmall,
    headlineLargeEmphasized = headlineLarge,
    headlineMediumEmphasized = headlineMedium,
    headlineSmallEmphasized = headlineSmall,
    titleLargeEmphasized = titleLarge,
    titleMediumEmphasized = titleMedium,
    titleSmallEmphasized = titleSmall,
    bodyLargeEmphasized = bodyLarge,
    bodyMediumEmphasized = bodyMedium,
    bodySmallEmphasized = bodySmall,
    labelLargeEmphasized = labelLarge,
    labelMediumEmphasized = labelMedium,
    labelSmallEmphasized = labelSmall,
)

object LibroraTypography {
    fun forMode(eink: Boolean): Typography = if (eink) EinkTypography else NormalTypography
}
