package com.verastream.data.source

import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.common.normalizeApiUrl
import com.verastream.core.common.originOf
import com.verastream.core.database.dao.CategoryDao
import com.verastream.core.database.dao.SourceDao
import com.verastream.core.database.entity.SourceEntity
import com.verastream.core.database.toEntity
import com.verastream.core.database.toModel
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.core.model.SourceHealth
import com.verastream.core.model.SourceType
import com.verastream.core.model.SubscriptionEntry
import com.verastream.core.model.SubscriptionParseResult
import com.verastream.data.source.jar.JarSourceClient
import com.verastream.data.source.js.JsSourceClient
import com.verastream.data.source.maccms.MacCmsClient
import com.verastream.data.source.maccms.MacCmsUrl
import com.verastream.data.source.py.PySourceClient
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 源的增删改查、健康检查与订阅导入。 */
@Singleton
class SourceRepository @Inject constructor(
    private val sourceDao: SourceDao,
    private val categoryDao: CategoryDao,
    private val client: MacCmsClient,
    private val jarClient: JarSourceClient,
    private val pyClient: PySourceClient,
    private val jsClient: JsSourceClient,
    private val settingsRepository: SettingsRepository,
    private val subscriptionParser: SubscriptionParser,
    private val dispatchers: AppDispatchers,
) {

    fun observeSources(): Flow<List<Source>> =
        sourceDao.observeAll().map { entities -> entities.map { it.toModel() } }

    suspend fun getSource(id: Long): Source? = withContext(dispatchers.io) {
        sourceDao.getById(id)?.toModel()
    }

    /**
     * 修正历史数据里被错误归一化的爬虫源。
     *
     * 旧版本设备同步会把 `csp_Xxx` 补成 `csp_Xxx/`、把 `.py`/`.js` 脚本地址末尾补斜杠，
     * 导致 jar 下载了却找不到爬虫入口、脚本地址失效，表现为「源里没有数据」。
     * 启动时静默修一次，避免用户必须重新同步才能用。
     */
    suspend fun repairLegacySourceTypes() = withContext(dispatchers.io) {
        sourceDao.getAll().forEach { entity ->
            val stored = runCatching { SourceType.valueOf(entity.type) }
                .getOrDefault(SourceType.CMS)
            val raw = entity.apiUrl.trim()
            val trimmed = raw.trimEnd('/')
            val inferred = when {
                stored != SourceType.CMS -> stored
                raw.startsWith("csp_") -> SourceType.JAR
                trimmed.endsWith(".py") || trimmed.contains(".py?") -> SourceType.PYTHON
                trimmed.endsWith(".js") || JS_QUERY.containsMatchIn(trimmed.lowercase()) -> SourceType.JS
                else -> SourceType.CMS
            }
            val fixedApi = if (inferred == SourceType.CMS) entity.apiUrl else trimmed
            if (inferred != stored || fixedApi != entity.apiUrl) {
                sourceDao.update(entity.copy(type = inferred.name, apiUrl = fixedApi))
            }
        }
    }

    suspend fun addSource(
        name: String,
        apiUrl: String,
        subscriptionName: String? = null,
    ): AppResult<Source> = withContext(dispatchers.io) {
        // 直接贴 `.py` / `.js` 地址时按脚本源保存，不能按采集接口处理；
        // 普通版没有 JS 运行时，`.js` 地址直接拒绝，避免存下一个永远不可用的源
        if (isJsApi(apiUrl)) {
            return@withContext AppResult.Failure(
                DataError.Parse("普通版不支持 JS 爬虫源，请改用采集接口或 JAR / Python 源"),
            )
        }
        val type = when {
            apiUrl.contains(".py") -> SourceType.PYTHON
            else -> SourceType.CMS
        }
        val normalized = if (type == SourceType.CMS) normalizeApiUrl(apiUrl) else apiUrl.trim()
        when {
            normalized.isBlank() || !(normalized.startsWith("http://") || normalized.startsWith("https://")) ->
                AppResult.Failure(DataError.Parse("接口地址需要以 http:// 或 https:// 开头"))

            sourceDao.getByKey(type.name, normalized, null) != null ->
                AppResult.Failure(DataError.Parse("该接口已经添加过了"))

            else -> {
                val id = sourceDao.insert(
                    SourceEntity(
                        name = name.trim().ifBlank { displayNameOf(normalized) },
                        apiUrl = normalized,
                        subscriptionName = subscriptionName,
                        createdAt = System.currentTimeMillis(),
                        type = type.name,
                    ),
                )
                val inserted = sourceDao.getById(id)
                if (inserted == null) {
                    AppResult.Failure(DataError.Unknown("保存源失败"))
                } else {
                    AppResult.Success(checkHealth(inserted.toModel()))
                }
            }
        }
    }

    suspend fun updateSource(source: Source, newApiUrl: String = source.apiUrl): AppResult<Source> =
        withContext(dispatchers.io) {
            // 爬虫源的 api 是 `csp_Xxx` 类名或 `.py` 地址，不能按接口地址规则补斜杠
            val normalized = if (source.type != SourceType.CMS) newApiUrl.trim() else normalizeApiUrl(newApiUrl)
            if (normalized.isBlank()) return@withContext AppResult.Failure(DataError.Parse("接口地址不能为空"))
            val apiChanged = normalized != source.apiUrl
            // 只改名称时不做重名检查：库里可能本来就存在同接口的历史重复源，
            // 否则用户改个名字都会被「该接口已经添加过了」挡下来，看起来就是保存不了。
            val conflict = if (apiChanged) {
                sourceDao.getByKey(source.type.name, normalized, source.jarUrl)
            } else {
                null
            }
            if (conflict != null && conflict.id != source.id) {
                return@withContext AppResult.Failure(DataError.Parse("该接口已经添加过了"))
            }
            sourceDao.updateMeta(
                id = source.id,
                name = source.name.trim().ifBlank { displayNameOf(normalized) },
                apiUrl = normalized,
                // 改地址通常是为了修好一个坏源，顺手把之前检测时被关掉的开关打开
                enabled = if (apiChanged) true else source.enabled,
                sortOrder = source.sortOrder,
            )
            categoryDao.deleteBySource(source.id)
            // 接口地址改过之后旧的检测结论就不作数了，重置成未检测，
            // 否则从首页 / 体检结果看会一直挂着「不可用」。
            if (apiChanged) {
                sourceDao.updateHealth(source.id, SourceHealth.UNKNOWN.name, null, 0, 0)
            }
            val updated = sourceDao.getById(source.id)?.toModel()
                ?: return@withContext AppResult.Failure(DataError.Unknown("源不存在"))
            AppResult.Success(updated)
        }

    suspend fun setEnabled(id: Long, enabled: Boolean) = withContext(dispatchers.io) {
        sourceDao.setEnabled(id, enabled)
    }

    /**
     * 把源直接排到列表最前：sortOrder 取当前最小值 - 1。
     * 这不是开关式的置顶/取消置顶，只是一个"移到最前"的排序动作，连续点击不同源时按点击顺序排列。
     */
    suspend fun moveToTop(id: Long) = withContext(dispatchers.io) {
        val all = sourceDao.getAll()
        val current = all.firstOrNull { it.id == id } ?: return@withContext
        val minSort = all.minOfOrNull { it.sortOrder } ?: 0
        // 已经在最前面就什么都不做，避免 sortOrder 无限减小
        if (current.sortOrder < minSort) return@withContext
        sourceDao.setSortOrder(id, minSort - 1)
    }

    suspend fun deleteSource(id: Long) = withContext(dispatchers.io) {
        categoryDao.deleteBySource(id)
        sourceDao.deleteById(id)
    }

    /**
     * 一键清除不可用的源：只删除检测为不可用（DEAD）的源及其分类缓存，
     * 不稳定（DEGRADED）与未检测（UNKNOWN）的源先保留。返回删除的条数。
     */
    suspend fun deleteUnhealthy(): Int = withContext(dispatchers.io) {
        val ids = sourceDao.getUnhealthyIds()
        if (ids.isEmpty()) return@withContext 0
        ids.forEach { categoryDao.deleteBySource(it) }
        sourceDao.deleteByIds(ids)
        ids.size
    }

    /**
     * 一键清除不稳定的源：删除检测为不稳定（DEGRADED）的源及其分类缓存，
     * 不可用（DEAD）的源仍交给「清除不可用的源」处理。返回删除的条数。
     */
    suspend fun deleteDegraded(): Int = withContext(dispatchers.io) {
        val ids = sourceDao.getDegradedIds()
        if (ids.isEmpty()) return@withContext 0
        ids.forEach { categoryDao.deleteBySource(it) }
        sourceDao.deleteByIds(ids)
        ids.size
    }

    /**
     * 一键清除已关闭的源：删除开关处于关闭状态的源及其分类缓存，返回删除的条数。
     * 检测失败会被自动关闭，因此这里包含检测不可用 / 不稳定的源，也包含用户手动关掉的源。
     */
    suspend fun deleteDisabled(): Int = withContext(dispatchers.io) {
        val ids = sourceDao.getDisabledIds()
        if (ids.isEmpty()) return@withContext 0
        ids.forEach { categoryDao.deleteBySource(it) }
        sourceDao.deleteByIds(ids)
        ids.size
    }

    /**
     * 上次启动因某个源崩溃（进程级 crash，多见于 Python / jar 爬虫脚本）：
     * 把它标记为不可用并关闭，让下次启动不再加载它。源已被删除时返回 null。
     */
    suspend fun disableCrashedSource(id: Long): Source? = withContext(dispatchers.io) {
        val entity = sourceDao.getById(id) ?: return@withContext null
        val updated = entity.copy(
            enabled = false,
            health = SourceHealth.DEAD.name,
            lastCheckedAt = System.currentTimeMillis(),
            failCount = DEAD_THRESHOLD,
        )
        sourceDao.update(updated)
        updated.toModel()
    }

    /**
     * 探测一次分类接口（采集站会再兜底试一次详情列表），成功记延迟，
     * 失败累计失败次数，连续 3 次置为不可用。
     * 检测结果同步回启用开关：可用就打开，不稳定 / 不可用就关闭；
     * 被自动关掉的源下次检测通了自己会打开，不需要人工逐个点回来。
     */
    suspend fun checkHealth(source: Source): Source = withContext(dispatchers.io) {
        val settings = settingsRepository.current()
        val startedAt = System.currentTimeMillis()
        val result = when (source.type) {
            SourceType.JAR -> withTimeoutOrNull(settings.readTimeoutMs + JAR_TIMEOUT_GRACE_MS) {
                jarClient.homeContent(source)
            } ?: AppResult.Failure(DataError.Timeout())

            SourceType.PYTHON -> withTimeoutOrNull(settings.readTimeoutMs + JAR_TIMEOUT_GRACE_MS) {
                pyClient.homeContent(source)
            } ?: AppResult.Failure(DataError.Timeout())

            SourceType.JS -> withTimeoutOrNull(settings.readTimeoutMs + JAR_TIMEOUT_GRACE_MS) {
                jsClient.homeContent(source)
            } ?: AppResult.Failure(DataError.Timeout())

            else -> {
                // 采集站不一定实现 ac=list：有的只认 ac=detail，用详情第一页再探一次，
                // 不能因为分类接口不支持就把一个能正常出片的源判成不稳定
                val listResult = client.fetch(source, MacCmsUrl.classes(source.apiUrl), settings)
                val usable = listResult is AppResult.Success &&
                    (listResult.value.classes.isNotEmpty() || listResult.value.vods.isNotEmpty())
                if (usable) {
                    listResult
                } else {
                    val detail = client.fetch(source, MacCmsUrl.list(source.apiUrl, null, 1), settings)
                    if (detail is AppResult.Success) {
                        detail
                    } else {
                        // TVBoxOS 的 type 4 采集接口只认 filter=true + ext，按它的写法再探一次
                        client.fetch(source, MacCmsUrl.filterList(source.apiUrl, null, 1), settings)
                            .takeIf { it is AppResult.Success } ?: listResult
                    }
                }
            }
        }
        val latency = System.currentTimeMillis() - startedAt
        val now = System.currentTimeMillis()

        when (result) {
            is AppResult.Success -> {
                sourceDao.updateHealth(source.id, SourceHealth.OK.name, latency, now, 0)
                sourceDao.setEnabled(source.id, true)
                source.copy(
                    health = SourceHealth.OK,
                    latencyMs = latency,
                    lastCheckedAt = now,
                    failCount = 0,
                    enabled = true,
                )
            }

            is AppResult.Failure -> {
                val failCount = source.failCount + 1
                val health = if (failCount >= DEAD_THRESHOLD) SourceHealth.DEAD else SourceHealth.DEGRADED
                sourceDao.updateHealth(source.id, health.name, source.latencyMs, now, failCount)
                // 不稳定也关掉：坏源留在开启状态会让首屏和搜索一直卡在它身上
                sourceDao.setEnabled(source.id, false)
                source.copy(
                    health = health,
                    lastCheckedAt = now,
                    failCount = failCount,
                    enabled = false,
                )
            }
        }
    }

    /**
     * 并发体检全部源，用于源管理页的"检测全部"。
     * [onProgress] 在每完成一个源时回调（已完成数, 总数），供界面显示进度；
     * [onChecking] 在单个源开始/结束检测时回调，界面据此在被检测的那一行显示转圈。
     */
    suspend fun checkAll(
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onChecking: (id: Long, checking: Boolean) -> Unit = { _, _ -> },
        /** 只检测满足条件的源（例如未检测的、不稳定/不可用的）。 */
        filter: (Source) -> Boolean = { true },
    ): Unit = withContext(dispatchers.io) {
        val sources = sourceDao.getAll().map { it.toModel() }.filter(filter)
        val total = sources.size
        val finished = AtomicInteger(0)
        onProgress(0, total)
        // 采集站只是普通的 HTTP 请求，可以多开几条线；爬虫源要下载 jar、初始化运行时，
        // 并发太高会互相抢 CPU，单独限流
        val cmsSlots = Semaphore(CMS_CONCURRENCY)
        val jarSlots = Semaphore(JAR_CONCURRENCY)
        // 同一个站点（同域名）的接口串行检测：并发打同一个站容易被限流，
        // 结果是一批本来能用的源被判成失效；不同站点之间照常并发
        coroutineScope {
            sources
                .groupBy(::checkGroupKey)
                .values
                .map { group ->
                    async {
                        group.forEach { source ->
                            val slots = if (source.type != SourceType.CMS) jarSlots else cmsSlots
                            onChecking(source.id, true)
                            try {
                                // 不用 chunked 分批：一批里最慢的源会拖住后面整批，
                                // 信号量是连续调度，空出槽位立刻补下一个源
                                slots.withPermit { checkHealth(source) }
                            } finally {
                                onChecking(source.id, false)
                            }
                            onProgress(finished.incrementAndGet(), total)
                        }
                    }
                }
                .awaitAll()
        }
        // 收尾兜底：单个源检测时就写过一次开关，这里再按本次结果整批回写一遍。
        // 某个源中途抛异常、或异常被上层吞掉时，最终落库的开关也一定和检测结论一致。
        // 分块是因为 SQLite 的变量数上限，源很多时不至于一条 SQL 塞爆。
        sources.map { it.id }.chunked(SYNC_CHUNK_SIZE).forEach { chunk ->
            runCatching { sourceDao.syncEnabledFor(chunk) }
        }
    }

    /** 检测分组：采集站按域名归组（同一站点串行），爬虫源各自一组。 */
    private fun checkGroupKey(source: Source): String =
        if (source.type != SourceType.CMS) {
            "spider:${source.id}"
        } else {
            originOf(source.apiUrl) ?: "api:${source.id}"
        }

    /** 聚合请求的成败回写健康状态。 */
    suspend fun recordOutcome(source: Source, success: Boolean, latencyMs: Long? = null) =
        withContext(dispatchers.io) {
            val now = System.currentTimeMillis()
            if (success) {
                sourceDao.updateHealth(source.id, SourceHealth.OK.name, latencyMs, now, 0)
            } else {
                val failCount = source.failCount + 1
                val health = if (failCount >= DEAD_THRESHOLD) SourceHealth.DEAD else SourceHealth.DEGRADED
                sourceDao.updateHealth(source.id, health.name, source.latencyMs, now, failCount)
            }
        }

    suspend fun importSubscription(
        raw: String,
        subscriptionName: String? = null,
    ): AppResult<ImportSummary> = withContext(dispatchers.io) {
        when (val parsed = subscriptionParser.parse(raw)) {
            is AppResult.Failure -> parsed
            is AppResult.Success ->
                AppResult.Success(
                    importEntries(
                        entries = parsed.value.entries,
                        skippedEntries = parsed.value.skipped,
                        subscriptionName = subscriptionName,
                    ),
                )
        }
    }

    /** 把解析好的条目写入数据库，已有的接口更新名称与启用状态，不做重复插入。 */
    suspend fun importEntries(
        entries: List<SubscriptionEntry>,
        skippedEntries: List<SubscriptionParseResult.SkippedEntry> = emptyList(),
        subscriptionName: String? = null,
    ): ImportSummary = withContext(dispatchers.io) {
        var added = 0
        var updated = 0
        val skipped = skippedEntries.toMutableList()
        val now = System.currentTimeMillis()
        // 同一个 csp 类 + 同一个 jar 常被一个订阅复用成多个站点（ext 不同），
        // 在 TVBox 里它们是并列的独立源；按 (api, jar) 合并会把「哔哔合集/少儿教育/小学课堂…」这类全丢掉。
        val jarSources = if (entries.any { it.type == SourceType.JAR }) {
            sourceDao.getAll().filter { it.type == SourceType.JAR.name }.toMutableList()
        } else {
            mutableListOf()
        }

        entries.forEach { entry ->
            // Lite 版没有爬虫运行时，订阅里的爬虫源直接跳过，并在导入结果里说明原因
            if (entry.type == SourceType.JAR && !jarClient.isSupported) {
                skipped += SubscriptionParseResult.SkippedEntry(entry.name, "Lite 版不支持爬虫源")
                return@forEach
            }
            if (entry.type == SourceType.PYTHON && !pyClient.isSupported) {
                skipped += SubscriptionParseResult.SkippedEntry(entry.name, "Lite 版不支持 Python 源")
                return@forEach
            }
            if (entry.type == SourceType.JS && !jsClient.isSupported) {
                skipped += SubscriptionParseResult.SkippedEntry(entry.name, "当前版本不支持 JS 源")
                return@forEach
            }
            // 爬虫源的 api 是 `csp_Xxx` 类名或脚本地址，不能按接口地址规则补斜杠
            val normalized = if (entry.type != SourceType.CMS) entry.api.trim() else normalizeApiUrl(entry.api)
            if (normalized.isBlank()) {
                skipped += SubscriptionParseResult.SkippedEntry(entry.name, "接口地址为空")
                return@forEach
            }
            // 脚本相对路径只有经订阅链接导入时才能按配置地址补全，粘贴 JSON 时无从推断
            if ((entry.type == SourceType.PYTHON || entry.type == SourceType.JS) &&
                !normalized.startsWith("http")
            ) {
                skipped += SubscriptionParseResult.SkippedEntry(
                    entry.name,
                    "${if (entry.type == SourceType.PYTHON) "Python" else "JS"} 源是相对路径「$normalized」，请通过订阅链接重新导入",
                )
                return@forEach
            }
            val jarUrl = entry.jarUrl?.trim()?.takeIf { it.isNotEmpty() }
            val entryExt = entry.ext?.takeIf { it.isNotBlank() }
            // 粘贴配置时没有基准地址，相对 ext 补不全；此时直接给明确原因，
            // 否则 XBPQ 这类规则爬虫会在 init 里 substring(0, -1) 崩掉。
            if (entry.type == SourceType.JAR && isUnresolvedRelativePath(entryExt)) {
                skipped += SubscriptionParseResult.SkippedEntry(
                    entry.name,
                    "爬虫规则 ext 是相对路径「$entryExt」，请通过订阅链接重新导入",
                )
                return@forEach
            }
            val existing = if (entry.type == SourceType.JAR) {
                jarSources.firstOrNull {
                    it.apiUrl == normalized &&
                        it.jarUrl.orEmpty().trim() == jarUrl.orEmpty() &&
                        it.ext.orEmpty() == entryExt.orEmpty()
                } ?: jarSources.firstOrNull {
                    // 旧版本把相对 ext 原样存进了库，重导入时按文件名认回同一个源，顺手换成完整地址
                    it.apiUrl == normalized &&
                        it.jarUrl.orEmpty().trim() == jarUrl.orEmpty() &&
                        isSameRelativePath(it.ext, entryExt)
                } ?: findLegacyJarSource(normalized, jarUrl, entryExt)
            } else {
                sourceDao.getByKey(entry.type.name, normalized, null)
            }
            if (existing == null) {
                sourceDao.insert(
                    SourceEntity(
                        name = entry.name.trim().ifBlank { displayNameOf(normalized) },
                        apiUrl = normalized,
                        enabled = entry.enabled,
                        subscriptionName = subscriptionName,
                        createdAt = now,
                        type = entry.type.name,
                        jarUrl = jarUrl,
                        ext = entry.ext?.takeIf { it.isNotBlank() },
                    ),
                )
                added++
            } else {
                sourceDao.updateMeta(
                    id = existing.id,
                    name = entry.name.trim().ifBlank { existing.name },
                    apiUrl = normalized,
                    enabled = entry.enabled,
                    sortOrder = existing.sortOrder,
                )
                // 爬虫 jar 与 ext 以订阅里的最新配置为准（也顺手修好旧的相对路径）
                if (entry.type == SourceType.JAR) {
                    sourceDao.updateJar(existing.id, jarUrl, entry.ext?.takeIf { it.isNotBlank() })
                }
                // Python / JS 源没有 jar，只同步 ext
                if (entry.type == SourceType.PYTHON || entry.type == SourceType.JS) {
                    sourceDao.updateJar(existing.id, null, entry.ext?.takeIf { it.isNotBlank() })
                }
                updated++
            }
        }
        ImportSummary(added = added, updated = updated, skipped = skipped)
    }

    /**
     * 旧版本把 `./spider.jar` 这类相对地址原样存进了库，导致打开源时报「找不到 jar 文件」。
     * 重新导入时按「爬虫类名 + jar 文件名」把它们认回同一个源，直接修好地址。
     */
    private suspend fun findLegacyJarSource(api: String, jarUrl: String?, ext: String?): SourceEntity? {
        if (jarUrl.isNullOrBlank()) return null
        val fileName = jarUrl.substringBefore(";md5;").trim().substringAfterLast('/')
        return sourceDao.getAll().firstOrNull { entity ->
            entity.type == SourceType.JAR.name &&
                entity.apiUrl == api &&
                entity.ext.orEmpty() == ext.orEmpty() &&
                entity.jarUrl.orEmpty().let { legacy ->
                    !legacy.startsWith("http") &&
                        legacy.substringBefore(";md5;").trim().substringAfterLast('/') == fileName
                }
        }
    }

    /** 通过订阅导入时应已补成 http 地址；还是相对路径说明来源没有基准地址。 */
    private fun isUnresolvedRelativePath(ext: String?): Boolean {
        val raw = ext?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (raw.startsWith("http") || raw.startsWith("//") || raw.startsWith("{") || raw.startsWith("[")) {
            return false
        }
        return raw.startsWith("./") || raw.startsWith("../")
    }

    /** 旧版本存的相对 ext（`./XBPQ/4k.json`）与新导入的完整地址指向同一个规则文件。 */
    private fun isSameRelativePath(oldExt: String?, newExt: String?): Boolean {
        if (oldExt.isNullOrBlank() || newExt.isNullOrBlank()) return false
        if (oldExt.startsWith("http") || oldExt.startsWith("{")) return false
        val oldName = oldExt.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val newName = newExt.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return oldName.isNotBlank() && oldName == newName
    }

    private fun displayNameOf(apiUrl: String): String {
        val host = apiUrl.substringAfter("://").substringBefore('/').substringBefore('?')
        return host.removePrefix("www.").ifBlank { "未命名源" }
    }

    /** 与订阅解析一致：`.js` 结尾或 `.js?xxx` 都算 JS 源。 */
    private fun isJsApi(api: String): Boolean {
        val lower = api.lowercase()
        return lower.endsWith(".js") || JS_QUERY.containsMatchIn(lower)
    }

    private companion object {
        const val DEAD_THRESHOLD = 3

        /** 采集站检测的并发数：纯 HTTP 请求，多开不心疼。 */
        const val CMS_CONCURRENCY = 6

        /** 爬虫源检测的并发数：每个都要下载 jar 并初始化运行时，串一点更稳。 */
        const val JAR_CONCURRENCY = 2

        /** 爬虫检测在用户设置的读超时之上再宽限的时间，用来容纳 jar 下载与初始化。 */
        const val JAR_TIMEOUT_GRACE_MS = 10_000L

        /** 体检收尾回写开关时一条 SQL 处理多少个 id（SQLite 变量数有限，分块更安全）。 */
        const val SYNC_CHUNK_SIZE = 200

        /** `.js?xxx` / `.js#xxx` 这类带参数的脚本地址。 */
        val JS_QUERY = Regex("""\.js[?#]""")
    }
}
