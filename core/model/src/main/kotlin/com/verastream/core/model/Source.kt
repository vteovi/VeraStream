package com.verastream.core.model

/**
 * 一个用户添加的苹果CMS 接口源。
 *
 * @param apiUrl 苹果CMS 接口地址，允许带或不带 `?ac=` 参数，由协议层自行拼接
 * @param subscriptionName 来源订阅名，手工添加时为 null
 */
data class Source(
    val id: Long = 0L,
    val name: String,
    val apiUrl: String,
    val enabled: Boolean = true,
    val sortOrder: Int = 0,
    val subscriptionName: String? = null,
    val health: SourceHealth = SourceHealth.UNKNOWN,
    val latencyMs: Long? = null,
    val lastCheckedAt: Long? = null,
    val failCount: Int = 0,
)

enum class SourceHealth {
    /** 尚未检测 */
    UNKNOWN,

    /** 接口可用 */
    OK,

    /** 可访问但能力受限，例如不支持详情接口 */
    DEGRADED,

    /** 连续失败，聚合与搜索默认跳过 */
    DEAD,
}

/** 源是否应参与首页聚合与搜索。 */
val Source.isUsable: Boolean
    get() = enabled && health != SourceHealth.DEAD
