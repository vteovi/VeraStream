package com.verastream.core.model

/** 订阅文件中的单个源。 */
data class SubscriptionEntry(
    val name: String,
    val api: String,
    val enabled: Boolean = true,
    val type: SourceType = SourceType.CMS,
    val jarUrl: String? = null,
    val ext: String? = null,
)

/**
 * TVBox 配置里的网页解析接口（`parses`）。
 *
 * 爬虫只给出播放页地址时，TVBox 会用这些接口把播放页解析成真实流地址：
 * `type = 1` 是 JSON 解析接口（请求 `url + 播放页` 拿 `{url}`），
 * `type = 0` 是网页解析（打开 `url + 播放页` 由 WebView 嗅探）。
 * `ext` 里可能带 `{"flag":["线路名"]}`，表示这组接口只用于对应线路。
 */
data class ParseApi(
    val name: String,
    val type: Int,
    val url: String,
    val ext: String? = null,
)

/**
 * 订阅解析结果。
 * `skipped` 记录被跳过的条目及原因；`subscriptionUrls` 是 TVBox 多仓里指向其它配置的地址。
 */
data class SubscriptionParseResult(
    val entries: List<SubscriptionEntry> = emptyList(),
    val skipped: List<SkippedEntry> = emptyList(),
    val subscriptionUrls: List<String> = emptyList(),
    /** TVBox 配置里的 `lives`，导入时顺手记下来供直播页使用。 */
    val lives: List<LiveSource> = emptyList(),
    /** TVBox 配置里的 `parses`，播放时用来解析网页播放页。 */
    val parses: List<ParseApi> = emptyList(),
) {
    data class SkippedEntry(val name: String, val reason: String)
}
