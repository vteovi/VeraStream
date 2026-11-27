package com.verastream.core.datastore

import com.verastream.core.model.AccentPalette

/** 应用级设置，默认值即"开箱可用"的配置。 */
data class AppSettings(
    val accent: AccentPalette = AccentPalette.BLUE,
    val userAgent: String = DEFAULT_USER_AGENT,
    val referer: String = "",
    val connectTimeoutMs: Long = 15_000L,
    val readTimeoutMs: Long = 20_000L,
    val defaultSpeed: Float = 1f,
    val autoPlayNext: Boolean = true,
    val maxSearchSources: Int = 30,
) {
    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
