package com.verastream.app

import java.net.URLDecoder
import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject

/**
 * 爬虫源的海报地址常把请求头直接拼在 URL 后面（TVBox 的既有约定），例如：
 * `https://host/a.jpg@Referer=https://site/@User-Agent=xxx@`，
 * 也有写成 `@Headers={"Referer":"https://site/"}`、`@Cookie=xxx@` 的。
 *
 * 图片库拿到带这些尾巴的地址会请求到不存在的文件，表现为「有列表没海报」。
 * 这里把真实地址拆出来，并把头部补到图片请求上。
 */
class PosterHeadersInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val raw = chain.request().url.toString()
        val index = MARKERS.map { raw.indexOf(it) }.filter { it > 0 }.minOrNull()
            ?: return chain.proceed(chain.request())

        val url = raw.substring(0, index)
        val suffix = raw.substring(index)
        val request = chain.request().newBuilder().url(url)
        headers(suffix).forEach { (name, value) -> request.header(name, value) }
        return chain.proceed(request.build())
    }

    /** 从 `@` 后缀里取出需要补的请求头。 */
    private fun headers(suffix: String): Map<String, String> = buildMap {
        valueOf(suffix, "@User-Agent=")?.let { put("User-Agent", it) }
        valueOf(suffix, "@Referer=")?.let { put("Referer", it) }
        valueOf(suffix, "@Cookie=")?.let { put("Cookie", it) }
        valueOf(suffix, "@Headers=")?.let { raw ->
            val json = runCatching { JSONObject(decode(raw)) }.getOrNull() ?: return@let
            json.keys().forEach { key ->
                json.optString(key).takeIf { it.isNotEmpty() }?.let { put(key, it) }
            }
        }
    }

    /** 取标记后面、下一个 `@` 之前的片段。 */
    private fun valueOf(suffix: String, marker: String): String? {
        val start = suffix.indexOf(marker)
        if (start < 0) return null
        val rest = suffix.substring(start + marker.length)
        val end = rest.indexOf('@')
        val value = if (end < 0) rest else rest.substring(0, end)
        return value.takeIf { it.isNotEmpty() }
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private companion object {
        /** 出现任意一个就说明地址后面跟了请求头。 */
        val MARKERS = listOf("@Headers=", "@Cookie=", "@User-Agent=", "@Referer=")
    }
}
