package com.verastream.core.model

/**
 * TVBox 配置里的一条直播源。
 * [url] 指向 m3u / txt 频道列表；[ua] 是拉取列表时要求的 User-Agent；
 * [playerType] 只用于记录原配置的播放器偏好（2 = Exo），当前统一用内置播放器。
 */
data class LiveSource(
    val name: String,
    val url: String,
    val ua: String? = null,
    val playerType: Int = 0,
)

/** 一个直播频道，[urls] 是它的多条线路，按顺序尝试；[ua] 沿用所属直播源。 */
data class LiveChannel(
    val name: String,
    val urls: List<String>,
    val ua: String? = null,
)

/** 直播分组（央视、卫视、地方台等），[channels] 保持配置里的顺序。 */
data class LiveGroup(
    val name: String,
    val channels: List<LiveChannel>,
)
