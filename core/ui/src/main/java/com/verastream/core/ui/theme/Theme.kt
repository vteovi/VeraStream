package com.verastream.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.verastream.core.model.AccentPalette

private val BaseTypography = Typography()

private val VeraTypography = Typography(
    headlineSmall = BaseTypography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = BaseTypography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = BaseTypography.titleMedium.copy(fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.sp, lineHeight = 13.sp),
)

/** 按设置的主色调生成深色配色方案。 */
fun veraColorScheme(accent: AccentPalette): ColorScheme {
    val primary = accent.color()
    val onPrimary = OnAccent
    return darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = lerp(Background, primary, 0.22f),
        onPrimaryContainer = TextPrimary,
        secondary = lerp(primary, TextPrimary, 0.35f),
        onSecondary = onPrimary,
        background = Background,
        onBackground = TextPrimary,
        surface = Surface,
        onSurface = TextPrimary,
        surfaceVariant = SurfaceVariant,
        onSurfaceVariant = TextSecondary,
        error = ErrorRed,
        onError = onPrimary,
        outline = TextTertiary,
    )
}

/** 主色对应的 Compose 颜色。 */
fun AccentPalette.color(): androidx.compose.ui.graphics.Color = when (this) {
    AccentPalette.BLUE -> AccentColors.BLUE
    AccentPalette.TEAL -> AccentColors.TEAL
    AccentPalette.GREEN -> AccentColors.GREEN
    AccentPalette.ORANGE -> AccentColors.ORANGE
    AccentPalette.MAGENTA -> AccentColors.MAGENTA
}

/** 影视类应用固定深色主题，不跟随系统浅色。 */
@Composable
fun VeraStreamTheme(
    accent: AccentPalette = AccentPalette.BLUE,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = veraColorScheme(accent),
        typography = VeraTypography,
        content = content,
    )
}
