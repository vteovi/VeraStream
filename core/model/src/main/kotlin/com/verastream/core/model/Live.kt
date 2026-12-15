package com.verastream.core.model

/**
 * TVBox 配置里的一条直播源。
 *
 * [url] 指向 m3u / txt / json 频道列表；爬虫型直播源（[type] 非 0）没有列表地址，
 * 频道由 [api] 指向的 jar / js 脚本提供，[ext] 是脚本参数。
 * [ua] 是拉取列表时要求的 User-Agent；
 * [playerType] 只用于记录原配置的播放器偏好（2 = Exo），当前统一用内置播放器。
 */
data class LiveSource(
    val name: String,
    val url: String = "",
    val ua: String? = null,
    val playerType: Int = 0,
    /** TVBox `lives.type`：0 = 列表地址；其它 = 爬虫型（jar 里的 Live 类 / js 脚本）。 */
    val type: Int = 0,
    val api: String? = null,
    val ext: String? = null,
)

/** 一个直播频道，[urls] 是它的多条线路，按顺序尝试；[ua] 沿用所属直播源。 */
data class LiveChannel(
    val name: String,
    val urls: List<String>,
    val ua: String? = null,
    /** 拉流要求的请求头（Referer / User-Agent）：直播列表自带防盗链时会用到。 */
    val headers: Map<String, String> = emptyMap(),
)

/** 直播分组（央视、卫视、地方台等），[channels] 保持配置里的顺序。 */
data class LiveGroup(
    val name: String,
    val channels: List<LiveChannel>,
)

/**
 * 某条直播源没能加载出道频道的原因。
 * 直播页把它显示出来，用户不用猜是「没导入」还是「地址失效」。
 */
data class LiveSourceProblem(
    val name: String,
    val reason: String,
)

/** 直播页的整体加载结果：[groups] 是合并后的分组，[problems] 是失败或被跳过的直播源。 */
data class LiveLoadResult(
    val groups: List<LiveGroup> = emptyList(),
    val problems: List<LiveSourceProblem> = emptyList(),
) {
    val channelCount: Int get() = groups.sumOf { it.channels.size }
}
