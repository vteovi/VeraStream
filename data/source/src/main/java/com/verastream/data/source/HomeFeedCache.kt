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

/**
 * 首页内容缓存：把上一次每个源拉到的影片列表存成一个小 JSON 文件。
 *
 * 冷启动时先读这份缓存铺出海报，再等各源网络结果逐个覆盖，
 * 不然每次打开都要等接口返回才有图，看起来就像「海报加载不出来」。
 * 只是展示缓存，文件损坏或缺失都当作没有缓存，重新拉即可。
 */
@Singleton
class HomeFeedCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AppDispatchers,
) {

    private val file: File get() = File(context.cacheDir, FILE_NAME)

    /** 读取上次缓存：sourceId -> 影片列表；没有缓存或解析失败返回空表。 */
    suspend fun read(): Map<Long, List<VodSummary>> = withContext(dispatchers.io) {
        runCatching {
            if (!file.exists()) return@runCatching emptyMap<Long, List<VodSummary>>()
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val rows = root.optJSONArray("rows") ?: return@runCatching emptyMap<Long, List<VodSummary>>()
            buildMap {
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    val sourceId = row.optLong("sourceId")
                    val array = row.optJSONArray("items") ?: continue
                    val items = buildList {
                        for (itemIndex in 0 until array.length()) {
                            val item = array.optJSONObject(itemIndex) ?: continue
                            val summary = item.toSummary()
                            if (summary.vodId.isNotBlank() && summary.name.isNotBlank()) add(summary)
                        }
                    }
                    if (sourceId > 0L && items.isNotEmpty()) put(sourceId, items)
                }
            }
        }.getOrElse { emptyMap() }
    }

    /** 覆盖写入当前各源的最新列表。 */
    suspend fun write(rows: Map<Long, List<VodSummary>>) = withContext(dispatchers.io) {
        runCatching {
            val array = JSONArray()
            rows.forEach { (sourceId, items) ->
                if (items.isEmpty()) return@forEach
                array.put(
                    JSONObject().apply {
                        put("sourceId", sourceId)
                        put(
                            "items",
                            JSONArray().apply { items.forEach { put(it.toJson()) } },
                        )
                    },
                )
            }
            val root = JSONObject().apply {
                put("version", 1)
                put("rows", array)
            }
            // 先写临时文件再改名，进程被杀时不会留下半个解析不了的缓存
            val temp = File(file.parentFile, "$FILE_NAME.tmp")
            temp.writeText(root.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    private companion object {
        const val FILE_NAME = "home_feed.json"
    }
}

private fun VodSummary.toJson(): JSONObject = JSONObject().apply {
    put("sourceId", sourceId)
    put("sourceName", sourceName)
    put("vodId", vodId)
    put("name", name)
    put("pic", pic ?: "")
    put("remarks", remarks ?: "")
    put("year", year ?: "")
    put("area", area ?: "")
    put("typeName", typeName ?: "")
}

private fun JSONObject.toSummary(): VodSummary = VodSummary(
    sourceId = optLong("sourceId"),
    sourceName = optString("sourceName"),
    vodId = optString("vodId"),
    name = optString("name"),
    pic = optString("pic").takeIf { it.isNotBlank() },
    remarks = optString("remarks").takeIf { it.isNotBlank() },
    year = optString("year").takeIf { it.isNotBlank() },
    area = optString("area").takeIf { it.isNotBlank() },
    typeName = optString("typeName").takeIf { it.isNotBlank() },
)
