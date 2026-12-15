package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DataError
import com.verastream.core.model.LiveSource
import com.verastream.core.model.ParseApi
import com.verastream.core.model.SourceType
import com.verastream.core.model.SubscriptionEntry
import com.verastream.core.model.SubscriptionParseResult
import com.verastream.data.source.jar.JarDownloadManager
import com.verastream.data.source.live.LivePlaylists
import com.verastream.data.source.live.LiveSourceStore
import com.verastream.data.source.parse.ParseApiStore
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 在线订阅导入：拉取配置 → 解析（自动解密 TVBox 加密配置）→
 * 多仓（`urls`）里的子配置继续拉一层 → 合并后统一入库。
 */
@Singleton
class SubscriptionImporter @Inject constructor(
    private val fetcher: SubscriptionFetcher,
    private val parser: SubscriptionParser,
    private val sourceRepository: SourceRepository,
    private val settingsRepository: SettingsRepository,
    private val jarDownloads: JarDownloadManager,
    private val liveSourceStore: LiveSourceStore,
    private val parseApiStore: ParseApiStore,
) {

    suspend fun importFromLink(link: String): AppResult<ImportSummary> {
        val settings = settingsRepository.current()
        val entries = mutableListOf<SubscriptionEntry>()
        val skipped = mutableListOf<SubscriptionParseResult.SkippedEntry>()
        val lives = mutableListOf<LiveSource>()
        val parses = mutableListOf<ParseApi>()
        val visited = mutableSetOf<String>()

        suspend fun walk(url: String, depth: Int) {
            if (depth > MAX_DEPTH || !visited.add(url)) return
            val host = hostOf(url)
            val fetched = when (val result = fetcher.fetchResolved(url, settings)) {
                is AppResult.Failure -> {
                    skipped += SubscriptionParseResult.SkippedEntry(host, result.error.message ?: "获取失败")
                    return
                }

                is AppResult.Success -> result.value
            }
            when (val parsed = parser.parse(fetched.body)) {
                is AppResult.Failure ->
                    skipped += SubscriptionParseResult.SkippedEntry(host, parsed.error.message ?: "解析失败")

                is AppResult.Success -> {
                    // 导航页里的配置是从别的地址拉到的，相对路径要按那个地址补全
                    entries += resolveLocations(parsed.value.entries, fetched.configUrl)
                    skipped += parsed.value.skipped
                    // 直播源的列表地址 / 脚本地址同样可能是 "./live.txt" 这类相对路径，
                    // 以前不补全会整条丢掉，直播页就只剩「还没有直播源」
                    lives += parsed.value.lives.map { resolveLive(it, fetched.configUrl) }
                    // 解析接口的地址也可能写成相对路径，按拉到这个配置的地址补全
                    parses += parsed.value.parses.map { it.copy(url = resolveUrl(it.url, fetched.configUrl)) }
                    parsed.value.subscriptionUrls
                        .take(MAX_SUB_CONFIGS)
                        .forEach { walk(resolveUrl(it, fetched.configUrl), depth + 1) }
                }
            }
        }

        walk(link, 0)

        // 订阅里可能只有直播没有点播站点，先把直播源记下来再判断是否报错
        liveSourceStore.merge(lives)
        parseApiStore.merge(parses)

        if (entries.isEmpty()) {
            return AppResult.Failure(DataError.Parse(skipped.firstOrNull()?.reason ?: "没有解析到可用的源"))
        }
        val summary = sourceRepository.importEntries(
            entries = entries,
            skippedEntries = skipped,
            subscriptionName = hostOf(link),
        )
        // Java 爬虫源导入后立刻后台下载爬虫包，第一次点开时就不用等下载；
        // Lite 版的 JarDownloadManager 里 prefetch 是空操作。
        entries.filter { it.type == SourceType.JAR }
            .distinctBy { it.jarUrl.orEmpty() }
            .forEach { entry ->
                entry.jarUrl?.takeIf { it.isNotBlank() }?.let { jarDownloads.prefetch(it, entry.name) }
            }
        return AppResult.Success(summary)
    }

    private fun hostOf(link: String): String =
        link.substringAfter("://", link).substringBefore('/').removePrefix("www.").ifBlank { link }

    /** TVBox 配置里的爬虫 jar / Python / JS 脚本常写成相对路径，要按配置文件自身的地址补全。 */
    private fun resolveLocations(
        entries: List<SubscriptionEntry>,
        configUrl: String,
    ): List<SubscriptionEntry> = entries.map { entry ->
        when (entry.type) {
            SourceType.JAR -> entry.copy(
                jarUrl = resolveJar(entry.jarUrl, configUrl),
                // 规则类爬虫（XBPQ 等）的 ext 经常写成 "./XBPQ/xxx.json"：
                // 不解成完整地址的话，爬虫会把相对路径当成 "key:value" 文本去 indexOf(":")，
                // 拿到 -1 再 substring(0, -1)，直接抛 StringIndexOutOfBoundsException。
                ext = resolveExt(entry.ext, configUrl),
            )

            SourceType.PYTHON, SourceType.JS -> entry.copy(api = resolveUrl(entry.api, configUrl))
            else -> entry
        }
    }

    /**
     * ext 只有「看起来是相对文件路径」时才补全：
     * JSON 规则文本、绝对地址、规则字符串（含 `:`、`###` 等）都原样保留，避免把普通参数拼成 URL。
     */
    private fun resolveExt(ext: String?, configUrl: String): String? {
        val raw = ext?.trim()?.takeIf { it.isNotEmpty() } ?: return ext
        if (raw.startsWith("{") || raw.startsWith("[")) return ext
        if (raw.startsWith("http://") || raw.startsWith("https://")) return ext
        if (raw.startsWith("//")) return "https:$raw"
        if (raw.startsWith("file") || raw.startsWith("assets")) return ext
        val path = raw.substringBefore('?').substringBefore('#')
        val looksLikePath = raw.startsWith("./") || raw.startsWith("../") || PATH_PATTERN.matches(path)
        if (!looksLikePath) return ext
        return resolveUrl(raw, configUrl)
    }

    /**
     * 直播源的地址分两种：
     * - 列表源：`url` 指向 txt / m3u / json，相对路径按配置地址补全；
     * - 爬虫源：`api` 指向 jar 里的类名（`csp_Live`）或 js / py 脚本，只有脚本路径才补全。
     * `proxy://` 与 `clan://` 原样保留：它们由直播页自己解释，拼成 http 反而会坏。
     */
    private fun resolveLive(source: LiveSource, configUrl: String): LiveSource = source.copy(
        url = resolveLiveUrl(source.url, configUrl),
        api = source.api?.let { resolveLiveApi(it, configUrl) },
    )

    private fun resolveLiveUrl(url: String, configUrl: String): String {
        val raw = url.trim()
        if (raw.isEmpty()) return raw
        if (raw.startsWith("proxy://", ignoreCase = true) || LivePlaylists.isLocalFile(raw)) return raw
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        return resolveUrl(raw, configUrl)
    }

    private fun resolveLiveApi(api: String, configUrl: String): String {
        val raw = api.trim()
        if (raw.isEmpty()) return raw
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        // jar 里的类名（csp_XXX）不是地址，不能拼成 URL
        if (!raw.contains('/') && !raw.contains('.')) return raw
        val path = raw.substringBefore('?')
        val looksLikePath = raw.startsWith("./") || raw.startsWith("../") || PATH_PATTERN.matches(path)
        return if (looksLikePath) resolveUrl(raw, configUrl) else raw
    }

    private fun resolveJar(jar: String?, configUrl: String): String? {
        val raw = jar?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val path = raw.substringBefore(";md5;").trim()
        if (path.startsWith("file") || path.startsWith("assets")) return raw
        val md5 = raw.substringAfter(";md5;", "").trim()
        val suffix = if (md5.isEmpty()) "" else ";md5;$md5"
        return resolveUrl(path, configUrl) + suffix
    }

    /** 相对地址按配置文件地址补全；已经是完整 http 地址的原样返回。 */
    private fun resolveUrl(path: String, configUrl: String): String {
        val raw = path.trim()
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        return when {
            raw.startsWith("//") -> "https:$raw"
            else -> runCatching { java.net.URI(configUrl).resolve(raw).toString() }.getOrNull()
                ?: configUrl.substringBeforeLast('/') + "/" + raw.removePrefix("./")
        }
    }

    private companion object {
        const val MAX_DEPTH = 2
        const val MAX_SUB_CONFIGS = 5

        /** 相对路径 + 规则文件后缀；文件名可能带中文，所以不能用 \w。 */
        val PATH_PATTERN = Regex("""^[^\s:{}]+\.(json|txt|js|py)$""", RegexOption.IGNORE_CASE)
    }
}
