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

    fun classes(apiUrl: String): String = build(apiUrl, mapOf("ac" to "list"))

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
            "ac" to if (detail) "detail" else "videolist",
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
            "ac" to if (detail) "detail" else "videolist",
            "wd" to keyword,
            "pg" to page.coerceAtLeast(1).toString(),
        ),
    )

    fun detail(apiUrl: String, vodId: String): String = build(
        apiUrl,
        mapOf("ac" to "detail", "ids" to vodId),
    )

    private fun build(apiUrl: String, params: Map<String, String>): String {
        val base = normalizeApiUrl(apiUrl)
        if (base.isEmpty()) return ""
        val query = params.entries.joinToString("&") { (key, value) ->
            "$key=${URLEncoder.encode(value, "UTF-8")}"
        }
        return "$base?$query"
    }
}
