package com.verastream.data.source.maccms

import com.verastream.core.common.AppResult
import com.verastream.core.common.originOf
import com.verastream.core.datastore.AppSettings
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.core.network.HttpEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withTimeoutOrNull

/** 苹果CMS 接口调用：拼 URL、加请求头、超时保护、解析。 */
@Singleton
class MacCmsClient @Inject constructor(
    private val http: HttpEngine,
) {

    suspend fun fetch(source: Source, url: String, settings: AppSettings): AppResult<MacCmsPage> {
        if (url.isBlank()) return AppResult.Failure(DataError.Parse("接口地址为空"))
        val primary = request(source, url, settings)
        if (primary is AppResult.Success) return primary
        val error = (primary as AppResult.Failure).error
        // 网络/超时重试没意义；结构性问题（404、返回网页等）再按影枢的做法换形态重试：
        // 1. `ac=detail` 换成 XML 接口只认的 `ac=videolist`
        // 2. 试 `provide/vod/at/xml/` 与追加 `at=xml` 两种老 XML 写法
        if (error is DataError.Network || error is DataError.Timeout) return primary
        for (candidate in retryCandidates(url)) {
            val retry = request(source, candidate, settings)
            if (retry is AppResult.Success) return retry
        }
        return primary
    }

    private suspend fun request(source: Source, url: String, settings: AppSettings): AppResult<MacCmsPage> {
        val response = withTimeoutOrNull(settings.readTimeoutMs + TIMEOUT_GRACE_MS) {
            http.getText(url, headers(source, settings))
        } ?: return AppResult.Failure(DataError.Timeout())
        return when (response) {
            is AppResult.Success -> MacCmsParser.parse(response.value.body)
            is AppResult.Failure -> response
        }
    }

    /** 结构性失败时按顺序尝试的其它请求形态，按「换参数 → 换 XML 路径 → 加 XML 参数」排列。 */
    private fun retryCandidates(url: String): List<String> {
        val candidates = mutableListOf<String>()
        // XML 接口只认 ac=videolist，JSON 接口也可能只实现了 videolist
        if (url.contains("ac=detail")) {
            candidates += url.replace("ac=detail", "ac=videolist")
        }
        candidates += xmlCandidates(url)
        return candidates.distinct().filter { it != url }
    }

    /** `provide/vod/` 路径补 `at/xml/`，以及追加 `at=xml` 两种老接口写法。 */
    private fun xmlCandidates(url: String): List<String> {
        if (url.contains("at=xml")) return emptyList()
        val candidates = mutableListOf<String>()
        val queryStart = url.indexOf('?').let { if (it >= 0) it else url.length }
        val path = url.substring(0, queryStart)
        if (path.contains("provide/vod", ignoreCase = true) && !path.contains("at/xml", ignoreCase = true)) {
            val replaced = path.replaceFirst(
                Regex("provide/vod/?", RegexOption.IGNORE_CASE),
                "provide/vod/at/xml/",
            )
            if (replaced != path) candidates += replaced + url.substring(queryStart)
        }
        candidates += if (queryStart < url.length) "$url&at=xml" else "$url?at=xml"
        return candidates.distinct()
    }

    fun headers(source: Source, settings: AppSettings): Map<String, String> = buildMap {
        put("User-Agent", settings.userAgent.ifBlank { AppSettings.DEFAULT_USER_AGENT })
        put("Accept", "application/json, text/plain, */*")
        val referer = settings.referer.ifBlank { originOf(source.apiUrl).orEmpty() }
        if (referer.isNotBlank()) put("Referer", referer)
    }

    private companion object {
        const val TIMEOUT_GRACE_MS = 5_000L
    }
}
