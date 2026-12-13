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
        // 网络/超时重试没意义；结构性问题（404、返回网页等）再按影枢的做法试 XML 形态：
        // 有些采集站只在 `provide/vod/at/xml/` 或带 `at=xml` 时返回数据
        if (error is DataError.Network || error is DataError.Timeout) return primary
        for (candidate in xmlCandidates(url)) {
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
