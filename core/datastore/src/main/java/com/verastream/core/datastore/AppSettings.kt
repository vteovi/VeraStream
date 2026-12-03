package com.verastream.core.datastore

import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode

/** 应用级设置，默认值即"开箱可用"的配置。 */
data class AppSettings(
    val accent: AccentPalette = AccentPalette.BLUE,
    val darkMode: DarkMode = DarkMode.SYSTEM,
    val userAgent: String = DEFAULT_USER_AGENT,
    val referer: String = "",
    val connectTimeoutMs: Long = 15_000L,
    val readTimeoutMs: Long = 20_000L,
    val defaultSpeed: Float = 1f,
    val autoPlayNext: Boolean = true,
    val maxSearchSources: Int = 30,
    /** 外部播放器包名，空字符串表示用系统默认（每次弹选择器）。 */
    val externalPlayerPackage: String = "",
    /** 详情页是否默认走外部播放器（开关状态持久化）。 */
    val useExternalPlayer: Boolean = false,
    /** 默认海报尺寸档位（SMALL / MEDIUM / LARGE）；站点自己设置过尺寸时优先用站点的。 */
    val defaultPosterSize: String = "SMALL",
) {
    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
