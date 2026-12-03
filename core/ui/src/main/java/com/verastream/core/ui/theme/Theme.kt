package com.verastream.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode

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
        // 选中标签（分类页标签栏、设置页选项）的底色：跟随主色，避免用 Material3 默认的紫色
        secondaryContainer = lerp(Background, primary, 0.32f),
        onSecondaryContainer = TextPrimary,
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

/** 按设置的主色调生成浅色配色方案（深色方案的镜像）。 */
fun veraLightColorScheme(accent: AccentPalette): ColorScheme {
    val primary = accent.color()
    return lightColorScheme(
        primary = primary,
        onPrimary = Color.White,
        primaryContainer = lerp(Color.White, primary, 0.15f),
        onPrimaryContainer = LightTextPrimary,
        // 选中标签的底色：浅色主题下用主色调出来的浅蓝（主色为蓝时）
        secondaryContainer = lerp(Color.White, primary, 0.22f),
        onSecondaryContainer = LightTextPrimary,
        secondary = lerp(primary, LightTextPrimary, 0.35f),
        onSecondary = Color.White,
        background = LightBackground,
        onBackground = LightTextPrimary,
        surface = LightSurface,
        onSurface = LightTextPrimary,
        surfaceVariant = LightSurfaceVariant,
        onSurfaceVariant = LightTextSecondary,
        error = LightErrorRed,
        onError = Color.White,
        outline = LightTextTertiary,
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

/** 应用主题：深色/浅色/跟随系统，默认跟随系统。 */
@Composable
fun VeraStreamTheme(
    accent: AccentPalette = AccentPalette.BLUE,
    darkMode: DarkMode = DarkMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = when (darkMode) {
        DarkMode.SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (dark) veraColorScheme(accent) else veraLightColorScheme(accent),
        typography = VeraTypography,
        content = content,
    )
}
