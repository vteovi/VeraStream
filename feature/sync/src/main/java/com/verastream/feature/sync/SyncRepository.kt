package com.verastream.feature.sync

import android.content.Context
import android.util.Base64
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
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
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
    @ApplicationContext private val context: Context,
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
            // 已下载的爬虫程序（jar / Python 脚本）一起打包过去，对端不用再联网下载
            var attachmentBudget = MAX_TOTAL_ATTACHMENT_BYTES
            data.put(
                "sources",
                JSONArray().apply {
                    sources.forEach { source ->
                        val item = source.toJson()
                        attachmentBudget -= attachSpiderFile(source, item, attachmentBudget)
                        put(item)
                    }
                },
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
                val jarData = item.optString("jarFile").takeIf { it.isNotBlank() }
                val scriptData = item.optString("scriptFile").takeIf { it.isNotBlank() }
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
                // 对方带了爬虫程序本体就直接落盘，后面的预热会因为已有缓存而跳过下载
                if (type == SourceType.JAR && jarData != null && !jarUrl.isNullOrBlank()) {
                    val target = jarCacheFile(jarUrl)
                    if (writeAttachment(target, jarData)) {
                        // Android 14 起 DexClassLoader 拒绝加载可写的 dex
                        runCatching { if (!target.setReadOnly()) target.setWritable(false, false) }
                    }
                }
                if (type == SourceType.PYTHON && scriptData != null) {
                    writeAttachment(scriptCacheFile(apiUrl), scriptData)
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
     * 源匹配键。
     *
     * 采集站地址按接口规则归一化过，这里只去掉末尾斜杠；
     * 爬虫类名（`csp_Xxx`）和 `.py`/`.js` 脚本地址要额外忽略查询串，
     * 旧版本同步时查询串被丢掉了，用这个键才能把坏条目认回来并修正。
     */
    private fun sourceKey(apiUrl: String): String {
        val raw = apiUrl.trim()
        val path = raw.substringBefore('?').substringBefore('#')
        val isSpider = raw.startsWith("csp_") ||
            path.endsWith(".py", ignoreCase = true) ||
            path.endsWith(".js", ignoreCase = true)
        return (if (isSpider) path else raw).trimEnd('/')
    }

    /**
     * 把本机已下载的爬虫程序（jar / Python 脚本）附在源条目里一起传过去。
     * 返回占用的字节数；没有缓存或超出本次同步的附件预算时返回 0，
     * 对端会退回按 URL 自行下载。
     */
    private fun attachSpiderFile(source: SourceEntity, item: JSONObject, budget: Long): Long {
        if (budget <= 0L) return 0L
        // 单个源出问题（文件损坏、内存不足等）只跳过附件，不能让整个共享直接 500
        return runCatching {
            val isJar = source.type == SourceType.JAR.name
            val file = when {
                isJar -> source.jarUrl?.takeIf { it.isNotBlank() }?.let(::cachedJarFile)
                source.type == SourceType.PYTHON.name -> cachedScriptFile(source.apiUrl)
                else -> null
            } ?: return@runCatching 0L
            // 先按文件长度判断，避免把超大文件读进内存
            if (file.length() <= 0L ||
                file.length() > budget ||
                file.length() > MAX_SINGLE_ATTACHMENT_BYTES
            ) {
                return@runCatching 0L
            }
            val bytes = file.readBytes()
            item.put(
                if (isJar) "jarFile" else "scriptFile",
                Base64.encodeToString(bytes, Base64.NO_WRAP),
            )
            bytes.size.toLong()
        }.getOrDefault(0L)
    }

    private fun cachedJarFile(jarUrl: String): File? {
        val url = jarUrl.substringBefore(";md5;").trim()
        if (url.isEmpty()) return null
        val file = jarCacheFile(jarUrl)
        if (!file.isFile || file.length() <= 0L) return null
        // 与下载器一致的校验：地址里带 md5 时，文件内容必须对得上
        val expected = jarUrl.substringAfter(";md5;", "").trim()
        if (expected.isNotEmpty() &&
            !md5OfFile(file).equals(expected, ignoreCase = true)
        ) {
            return null
        }
        return file
    }

    private fun cachedScriptFile(apiUrl: String): File? {
        val api = apiUrl.trim()
        if (!api.startsWith("http://") && !api.startsWith("https://")) return null
        return scriptCacheFile(api).takeIf { it.isFile && it.length() > 0L }
    }

    private fun writeAttachment(target: File, base64: String): Boolean {
        return runCatching {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (bytes.isEmpty()) return@runCatching false
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".part")
            temp.writeBytes(bytes)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }

    private fun jarCacheFile(jarUrl: String): File =
        File(cacheDir(JAR_DIR), md5(jarUrl.substringBefore(";md5;").trim().toByteArray()) + ".jar")

    private fun scriptCacheFile(apiUrl: String): File =
        File(cacheDir(PY_DIR), md5(apiUrl.trim().toByteArray()) + ".py")

    private fun cacheDir(name: String): File =
        File(context.filesDir, name).apply { if (!exists()) mkdirs() }

    /** 与爬虫缓存命名保持一致：地址的 MD5（小写 32 位）。 */
    private fun md5(bytes: ByteArray): String = MessageDigest.getInstance("MD5")
        .digest(bytes)
        .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    /** 流式计算文件 MD5，避免为了校验把整个 jar 读进内存。 */
    private fun md5OfFile(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") {
            (it.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }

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

        /** 爬虫缓存目录，与 JarDownloadManager / PySourceClient 保持一致。 */
        const val JAR_DIR = "jar"
        const val PY_DIR = "py"

        /** 单个附件上限，过大的 jar 不塞进同步 JSON，交给对端按 URL 下载。 */
        const val MAX_SINGLE_ATTACHMENT_BYTES = 6L * 1024 * 1024

        /** 一次同步最多带多少字节的爬虫程序，避免 JSON 过大导致内存不足。 */
        const val MAX_TOTAL_ATTACHMENT_BYTES = 24L * 1024 * 1024
    }
}
