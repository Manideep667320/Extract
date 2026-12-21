package com.extract.whatsappcollector.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class ExtractSemanticColors(
    val hairlineBorder: Color,
    val verifiedBg: Color,
    val verifiedInk: Color,
    val warningBg: Color,
    val warningInk: Color,
    val urgentBg: Color,
    val urgentInk: Color,
    val neutralTagBg: Color,
    val neutralTagInk: Color
)

val LocalExtractColors = staticCompositionLocalOf {
    ExtractSemanticColors(
        hairlineBorder = PaperOutline,
        verifiedBg = VerifiedSoftLight,
        verifiedInk = VerifiedTextLight,
        warningBg = WarningSoftLight,
        warningInk = WarningTextLight,
        urgentBg = UrgentSoftLight,
        urgentInk = UrgentTextLight,
        neutralTagBg = PaperSurfaceSubtle,
        neutralTagInk = InkSecondary
    )
}

private val ExtractShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp)
)

private val DarkColorScheme = darkColorScheme(
    primary = EmeraldTintDarkTheme,
    onPrimary = Color(0xFF0A1F18),
    primaryContainer = VerifiedSoftDark,
    onPrimaryContainer = VerifiedTextDark,
    secondary = SlateInfo,
    onSecondary = CharcoalInkPrimary,
    background = CharcoalBackground,
    surface = CharcoalSurface,
    onBackground = CharcoalInkPrimary,
    onSurface = CharcoalInkPrimary,
    surfaceVariant = CharcoalSurfaceSubtle,
    onSurfaceVariant = CharcoalInkSecondary,
    outline = CharcoalOutline,
    outlineVariant = CharcoalOutline,
    error = UrgentSolid
)

private val LightColorScheme = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = VerifiedSoftLight,
    onPrimaryContainer = VerifiedTextLight,
    secondary = SlateInfo,
    onSecondary = Color.White,
    background = PaperBackground,
    surface = PaperSurface,
    onBackground = InkPrimary,
    onSurface = InkPrimary,
    surfaceVariant = PaperSurfaceSubtle,
    onSurfaceVariant = InkSecondary,
    outline = PaperOutline,
    outlineVariant = PaperOutline,
    error = UrgentSolid
)

@Composable
fun WhatsAppCollectorTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val semanticColors = if (darkTheme) {
        ExtractSemanticColors(
            hairlineBorder = CharcoalOutline,
            verifiedBg = VerifiedSoftDark,
            verifiedInk = VerifiedTextDark,
            warningBg = WarningSoftDark,
            warningInk = WarningTextDark,
            urgentBg = UrgentSoftDark,
            urgentInk = UrgentTextDark,
            neutralTagBg = CharcoalSurfaceSubtle,
            neutralTagInk = CharcoalInkSecondary
        )
    } else {
        ExtractSemanticColors(
            hairlineBorder = PaperOutline,
            verifiedBg = VerifiedSoftLight,
            verifiedInk = VerifiedTextLight,
            warningBg = WarningSoftLight,
            warningInk = WarningTextLight,
            urgentBg = UrgentSoftLight,
            urgentInk = UrgentTextLight,
            neutralTagBg = PaperSurfaceSubtle,
            neutralTagInk = InkSecondary
        )
    }

    CompositionLocalProvider(LocalExtractColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = ExtractShapes,
            content = content
        )
    }
}
