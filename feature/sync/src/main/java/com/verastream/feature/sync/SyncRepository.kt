package com.verastream.feature.sync

import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.normalizeApiUrl
import com.verastream.core.database.dao.FavoriteDao
import com.verastream.core.database.dao.SourceDao
import com.verastream.core.database.dao.WatchHistoryDao
import com.verastream.core.database.entity.FavoriteEntity
import com.verastream.core.database.entity.SourceEntity
import com.verastream.core.database.entity.WatchHistoryEntity
import com.verastream.core.datastore.RawPreference
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.SourceType
import com.verastream.data.source.jar.JarDownloadManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 设备同步的数据层：把本机数据导出成 JSON，或把对方的数据合并进本机。
 *
 * 合并原则是「只增改、不删除」：源按接口地址匹配，收藏与播放记录按 (源, 影片) 匹配，
 * 播放进度取更新时间较新的一份。两端数据库里的源 id 并不相同，所以收藏、记录、
 * 按源存的设置都带着源接口地址，导入时再换成本机的源 id。
 */
@Singleton
class SyncRepository @Inject constructor(
    private val sourceDao: SourceDao,
    private val favoriteDao: FavoriteDao,
    private val watchHistoryDao: WatchHistoryDao,
    private val settingsRepository: SettingsRepository,
    private val jarDownloads: JarDownloadManager,
    private val dispatchers: AppDispatchers,
) {

    /** 按勾选的类别导出为 JSON 字节，共享端每次请求都重新导出，保证拿到的是最新数据。 */
    suspend fun exportJson(scopes: Set<SyncScope>): ByteArray = withContext(dispatchers.io) {
        val sources = sourceDao.getAll()
        val idToApiUrl = sources.associate { it.id to it.apiUrl }
        val data = JSONObject()

        if (SyncScope.SOURCES in scopes) {
            data.put(
                "sources",
                JSONArray().apply { sources.forEach { put(it.toJson()) } },
            )
        }
        if (SyncScope.FAVORITES in scopes) {
            data.put(
                "favorites",
                JSONArray().apply {
                    favoriteDao.getAll().forEach { put(it.toJson(idToApiUrl[it.sourceId])) }
                },
            )
        }
        if (SyncScope.HISTORY in scopes) {
            data.put(
                "history",
                JSONArray().apply {
                    watchHistoryDao.getAll().forEach { put(it.toJson(idToApiUrl[it.sourceId])) }
                },
            )
        }
        if (SyncScope.SETTINGS in scopes) {
            data.put(
                "settings",
                JSONArray().apply {
                    settingsRepository.snapshot().forEach { (key, raw) ->
                        put(
                            JSONObject().apply {
                                put("key", key)
                                put("type", raw.type)
                                put("value", raw.value)
                                // 按源存的设置要带上源地址，否则对方的源 id 对不上
                                val prefix = SettingsRepository.perSourcePrefix(key)
                                val sourceId = prefix?.let { key.removePrefix(it).toLongOrNull() }
                                val apiUrl = sourceId?.let { idToApiUrl[it] }
                                if (apiUrl != null) put("sourceApiUrl", apiUrl)
                            },
                        )
                    }
                },
            )
        }

        JSONObject().apply {
            put("app", "VeraStream")
            put("version", PROTOCOL_VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("data", data)
        }.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * 把对方的数据合并进本机，只处理 [scopes] 里勾选的类别（对方可能共享了更多）。
     * [onProgress] 每处理一类数据时回调（类别, 已处理条数, 总条数）。
     */
    suspend fun importJson(
        bytes: ByteArray,
        scopes: Set<SyncScope>,
        onProgress: (scope: SyncScope, done: Int, total: Int) -> Unit = { _, _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): SyncImportSummary = withContext(dispatchers.io) {
        val root = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }
            .getOrElse { throw SyncException("对方返回的数据不是合法 JSON，可能传到一半被截断了") }
        val data = root.optJSONObject("data") ?: throw SyncException("对方返回的数据缺少 data 字段")

        val counts = linkedMapOf<SyncScope, Int>()
        // 远端源 id -> 本机源 id，收藏、记录与按源设置都靠它换算
        val remoteToLocalId = mutableMapOf<Long, Long>()
        var localByApiUrl = sourceDao.getAll().associateBy { sourceKey(it.apiUrl) }

        if (SyncScope.SOURCES in scopes) {
            val array = data.optJSONArray("sources") ?: JSONArray()
            var changed = 0
            // 导入的爬虫 jar 统一在最后后台预热，避免阻塞同步流程
            val jarPrefetches = linkedMapOf<String, String>()
            for (index in 0 until array.length()) {
                if (isCancelled()) throw SyncCancelled()
                val item = array.optJSONObject(index) ?: continue
                val type = runCatching {
                    SourceType.valueOf(item.optString("type", SourceType.CMS.name))
                }.getOrDefault(SourceType.CMS)
                // 只有采集站能按接口地址规则归一化；爬虫源是 `csp_Xxx` 类名、
                // Python/JS 是脚本地址，补斜杠或去查询串会让爬虫找不到入口
                val rawApi = item.optString("apiUrl").trim()
                val apiUrl = if (type == SourceType.CMS) normalizeApiUrl(rawApi) else rawApi
                if (apiUrl.isBlank()) continue
                val jarUrl = item.optString("jarUrl").takeIf { it.isNotBlank() }
                val ext = item.optString("ext").takeIf { it.isNotBlank() }
                val existing = localByApiUrl[sourceKey(apiUrl)]
                if (existing == null) {
                    val newId = sourceDao.insert(
                        SourceEntity(
                            name = item.optString("name").ifBlank { apiUrl },
                            apiUrl = apiUrl,
                            enabled = item.optBoolean("enabled", true),
                            sortOrder = item.optInt("sortOrder", 0),
                            subscriptionName = item.optString("subscriptionName").takeIf { it.isNotBlank() },
                            createdAt = item.optLong("createdAt", System.currentTimeMillis()),
                            type = type.name,
                            jarUrl = jarUrl,
                            ext = ext,
                        ),
                    )
                    if (newId > 0L) {
                        remoteToLocalId[item.optLong("id")] = newId
                        changed++
                    }
                } else {
                    sourceDao.updateMeta(
                        id = existing.id,
                        name = item.optString("name").ifBlank { existing.name },
                        apiUrl = apiUrl,
                        enabled = item.optBoolean("enabled", existing.enabled),
                        sortOrder = item.optInt("sortOrder", existing.sortOrder),
                    )
                    // 旧版本同步只传了接口地址，这里顺手把类型、jar 与 ext 修正回来
                    sourceDao.updateTypeAndJar(existing.id, type.name, jarUrl, ext)
                    remoteToLocalId[item.optLong("id")] = existing.id
                    changed++
                }
                if (type == SourceType.JAR && !jarUrl.isNullOrBlank()) {
                    jarPrefetches[jarUrl] = item.optString("name").ifBlank { apiUrl }
                }
                onProgress(SyncScope.SOURCES, index + 1, array.length())
            }
            counts[SyncScope.SOURCES] = changed
            // 爬虫源同步过来后自动下载 jar，对方设备不用再手动打开每个源触发下载
            jarPrefetches.forEach { (jarUrl, label) -> jarDownloads.prefetch(jarUrl, label) }
            // 新增的源也要进索引，后面按接口地址匹配收藏时才能找到
            localByApiUrl = sourceDao.getAll().associateBy { sourceKey(it.apiUrl) }
        }

        if (SyncScope.FAVORITES in scopes) {
            val array = data.optJSONArray("favorites") ?: JSONArray()
            var changed = 0
            for (index in 0 until array.length()) {
                if (isCancelled()) throw SyncCancelled()
                val item = array.optJSONObject(index) ?: continue
                val localSourceId = resolveSourceId(item, remoteToLocalId, localByApiUrl)
                val vodId = item.optString("vodId")
                if (localSourceId != null && vodId.isNotBlank()) {
                    val incoming = FavoriteEntity(
                        sourceId = localSourceId,
                        sourceName = item.optString("sourceName"),
                        vodId = vodId,
                        vodName = item.optString("vodName"),
                        vodPic = item.optString("vodPic").takeIf { it.isNotBlank() },
                        addedAt = item.optLong("addedAt", System.currentTimeMillis()),
                    )
                    val existing = favoriteDao.get(localSourceId, vodId)
                    if (existing == null || incoming.addedAt > existing.addedAt) {
                        favoriteDao.insert(incoming)
                        changed++
                    }
                }
                onProgress(SyncScope.FAVORITES, index + 1, array.length())
            }
            counts[SyncScope.FAVORITES] = changed
        }

        if (SyncScope.HISTORY in scopes) {
            val array = data.optJSONArray("history") ?: JSONArray()
            var changed = 0
            for (index in 0 until array.length()) {
                if (isCancelled()) throw SyncCancelled()
                val item = array.optJSONObject(index) ?: continue
                val localSourceId = resolveSourceId(item, remoteToLocalId, localByApiUrl)
                val vodId = item.optString("vodId")
                if (localSourceId != null && vodId.isNotBlank()) {
                    val incoming = WatchHistoryEntity(
                        sourceId = localSourceId,
                        sourceName = item.optString("sourceName"),
                        vodId = vodId,
                        vodName = item.optString("vodName"),
                        vodPic = item.optString("vodPic").takeIf { it.isNotBlank() },
                        lineName = item.optString("lineName").takeIf { it.isNotBlank() },
                        lineIndex = item.optInt("lineIndex", 0),
                        episodeIndex = item.optInt("episodeIndex", 0),
                        episodeName = item.optString("episodeName").takeIf { it.isNotBlank() },
                        positionMs = item.optLong("positionMs", 0L),
                        durationMs = item.optLong("durationMs", 0L),
                        updatedAt = item.optLong("updatedAt", System.currentTimeMillis()),
                    )
                    val existing = watchHistoryDao.get(localSourceId, vodId)
                    // 只保留看得更远的那份，避免把本机刚看的进度覆盖回旧位置
                    if (existing == null || incoming.updatedAt > existing.updatedAt) {
                        watchHistoryDao.upsert(incoming)
                        changed++
                    }
                }
                onProgress(SyncScope.HISTORY, index + 1, array.length())
            }
            counts[SyncScope.HISTORY] = changed
        }

        if (SyncScope.SETTINGS in scopes) {
            val array = data.optJSONArray("settings") ?: JSONArray()
            val entries = mutableMapOf<String, RawPreference>()
            for (index in 0 until array.length()) {
                if (isCancelled()) throw SyncCancelled()
                val item = array.optJSONObject(index)
                if (item != null) {
                    val key = item.optString("key")
                    val type = item.optString("type")
                    if (key.isNotBlank() && type.isNotBlank()) {
                        val localKey = remapSettingsKey(item, key, localByApiUrl)
                        if (localKey != null) {
                            entries[localKey] = RawPreference(type, item.optString("value"))
                        }
                    }
                }
                onProgress(SyncScope.SETTINGS, index + 1, array.length())
            }
            settingsRepository.applySnapshot(entries)
            counts[SyncScope.SETTINGS] = entries.size
        }

        SyncImportSummary(counts)
    }

    /**
     * 收藏/记录里的源 id 换算：优先用接口地址在本机找源，
     * 其次用本次导入建立的远端 id 映射，最后退回按源名称匹配。
     */
    private fun resolveSourceId(
        item: JSONObject,
        remoteToLocalId: Map<Long, Long>,
        localByApiUrl: Map<String, SourceEntity>,
    ): Long? {
        val apiUrl = item.optString("sourceApiUrl")
        if (apiUrl.isNotBlank()) {
            localByApiUrl[sourceKey(apiUrl)]?.let { return it.id }
        }
        remoteToLocalId[item.optLong("sourceId", 0L)]?.let { return it }
        val name = item.optString("sourceName")
        if (name.isBlank()) return null
        return localByApiUrl.values.firstOrNull { it.name == name }?.id
    }

    /** 按源存的设置键换成本机的源 id；找不到对应源时返回 null，跳过这一项。 */
    private fun remapSettingsKey(
        item: JSONObject,
        key: String,
        localByApiUrl: Map<String, SourceEntity>,
    ): String? {
        val prefix = SettingsRepository.perSourcePrefix(key) ?: return key
        val apiUrl = item.optString("sourceApiUrl")
        if (apiUrl.isBlank()) return null
        val local = localByApiUrl[sourceKey(apiUrl)] ?: return null
        return "$prefix${local.id}"
    }

    /**
     * 源匹配键：去掉首尾空白与末尾斜杠。
     * 爬虫源的 `csp_Xxx` 类名不能补斜杠，旧版本同步过的数据末尾可能多一个 `/`，
     * 用这个键能把它和正确地址认成同一个源并顺手修正。
     */
    private fun sourceKey(apiUrl: String): String = apiUrl.trim().trimEnd('/')

    private fun SourceEntity.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("apiUrl", apiUrl)
        put("enabled", enabled)
        put("sortOrder", sortOrder)
        put("subscriptionName", subscriptionName ?: "")
        put("createdAt", createdAt)
        put("type", type)
        put("jarUrl", jarUrl ?: "")
        put("ext", ext ?: "")
    }

    private fun FavoriteEntity.toJson(sourceApiUrl: String?): JSONObject = JSONObject().apply {
        put("sourceId", sourceId)
        if (sourceApiUrl != null) put("sourceApiUrl", sourceApiUrl)
        put("sourceName", sourceName)
        put("vodId", vodId)
        put("vodName", vodName)
        put("vodPic", vodPic ?: "")
        put("addedAt", addedAt)
    }

    private fun WatchHistoryEntity.toJson(sourceApiUrl: String?): JSONObject = JSONObject().apply {
        put("sourceId", sourceId)
        if (sourceApiUrl != null) put("sourceApiUrl", sourceApiUrl)
        put("sourceName", sourceName)
        put("vodId", vodId)
        put("vodName", vodName)
        put("vodPic", vodPic ?: "")
        put("lineName", lineName ?: "")
        put("lineIndex", lineIndex)
        put("episodeIndex", episodeIndex)
        put("episodeName", episodeName ?: "")
        put("positionMs", positionMs)
        put("durationMs", durationMs)
        put("updatedAt", updatedAt)
    }

    private companion object {
        /** 协议版本，将来字段变化时用来判断兼容性。 */
        const val PROTOCOL_VERSION = 1
    }
}
