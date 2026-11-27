package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.datastore.AppSettings
import com.verastream.core.model.DataError
import com.verastream.core.network.HttpEngine
import com.verastream.core.network.TextResponse
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 在线订阅获取。链接可能是：
 * 1. TVBox 配置 JSON（含 `$#key#$` 加密配置）；
 * 2. 包含配置链接的网页（网盘/个人主页的分享页），从 HTML 里找 .json 再拉；
 * 3. 站点根地址：多数站点只对 TVBox 的 `okhttp/x` UA 返回配置，
 *    因此先用设置里的 UA，失败再用 TVBox UA 重试。
 */
@Singleton
class SubscriptionFetcher @Inject constructor(
    private val http: HttpEngine,
) {

    suspend fun fetch(input: String, settings: AppSettings): AppResult<String> {
        val url = normalizeUrl(input)
            ?: return AppResult.Failure(DataError.Parse("请输入合法的 http(s) 链接"))

        val userAgents = listOf(
            settings.userAgent.ifBlank { AppSettings.DEFAULT_USER_AGENT },
            TVBOX_USER_AGENT,
        ).distinct()

        var page: TextResponse? = null
        var lastError: DataError? = null
        userAgents.forEach { userAgent ->
            when (val result = request(url, settings, userAgent)) {
                null -> lastError = DataError.Timeout()
                is AppResult.Failure -> lastError = result.error
                is AppResult.Success -> {
                    if (isConfigBody(result.value.body)) return AppResult.Success(result.value.body)
                    if (page == null) page = result.value
                }
            }
        }

        val html = page ?: return AppResult.Failure(lastError ?: DataError.Timeout())
        val candidates = extractJsonLinks(html.body, html.finalUrl)
        if (candidates.isEmpty()) {
            return AppResult.Failure(
                DataError.Parse("该链接返回的是网页而不是配置，请填写具体的 .json 地址"),
            )
        }
        for (candidate in candidates) {
            for (userAgent in userAgents) {
                val result = request(candidate, settings, userAgent)
                if (result is AppResult.Success && isConfigBody(result.value.body)) {
                    return AppResult.Success(result.value.body)
                }
            }
        }
        return AppResult.Failure(DataError.Parse("页面里的 JSON 链接都无法读取，请直接填写配置地址"))
    }

    private suspend fun request(
        url: String,
        settings: AppSettings,
        userAgent: String,
    ): AppResult<TextResponse>? = withTimeoutOrNull(settings.readTimeoutMs + TIMEOUT_GRACE_MS) {
        http.getText(
            url = url,
            headers = mapOf(
                "User-Agent" to userAgent,
                "Accept" to "application/json, text/plain, text/html, */*",
            ),
        )
    }

    private fun normalizeUrl(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = when {
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        return if (uri.host.isNullOrBlank()) null else withScheme
    }

    /** JSON 或 TVBox 加密配置（十六进制 / `$#` 开头）都算配置本体。 */
    private fun isConfigBody(body: String): Boolean {
        val text = body.trim()
        if (text.startsWith("{") || text.startsWith("[") || text.startsWith("\$#")) return true
        return text.startsWith("2423") && text.length > 64 && HEX_PATTERN.matches(text)
    }

    /** 从 HTML 中提取 .json 链接，支持绝对地址与相对地址。 */
    private fun extractJsonLinks(html: String, baseUrl: String): List<String> {
        val rawLinks = buildList {
            ABSOLUTE_JSON.findAll(html).forEach { add(it.value) }
            QUOTED_JSON.findAll(html).forEach { add(it.groupValues[1]) }
        }
        val base = runCatching { URI(baseUrl) }.getOrNull() ?: return emptyList()
        val resolved = LinkedHashSet<String>()
        rawLinks.forEach { raw ->
            val link = runCatching { base.resolve(raw.trim()).toString() }.getOrNull()
            if (link != null && link.startsWith("http")) resolved += link
        }
        return resolved.take(MAX_CANDIDATES)
    }

    private companion object {
        const val TIMEOUT_GRACE_MS = 5_000L
        const val MAX_CANDIDATES = 8

        /** 部分站点（如 box.iqinu.com）只对 TVBox 的 okhttp UA 返回配置。 */
        const val TVBOX_USER_AGENT = "okhttp/3.15.0"

        val HEX_PATTERN = Regex("^[0-9a-fA-F]+$")
        val ABSOLUTE_JSON = Regex(
            """(?i)https?://[^\s"'<>\\]+?\.json(?:\?[^\s"'<>\\]*)?(?=[\s"'<>\\]|$)""",
        )
        val QUOTED_JSON = Regex(
            """(?i)["']([^"'\s]+?\.json(?:\?[^"'\s]*)?)["']""",
        )
    }
}
