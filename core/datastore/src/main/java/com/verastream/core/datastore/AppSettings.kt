package com.verastream.core.datastore

import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode
import com.verastream.core.model.PlayerOrientation
import com.verastream.core.model.SeekSensitivity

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
    /** 播放时的屏幕方向策略：默认按画面比例走（竖屏短剧竖着看、横屏片子横着看）。 */
    val playerOrientation: PlayerOrientation = PlayerOrientation.FOLLOW_VIDEO,
    /**
     * 外部播放时是否先嗅探真实流地址。
     *
     * 开启（默认）：爬虫源只给网页时，后台 WebView 先把 m3u8 / flv 嗅出来再交给外部播放器。
     * 关闭：保持老做法，把手头的地址（可能就是网页地址）直接丢给外部播放器。
     */
    val externalSniff: Boolean = true,
    /** 播放页左右滑动调进度的灵敏度（滑满一屏对应多长时长）。 */
    val seekSensitivity: SeekSensitivity = SeekSensitivity.STANDARD,
    /** 播放画面右上角是否显示已播时间、电量与系统时间。 */
    val showPlaybackInfo: Boolean = true,
    /** 播放时是否在一段时间不操作后自动隐藏控制栏（进度条、播放按钮、标题栏）。 */
    val autoHideControls: Boolean = true,
) {
    companion object {
        // 与 TVBox 一致的接口 UA：不少采集站按 UA 做客户端白名单，浏览器 UA 会被直接拒绝。
        // 用户可在设置里改，空值时回退到这里。
        const val DEFAULT_USER_AGENT = "okhttp/3.15"

        const val HOME_MODE_AGGREGATE = "AGGREGATE"
        const val HOME_MODE_SINGLE = "SINGLE"
    }
}
