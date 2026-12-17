package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.datastore.AppSettings
import com.verastream.core.model.DataError
import com.verastream.core.network.HttpEngine
import com.verastream.core.network.TextResponse
import java.net.IDN
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withTimeoutOrNull

/** 拉到的配置正文 + 真正取到它的地址，用于按配置地址补全 jar / py 的相对路径。 */
data class FetchedConfig(val body: String, val configUrl: String)

/**
 * 在线订阅获取。链接可能是：
 * 1. TVBox 配置 JSON（含 `$#key#$` 加密配置）；
 * 2. 包含配置链接的网页（导航页/个人主页的分享页），从 HTML 里找配置地址再拉；
 * 3. 站点根地址：多数站点只对 TVBox 的 `okhttp/x` UA 返回配置，
 *    因此先用设置里的 UA，失败再用 TVBox UA 重试。
 *
 * 与 ZY-Player 的导入流程对齐：
 * - 中文域名先转 punycode（`www.饭太硬.cc` → `www.xn--sss604efuw.cc`），否则请求根本发不出去；
 * - 没写协议头的地址自动补 `https://`，并且 http / https 互相兜底；
 * - 导航页里除了 `.json`，`data-clipboard-text` 这类属性里的接口地址也认。
 */
@Singleton
class SubscriptionFetcher @Inject constructor(
    private val http: HttpEngine,
) {

    suspend fun fetch(input: String, settings: AppSettings): AppResult<String> =
        when (val result = fetchResolved(input, settings)) {
            is AppResult.Success -> AppResult.Success(result.value.body)
            is AppResult.Failure -> result
        }

    suspend fun fetchResolved(input: String, settings: AppSettings): AppResult<FetchedConfig> {
        val start = normalizeUrl(input)
            ?: return AppResult.Failure(DataError.Parse("请输入合法的 http(s) 链接"))

        // 顺序有讲究：设置里的 UA 优先（多数配置站靠它分流），其次 TVBox 的 okhttp，
        // 最后才是浏览器 UA —— 像「饭太硬」这类导航站只对浏览器 UA 返回网页，
        // 其它 UA 一律回一张图片，拿不到页面就永远解析不出里面的接口地址。
        val userAgents = listOf(
            settings.userAgent.ifBlank { AppSettings.DEFAULT_USER_AGENT },
            TVBOX_USER_AGENT,
            BROWSER_USER_AGENT,
        ).distinct()

        var lastError: DataError? = null
        var page: TextResponse? = null
        // http 与 https 互备：不少配置站只认其中一种
        for (url in schemeVariants(start)) {
            for (userAgent in userAgents) {
                when (val result = request(url, settings, userAgent)) {
                    null -> lastError = DataError.Timeout()
                    is AppResult.Failure -> lastError = result.error
                    is AppResult.Success -> {
                        if (isConfigBody(result.value.body)) {
                            return AppResult.Success(
                                FetchedConfig(result.value.body, result.value.finalUrl),
                            )
                        }
                        if (page == null && isHtmlPage(result.value.body)) page = result.value
                    }
                }
            }
        }

        val html = page ?: return AppResult.Failure(lastError ?: DataError.Timeout())
        val candidates = extractConfigLinks(html.body, html.finalUrl)
        if (candidates.isEmpty()) {
            return AppResult.Failure(
                DataError.Parse("该链接返回的是网页而不是配置，请填写具体的配置地址"),
            )
        }
        // 导航页可能列很多链接，给整轮尝试一个总时限，避免一个坏链接拖住整次导入
        val deadline = System.currentTimeMillis() + CANDIDATE_BUDGET_MS
        for (candidate in candidates) {
            if (System.currentTimeMillis() > deadline) break
            for (userAgent in userAgents) {
                val result = request(candidate, settings, userAgent)
                if (result is AppResult.Success && isConfigBody(result.value.body)) {
                    return AppResult.Success(
                        FetchedConfig(result.value.body, result.value.finalUrl),
                    )
                }
            }
        }
        return AppResult.Failure(DataError.Parse("页面里的配置链接都无法读取，请直接填写配置地址"))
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

    /**
     * 把用户输入的地址整理成可直接请求的 ASCII URL：
     * 去掉粘贴时的引号/尖括号、补协议头，中文域名转 punycode。
     */
    private fun normalizeUrl(input: String): String? {
        var s = input.trim().trim('<', '>', '"', '\'', '“', '”', '‘', '’').trim()
        if (s.isEmpty()) return null
        val schemeOnly = SCHEME_ONLY.find(s)
        s = when {
            // http:host → http://host（漏写 //）
            schemeOnly != null ->
                schemeOnly.groupValues[1].lowercase() + "://" +
                    s.substring(schemeOnly.range.last + 1).trimStart('/')

            SCHEME_PREFIX.containsMatchIn(s) -> s
            else -> "https://$s"
        }
        val schemeEnd = s.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = s.substring(0, schemeEnd)
        val rest = s.substring(schemeEnd + 3)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            .let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd)
        val tail = rest.substring(authorityEnd)
        if (authority.isBlank()) return null

        val userInfo = authority.substringBeforeLast('@', "").let { if (it.isEmpty()) "" else "$it@" }
        val hostPort = if (userInfo.isEmpty()) authority else authority.substringAfterLast('@')
        // 只有一个冒号时按端口处理；IPv6 的方括号地址原样保留
        val hasPort = !hostPort.startsWith("[") && hostPort.count { it == ':' } == 1
        val host = if (hasPort) hostPort.substringBeforeLast(':') else hostPort
        val port = if (hasPort) hostPort.substringAfterLast(':') else ""
        if (host.isBlank()) return null

        val asciiHost = if (host.all { it.code < 128 }) {
            host
        } else {
            runCatching { IDN.toASCII(host) }.getOrNull() ?: return null
        }
        val asciiUrl = "$scheme://$userInfo$asciiHost${if (port.isEmpty()) "" else ":$port"}$tail"
        // 交给 URI 校验，顺带把路径里的中文百分号编码
        return runCatching { URI(asciiUrl).toASCIIString() }.getOrNull()
    }

    private fun schemeVariants(url: String): List<String> {
        val uri = runCatching { URI(url) }.getOrNull() ?: return listOf(url)
        val other = when (uri.scheme?.lowercase()) {
            "https" -> "http"
            "http" -> "https"
            else -> return listOf(url)
        }
        return listOf(url, "$other://${url.substringAfter("://")}")
    }

    /** JSON 或 TVBox 加密配置（十六进制 / `$#` 开头）都算配置本体。 */
    private fun isConfigBody(body: String): Boolean {
        val text = body.trim()
        if (text.startsWith("{") || text.startsWith("[") || text.startsWith("\$#")) return true
        return text.startsWith("2423") && text.length > 64 && HEX_PATTERN.matches(text)
    }

    /**
     * 是不是一个真正的网页。
     * 有些站点对非浏览器 UA 直接回图片（Content-Type 还常常写错），
     * 那种字节流会被解码成一串乱码，当成页面去解析只会白跑一轮，这里要挡掉。
     */
    private fun isHtmlPage(body: String): Boolean {
        if (body.isEmpty()) return false
        val head = body.take(2048).lowercase()
        return head.contains("<html") || head.contains("<!doctype") || head.contains("<meta") ||
            head.contains("<body") || head.contains("<div") || head.contains("<script")
    }

    /**
     * 从网页里提取配置候选地址：属性链接 + 正文裸链接，相对地址按页面地址补全。
     *
     * 两类链接的判据不同：
     * - `data-clipboard-text`：导航页里「接口配置（点击复制）」区块的正是它，
     *   值就是可直接用的接口，形态五花八门（`/tv`、`.bmp` 伪装的加密配置、有无扩展名都有），
     *   所以只排掉真正的静态资源，其余全收；
     * - `href` / 正文裸链接：要带配置特征（`.json`、`tvbox`、`provide/vod` 之类）才收，
     *   否则网盘、App 下载页这些无关链接会挤掉真正有用的候选。
     */
    private fun extractConfigLinks(html: String, baseUrl: String): List<String> {
        val base = runCatching { URI(baseUrl) }.getOrNull() ?: return emptyList()
        val out = LinkedHashSet<String>()

        fun resolveValue(raw: String): String? {
            var value = raw.trim().replace("&amp;", "&")
            // 正文里的裸链接后面常跟着中文标点
            while (value.isNotEmpty() && TRAILING_PUNCT.indexOf(value.last()) >= 0) {
                value = value.dropLast(1)
            }
            if (value.isEmpty()) return null
            val lowerRaw = value.lowercase()
            if (lowerRaw.startsWith("javascript:") || lowerRaw.startsWith("mailto:") ||
                lowerRaw.startsWith("data:") || lowerRaw.startsWith("#")
            ) {
                return null
            }
            val full = runCatching { base.resolve(value).toString() }.getOrNull() ?: return null
            if (!full.startsWith("http://") && !full.startsWith("https://")) return null
            if (full.equals(baseUrl, ignoreCase = true)) return null
            return full
        }

        // 复制区里的接口地址：几乎不会错，尽力多留几个
        fun addClipboard(raw: String) {
            val full = resolveValue(raw) ?: return
            if (ASSET_PATTERN.containsMatchIn(full.lowercase())) return
            out += full
        }

        fun addGeneric(raw: String) {
            val full = resolveValue(raw) ?: return
            val lower = full.lowercase()
            if (ASSET_PATTERN.containsMatchIn(lower)) return
            if (!MACCMS_PATTERN.containsMatchIn(lower) && !CONFIG_HINT.containsMatchIn(lower)) return
            out += full
        }

        CLIPBOARD_LINKS.findAll(html).forEach { addClipboard(it.groupValues[1]) }
        ATTRIBUTE_LINKS.findAll(html).forEach { addGeneric(it.groupValues[1]) }
        BARE_LINKS.findAll(html).forEach { addGeneric(it.value) }

        // 先试最像配置的：采集接口与 .json 排最前，其次带 tvbox/接口 特征的，
        // 最后才是 .bmp、无扩展名的短路径这类"可能是、也可能只是张图"的
        return out.sortedBy { link ->
            val lower = link.lowercase()
            when {
                lower.contains(".json") || MACCMS_PATTERN.containsMatchIn(lower) -> 0
                lower.contains("tvbox") || CONFIG_HINT.containsMatchIn(lower) -> 1
                lower.contains(".txt") -> 2
                else -> 3
            }
        }.take(MAX_CANDIDATES)
    }

    private companion object {
        const val TIMEOUT_GRACE_MS = 5_000L
        const val MAX_CANDIDATES = 8

        /** 导航页里逐个试链接的总时限；一个页面可能挂七八个接口，给足时间才能轮到能用的那个。 */
        const val CANDIDATE_BUDGET_MS = 30_000L

        /** 部分站点（如 box.iqinu.com）只对 TVBox 的 okhttp UA 返回配置。 */
        const val TVBOX_USER_AGENT = "okhttp/3.15.0"

        /**
         * 反过来，导航站一类只对浏览器 UA 吐网页。
         * 纯文本浏览器的 UA 容易被 CDN 拦，带齐 Chrome 的完整 UA 更稳。
         */
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"

        val HEX_PATTERN = Regex("^[0-9a-fA-F]+$")
        val SCHEME_ONLY = Regex("^(https?):(?!//)", RegexOption.IGNORE_CASE)
        val SCHEME_PREFIX = Regex("^[a-zA-Z][a-zA-Z0-9+.\\-]*://")
        val CLIPBOARD_LINKS = Regex(
            """data-clipboard-text\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        val ATTRIBUTE_LINKS = Regex(
            """(?:href|src|data-url|data-src|data-href)\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        val BARE_LINKS = Regex("""https?://[^\s"'<>()]+""", RegexOption.IGNORE_CASE)
        val MACCMS_PATTERN = Regex("api\\.php|provide/vod", RegexOption.IGNORE_CASE)

        /**
         * 真正的静态资源扩展名。
         * 注意别把 `.bmp` / `.txt` 算进来：TVBox 生态里 `.bmp` 经常是加密配置的伪装后缀，
         * 而 `.txt` 就是最普通的配置格式。
         */
        val ASSET_PATTERN = Regex(
            """\.(?:css|js|mjs|png|jpe?g|gif|webp|svg|ico|woff2?|ttf|eot|mp4|m3u8|html?)(?:[?#]|$)""",
            RegexOption.IGNORE_CASE,
        )
        val CONFIG_HINT = Regex("""tvbox|config|interface|接口|\.json|\.txt""", RegexOption.IGNORE_CASE)
        const val TRAILING_PUNCT = ".,;，。、:："
    }
}
