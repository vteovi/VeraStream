package com.verastream.data.source

import android.content.Context
import com.verastream.core.common.AppDispatchers
import com.verastream.core.model.VodSummary
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 分类页第一页的缓存：来源、时间戳与影片列表。 */
data class CachedBrowsePage(
    val items: List<VodSummary>,
    val hasNext: Boolean,
    val updatedAt: Long,
)

/**
 * 分类页缓存：按「源 + 分类」保存第一页列表。
 *
 * 进入分类页时先读这份缓存立即铺出海报，再和服务器比对；
 * 只有超过有效期的缓存才会真正请求接口，没更新就一直用旧的。
 */
@Singleton
class BrowseCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AppDispatchers,
) {

    private val file: File get() = File(context.cacheDir, FILE_NAME)

    /** 读取某个源某个分类的第一页；没有缓存返回 null。 */
    suspend fun read(sourceId: Long, typeId: String?): CachedBrowsePage? = withContext(dispatchers.io) {
        runCatching {
            if (!file.exists()) return@runCatching null
            val rows = JSONObject(file.readText(Charsets.UTF_8)).optJSONArray("rows")
                ?: return@runCatching null
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (row.optLong("sourceId") != sourceId) continue
                if (row.optString("typeId") != typeId.orEmpty()) continue
                val array = row.optJSONArray("items") ?: return@runCatching null
                val items = buildList {
                    for (itemIndex in 0 until array.length()) {
                        val item = array.optJSONObject(itemIndex) ?: continue
                        val summary = item.toVodSummary()
                        if (summary.vodId.isNotBlank() && summary.name.isNotBlank()) add(summary)
                    }
                }
                if (items.isEmpty()) return@runCatching null
                return@runCatching CachedBrowsePage(
                    items = items,
                    hasNext = row.optBoolean("hasNext"),
                    updatedAt = row.optLong("updatedAt"),
                )
            }
            null
        }.getOrNull()
    }

    /** 写入某个源某个分类的第一页，旧的同名记录会被替换。 */
    suspend fun write(
        sourceId: Long,
        typeId: String?,
        items: List<VodSummary>,
        hasNext: Boolean,
    ) = withContext(dispatchers.io) {
        if (items.isEmpty()) return@withContext
        runCatching {
            val rows = mutableListOf<JSONObject>()
            if (file.exists()) {
                val oldRows = runCatching {
                    JSONObject(file.readText(Charsets.UTF_8)).optJSONArray("rows")
                }.getOrNull()
                if (oldRows != null) {
                    for (index in 0 until oldRows.length()) {
                        val row = oldRows.optJSONObject(index) ?: continue
                        // 同一个源同一个分类的旧记录直接丢弃，下面写新的
                        if (row.optLong("sourceId") == sourceId &&
                            row.optString("typeId") == typeId.orEmpty()
                        ) {
                            continue
                        }
                        rows.add(row)
                    }
                }
            }
            rows.add(
                JSONObject().apply {
                    put("sourceId", sourceId)
                    put("typeId", typeId.orEmpty())
                    put("hasNext", hasNext)
                    put("updatedAt", System.currentTimeMillis())
                    put(
                        "items",
                        JSONArray().apply { items.forEach { put(it.toJson()) } },
                    )
                },
            )
            val array = JSONArray()
            rows.sortedByDescending { it.optLong("updatedAt") }
                .take(MAX_ENTRIES)
                .forEach { array.put(it) }
            val root = JSONObject().apply {
                put("version", 1)
                put("rows", array)
            }
            // 先写临时文件再改名，进程被杀时不会留下解析不了的半个文件
            val temp = File(file.parentFile, "$FILE_NAME.tmp")
            temp.writeText(root.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    private companion object {
        const val FILE_NAME = "browse_cache.json"

        /** 最多保留多少个分类的第一页，避免文件无限长大。 */
        const val MAX_ENTRIES = 40
    }
}
