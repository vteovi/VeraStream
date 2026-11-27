package com.verastream.core.model

/** 订阅文件中的单个源。 */
data class SubscriptionEntry(
    val name: String,
    val api: String,
    val enabled: Boolean = true,
)

/**
 * 订阅解析结果。
 * `skipped` 记录被跳过的条目及原因；`subscriptionUrls` 是 TVBox 多仓里指向其它配置的地址。
 */
data class SubscriptionParseResult(
    val entries: List<SubscriptionEntry> = emptyList(),
    val skipped: List<SkippedEntry> = emptyList(),
    val subscriptionUrls: List<String> = emptyList(),
) {
    data class SkippedEntry(val name: String, val reason: String)
}
