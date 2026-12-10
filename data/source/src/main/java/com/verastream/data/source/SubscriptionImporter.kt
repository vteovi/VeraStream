package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DataError
import com.verastream.core.model.SourceType
import com.verastream.core.model.SubscriptionEntry
import com.verastream.core.model.SubscriptionParseResult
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
) {

    suspend fun importFromLink(link: String): AppResult<ImportSummary> {
        val settings = settingsRepository.current()
        val entries = mutableListOf<SubscriptionEntry>()
        val skipped = mutableListOf<SubscriptionParseResult.SkippedEntry>()
        val visited = mutableSetOf<String>()

        suspend fun walk(url: String, depth: Int) {
            if (depth > MAX_DEPTH || !visited.add(url)) return
            val host = hostOf(url)
            val raw = when (val fetched = fetcher.fetch(url, settings)) {
                is AppResult.Failure -> {
                    skipped += SubscriptionParseResult.SkippedEntry(host, fetched.error.message ?: "获取失败")
                    return
                }

                is AppResult.Success -> fetched.value
            }
            when (val parsed = parser.parse(raw)) {
                is AppResult.Failure ->
                    skipped += SubscriptionParseResult.SkippedEntry(host, parsed.error.message ?: "解析失败")

                is AppResult.Success -> {
                    entries += resolveJars(parsed.value.entries, url)
                    skipped += parsed.value.skipped
                    parsed.value.subscriptionUrls
                        .take(MAX_SUB_CONFIGS)
                        .forEach { walk(it, depth + 1) }
                }
            }
        }

        walk(link, 0)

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

    /** TVBox 配置里的爬虫 jar 常写成 `./spider.jar`，要按配置文件自身的地址补全。 */
    private fun resolveJars(
        entries: List<SubscriptionEntry>,
        configUrl: String,
    ): List<SubscriptionEntry> = entries.map { entry ->
        if (entry.type != SourceType.JAR) entry else entry.copy(jarUrl = resolveJar(entry.jarUrl, configUrl))
    }

    private fun resolveJar(jar: String?, configUrl: String): String? {
        val raw = jar?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val path = raw.substringBefore(";md5;").trim()
        if (path.startsWith("http://") || path.startsWith("https://") ||
            path.startsWith("file") || path.startsWith("assets")
        ) {
            return raw
        }
        val md5 = raw.substringAfter(";md5;", "").trim()
        val suffix = if (md5.isEmpty()) "" else ";md5;$md5"
        val resolved = when {
            path.startsWith("//") -> "https:$path"
            else -> runCatching { java.net.URI(configUrl).resolve(path).toString() }.getOrNull()
                ?: configUrl.substringBeforeLast('/') + "/" + path.removePrefix("./")
        }
        return resolved + suffix
    }

    private companion object {
        const val MAX_DEPTH = 2
        const val MAX_SUB_CONFIGS = 5
    }
}
