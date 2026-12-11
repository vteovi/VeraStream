package com.verastream.core.model

/**
 * 源的类型。
 *
 * - [CMS] 苹果CMS 采集接口，`apiUrl` 就是 `api.php/provide/vod` 这类地址；
 * - [JAR] TVBox 的 Java 爬虫源（`type: 3`，`api` 形如 `csp_Xxx`），
 *   需要配合 `jarUrl` 下载并加载爬虫 jar，`ext` 是站点配置参数；
 * - [PYTHON] TVBox 的 Python 爬虫源，`apiUrl` 是 `.py` 脚本地址，
 *   由内置的 Python 运行时下载并执行，`ext` 是站点配置参数；
 * - [JS] TVBox 的 JS 爬虫源（drpy），`apiUrl` 是 `.js` 脚本地址，
 *   由内置的 QuickJS 运行时加载，`ext` 是站点配置参数。
 */
enum class SourceType {
    CMS,
    JAR,
    PYTHON,
    JS,
}

/**
 * 一个用户添加的源。
 *
 * @param apiUrl CMS 源为苹果CMS 接口地址（可带或不带 `?ac=`），JAR 源为 `csp_Xxx` 形式的爬虫类名，
 *   PYTHON / JS 源为 `.py` / `.js` 脚本地址
 * @param jarUrl JAR 源的爬虫包地址，可能带 `;md5;xxxx` 校验段
 * @param ext 爬虫源（JAR / PYTHON / JS）的站点配置，对象会被序列化成 JSON 字符串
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
    val type: SourceType = SourceType.CMS,
    val jarUrl: String? = null,
    val ext: String? = null,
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
