package com.verastream.data.source.maccms

import com.verastream.core.common.normalizeApiUrl
import java.net.URLEncoder

/**
 * 苹果CMS V10 接口地址构造。
 *
 * 站点差异：`ac=detail` 与 `ac=videolist` 都可能被实现，前者返回播放地址，
 * 后者只有摘要，因此调用方需要在解析失败时降级重试。
 */
object MacCmsUrl {

    /**
     * 是否是 XML 形态的通用接口（TVBox 的 type 0，如 `provide/vod/at/xml/`、`?ac=xml`）。
     * XML 接口只认 `ac=videolist`（详情 `ids`、搜索 `wd` 也走 videolist），
     * 发 `ac=detail` / `ac=list` 会返回空或报错，所以地址构造要分支。
     */
    fun isXmlApi(apiUrl: String): Boolean {
        val lower = apiUrl.trim().lowercase()
        val path = lower.substringBefore('?')
        return lower.contains("at/xml") || lower.contains("at=xml") ||
            lower.contains("ac=xml") || path.contains("/xml/") || path.endsWith(".xml")
    }

    fun classes(apiUrl: String): String =
        build(apiUrl, mapOf("ac" to if (isXmlApi(apiUrl)) "videolist" else "list"))

    fun list(
        apiUrl: String,
        typeId: String?,
        page: Int,
        year: String? = null,
        area: String? = null,
        order: String? = null,
        detail: Boolean = true,
    ): String {
        val params = linkedMapOf<String, String>(
            // XML 接口没有 detail 形态，统一用 videolist
            "ac" to if (detail && !isXmlApi(apiUrl)) "detail" else "videolist",
            "pg" to page.coerceAtLeast(1).toString(),
        )
        typeId?.takeIf { it.isNotBlank() }?.let { params["t"] = it }
        year?.takeIf { it.isNotBlank() }?.let { params["year"] = it }
        area?.takeIf { it.isNotBlank() }?.let { params["area"] = it }
        order?.takeIf { it.isNotBlank() }?.let { params["by"] = it }
        return build(apiUrl, params)
    }

    fun search(apiUrl: String, keyword: String, page: Int = 1, detail: Boolean = true): String = build(
        apiUrl,
        linkedMapOf(
            "ac" to if (detail && !isXmlApi(apiUrl)) "detail" else "videolist",
            "wd" to keyword,
            "pg" to page.coerceAtLeast(1).toString(),
        ),
    )

    fun detail(apiUrl: String, vodId: String): String = build(
        apiUrl,
        mapOf("ac" to if (isXmlApi(apiUrl)) "videolist" else "detail", "ids" to vodId),
    )

    /**
     * TVBoxOS 的 type 4 采集接口：只认 `ac=detail&filter=true&ext=<base64 {}>`，
     * 不认 `ac=list` / 普通 `ac=detail`，不带上这些参数会直接返回空。
     * `ext` 里正常应放筛选条件 base64，我们没解析站点的筛选项，先传空对象。
     */
    fun filterList(apiUrl: String, typeId: String?, page: Int): String = build(
        apiUrl,
        linkedMapOf(
            "ac" to "detail",
            "filter" to "true",
            "t" to typeId.orEmpty(),
            "pg" to page.coerceAtLeast(1).toString(),
            "ext" to EMPTY_FILTER_EXT,
        ),
    )

    /** base64("{}") */
    private const val EMPTY_FILTER_EXT = "e30="

    private fun build(apiUrl: String, params: Map<String, String>): String {
        val base = normalizeApiUrl(apiUrl)
        if (base.isEmpty()) return ""
        val query = params.entries.joinToString("&") { (key, value) ->
            "$key=${URLEncoder.encode(value, "UTF-8")}"
        }
        return "$base?$query"
    }
}
