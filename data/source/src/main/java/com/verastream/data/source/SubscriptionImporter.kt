package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DataError
import com.verastream.core.model.LiveSource
import com.verastream.core.model.SourceType
import com.verastream.core.model.SubscriptionEntry
import com.verastream.core.model.SubscriptionParseResult
import com.verastream.data.source.live.LiveSourceStore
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
    private val liveSourceStore: LiveSourceStore,
) {

    suspend fun importFromLink(link: String): AppResult<ImportSummary> {
        val settings = settingsRepository.current()
        val entries = mutableListOf<SubscriptionEntry>()
        val skipped = mutableListOf<SubscriptionParseResult.SkippedEntry>()
        val lives = mutableListOf<LiveSource>()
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
                    lives += parsed.value.lives
                    parsed.value.subscriptionUrls
                        .take(MAX_SUB_CONFIGS)
                        .forEach { walk(resolveUrl(it, fetched.configUrl), depth + 1) }
                }
            }
        }

        walk(link, 0)

        // 订阅里可能只有直播没有点播站点，先把直播源记下来再判断是否报错
        liveSourceStore.merge(lives)

        if (entries.isEmpty()) {
            return AppResult.Failure(DataError.Parse(skipped.firstOrNull()?.reason ?: "没有解析到可用的源"))
        }
        return AppResult.Success(
            sourceRepository.importEntries(
                entries = entries,
                skippedEntries = skipped,
                subscriptionName = hostOf(link),
            ),
        )
    }

    private fun hostOf(link: String): String =
        link.substringAfter("://", link).substringBefore('/').removePrefix("www.").ifBlank { link }

    /** TVBox 配置里的爬虫 jar / Python / JS 脚本常写成相对路径，要按配置文件自身的地址补全。 */
    private fun resolveLocations(
        entries: List<SubscriptionEntry>,
        configUrl: String,
    ): List<SubscriptionEntry> = entries.map { entry ->
        when (entry.type) {
            SourceType.JAR -> entry.copy(jarUrl = resolveJar(entry.jarUrl, configUrl))
            SourceType.PYTHON, SourceType.JS -> entry.copy(api = resolveUrl(entry.api, configUrl))
            else -> entry
        }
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
    }
}
