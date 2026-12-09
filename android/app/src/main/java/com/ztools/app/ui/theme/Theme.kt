package com.ztools.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Claude-inspired warm editorial theme.
 * Design reference: https://github.com/VoltAgent/awesome-design-md/blob/main/design-md/claude/DESIGN.md
 */
private val Canvas = Color(0xFFFAF9F5)
private val SurfaceSoft = Color(0xFFF5F0E8)
private val SurfaceCard = Color(0xFFEFE9DE)
private val SurfaceCreamStrong = Color(0xFFE8E0D2)
private val Coral = Color(0xFFCC785C)
private val Ink = Color(0xFF141413)
private val Body = Color(0xFF3D3D3A)
private val BodyStrong = Color(0xFF252523)
private val Muted = Color(0xFF6C6A64)
private val Hairline = Color(0xFFE6DFD8)
private val HairlineSoft = Color(0xFFEBE6DF)

/** Claude-style radius scale: compact controls 8dp; cards 12dp; prominent surfaces 16dp. */
val ZShape = RoundedCornerShape(8.dp)
val ZShapeBig = RoundedCornerShape(12.dp)

private val ZShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
)

private val ZColors = lightColorScheme(
    primary = Coral,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = SurfaceCreamStrong,
    onPrimaryContainer = BodyStrong,
    secondary = Body,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = SurfaceCard,
    onSecondaryContainer = BodyStrong,
    tertiary = Color(0xFF5DB8A6),
    onTertiary = Ink,
    tertiaryContainer = Color(0xFFDDEDE8),
    onTertiaryContainer = Ink,
    error = Color(0xFFC64545),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF8E5E0),
    onErrorContainer = Color(0xFF5B211E),
    background = Canvas,
    onBackground = Ink,
    surface = Canvas,
    onSurface = Body,
    surfaceVariant = SurfaceSoft,
    onSurfaceVariant = Muted,
    outline = Hairline,
    outlineVariant = HairlineSoft,
    scrim = Color(0x66000000),
    inverseSurface = Color(0xFF181715),
    inverseOnSurface = Canvas,
    inversePrimary = Color(0xFFEBA98F),
    surfaceTint = Coral,
    surfaceBright = Canvas,
    surfaceDim = SurfaceCreamStrong,
    surfaceContainerLowest = Color(0xFFFFFDF9),
    surfaceContainerLow = SurfaceSoft,
    surfaceContainer = Color(0xFFF2EDE4),
    surfaceContainerHigh = SurfaceCard,
    surfaceContainerHighest = SurfaceCreamStrong,
)

private val ZTypography: Typography = Typography().let { base ->
    base.copy(
        displayLarge = base.displayLarge.copy(
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-1.0).sp,
        ),
        displayMedium = base.displayMedium.copy(
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.5).sp,
        ),
        displaySmall = base.displaySmall.copy(
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.3).sp,
        ),
        headlineLarge = base.headlineLarge.copy(
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.3).sp,
        ),
        headlineMedium = base.headlineMedium.copy(
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Normal,
        ),
        headlineSmall = base.headlineSmall.copy(
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Normal,
        ),
        titleLarge = base.titleLarge.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
        titleMedium = base.titleMedium.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
        titleSmall = base.titleSmall.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
        bodyLarge = base.bodyLarge.copy(fontFamily = FontFamily.SansSerif, lineHeight = 26.sp),
        bodyMedium = base.bodyMedium.copy(fontFamily = FontFamily.SansSerif, lineHeight = 24.sp),
        bodySmall = base.bodySmall.copy(fontFamily = FontFamily.SansSerif, lineHeight = 21.sp),
        labelLarge = base.labelLarge.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
        labelMedium = base.labelMedium.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
        labelSmall = base.labelSmall.copy(fontFamily = FontFamily.SansSerif),
    )
}

@Composable
fun LancastTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ZColors,
        typography = ZTypography,
        shapes = ZShapes,
        content = content,
    )
}
