package com.verastream.feature.player

import com.verastream.core.model.DataError
import com.verastream.core.model.Episode
import com.verastream.core.model.PlayLine
import com.verastream.core.model.VodDetail
import okhttp3.Interceptor
import okhttp3.Response

/** 播放状态，Compose 只读这份数据。 */
data class PlayerUiState(
    val loading: Boolean = true,
    val error: DataError? = null,
    val title: String = "",
    val detail: VodDetail? = null,
    val lineIndex: Int = 0,
    val episodeIndex: Int = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    /** 已缓冲到的位置，进度条上画缓冲段。 */
    val bufferedMs: Long = 0L,
    val speed: Float = 1f,
    /** 正在长按临时倍速播放。 */
    val boosting: Boolean = false,
    val controlsVisible: Boolean = true,
    val locked: Boolean = false,
    /** 处于画中画模式，此时不显示任何自绘控件。 */
    val inPip: Boolean = false,
    /** 设备是否支持投屏（Cast SDK 可用）。 */
    val castAvailable: Boolean = false,
    /** 当前是否投屏播放。 */
    val casting: Boolean = false,
    /** 正在用 WebView 嗅探真实播放地址，界面显示嗅探层。 */
    val sniffing: Boolean = false,
    /** 需要嗅探的网页播放页地址。 */
    val sniffPageUrl: String? = null,
    /** 加载嗅探网页时要带的请求头。 */
    val sniffHeaders: Map<String, String> = emptyMap(),
) {
    val line: PlayLine? get() = detail?.lines?.getOrNull(lineIndex)
    val episode: Episode? get() = line?.episodes?.getOrNull(episodeIndex)
    val hasNextEpisode: Boolean get() = (line?.episodes?.lastIndex ?: -1) > episodeIndex
}

/**
 * 播放请求头注入器：OkHttp 拦截器与播放器共享同一实例，
 * 换线路/换源时只更新 headers 即可，不需要重建播放器。
 */
class HeaderInjector : Interceptor {

    @Volatile
    var headers: Map<String, String> = emptyMap()

    override fun intercept(chain: Interceptor.Chain): Response {
        val builder = chain.request().newBuilder()
        headers.forEach { (key, value) -> builder.header(key, value) }
        return chain.proceed(builder.build())
    }
}
