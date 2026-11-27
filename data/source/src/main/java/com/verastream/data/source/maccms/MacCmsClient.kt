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
        val response = withTimeoutOrNull(settings.readTimeoutMs + TIMEOUT_GRACE_MS) {
            http.getText(url, headers(source, settings))
        } ?: return AppResult.Failure(DataError.Timeout())
        return when (response) {
            is AppResult.Success -> MacCmsParser.parse(response.value.body)
            is AppResult.Failure -> response
        }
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
