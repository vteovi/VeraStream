package com.verastream.core.ui.theme

import androidx.compose.ui.graphics.Color

/** 深色主题背景：纯黑，OLED 屏下像素不发光，更省电也更沉浸。 */
val Background = Color(0xFF000000)
val Surface = Color(0xFF16181F)
val SurfaceVariant = Color(0xFF1F222C)
val SurfaceElevated = Color(0xFF23262F)

val TextPrimary = Color(0xFFF2F3F7)
val TextSecondary = Color(0xFF9AA0B0)
val TextTertiary = Color(0xFF6B7280)

val ErrorRed = Color(0xFFFF6B6B)
val Scrim = Color(0xCC000000)

// ---------- 浅色主题专用颜色 ----------
val LightBackground = Color(0xFFF6F7F9)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFECEEF2)

val LightTextPrimary = Color(0xFF14161B)
val LightTextSecondary = Color(0xFF5A6070)
val LightTextTertiary = Color(0xFF8A90A0)

val LightErrorRed = Color(0xFFD32F2F)

/** 默认主色（蓝）。 */
val AccentBlue = Color(0xFF3D7EFF)

/** 主色上的文字/图标颜色（深色）。 */
val OnAccent = Color(0xFF0B0D12)

/** 各配色方案对应的主色。 */
object AccentColors {
    val BLUE = AccentBlue
    val TEAL = Color(0xFF22C3B8)
    val GREEN = Color(0xFF4CC26B)
    val ORANGE = Color(0xFFFF9A3D)
    val MAGENTA = Color(0xFFE0559B)
}
