package com.verastream.core.datastore

import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode
import com.verastream.core.model.PlayerOrientation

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
    /** 首页显示模式：AGGREGATE 为多源聚合（每源一行），SINGLE 为只显示一个源。 */
    val homeMode: String = HOME_MODE_AGGREGATE,
    /** 单源首页当前选中的源 id；0 表示还没选过，取第一个启用的源。 */
    val singleHomeSourceId: Long = 0L,
    /** 播放时的屏幕方向策略。 */
    val playerOrientation: PlayerOrientation = PlayerOrientation.FOLLOW_SYSTEM,
) {
    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        const val HOME_MODE_AGGREGATE = "AGGREGATE"
        const val HOME_MODE_SINGLE = "SINGLE"
    }
}
