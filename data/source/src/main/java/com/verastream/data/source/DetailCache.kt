package com.verastream.data.source

import android.content.Context
import com.verastream.core.common.AppDispatchers
import com.verastream.core.model.Episode
import com.verastream.core.model.PlayLine
import com.verastream.core.model.VodDetail
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 详情页缓存：完整详情与拿到它的时间。 */
data class CachedDetail(val detail: VodDetail, val updatedAt: Long)

/**
 * 影片详情缓存：按「源 + 影片」保存完整的线路与分集。
 *
 * 详情接口通常比列表慢（要查线路、分集），每次进详情都等接口就会觉得卡。
 * 这里先读缓存立刻渲染，超过有效期再在后台刷新；同时也是「返回上一页再进来」秒开的关键。
 */
@Singleton
class DetailCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AppDispatchers,
) {

    private val file: File get() = File(context.cacheDir, FILE_NAME)

    suspend fun read(sourceId: Long, vodId: String): CachedDetail? = withContext(dispatchers.io) {
        runCatching {
            if (!file.exists()) return@runCatching null
            val rows = JSONObject(file.readText(Charsets.UTF_8)).optJSONArray("rows")
                ?: return@runCatching null
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (row.optLong("sourceId") != sourceId || row.optString("vodId") != vodId) continue
                val detail = row.toDetail() ?: return@runCatching null
                return@runCatching CachedDetail(detail, row.optLong("updatedAt"))
            }
            null
        }.getOrNull()
    }

    suspend fun write(detail: VodDetail) = withContext(dispatchers.io) {
        runCatching {
            val sourceId = detail.summary.sourceId
            val vodId = detail.summary.vodId
            if (vodId.isBlank()) return@runCatching
            val rows = mutableListOf<JSONObject>()
            if (file.exists()) {
                val oldRows = runCatching {
                    JSONObject(file.readText(Charsets.UTF_8)).optJSONArray("rows")
                }.getOrNull()
                if (oldRows != null) {
                    for (index in 0 until oldRows.length()) {
                        val row = oldRows.optJSONObject(index) ?: continue
                        if (row.optLong("sourceId") == sourceId && row.optString("vodId") == vodId) continue
                        rows.add(row)
                    }
                }
            }
            rows.add(detail.toJson())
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

    private fun VodDetail.toJson(): JSONObject = JSONObject().apply {
        put("sourceId", summary.sourceId)
        put("vodId", summary.vodId)
        put("updatedAt", System.currentTimeMillis())
        put("summary", summary.toJson())
        put("director", director ?: "")
        put("actors", actors ?: "")
        put("content", content ?: "")
        put(
            "lines",
            JSONArray().apply {
                lines.forEach { line ->
                    put(
                        JSONObject().apply {
                            put("name", line.name)
                            put("note", line.note ?: "")
                            put(
                                "episodes",
                                JSONArray().apply {
                                    line.episodes.forEach { episode ->
                                        put(
                                            JSONObject().apply {
                                                put("index", episode.index)
                                                put("name", episode.name)
                                                put("url", episode.url)
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                }
            },
        )
    }

    private fun JSONObject.toDetail(): VodDetail? {
        val summaryJson = optJSONObject("summary") ?: return null
        val summary = summaryJson.toVodSummary()
        if (summary.vodId.isBlank()) return null
        val linesArray = optJSONArray("lines") ?: JSONArray()
        val lines = buildList {
            for (lineIndex in 0 until linesArray.length()) {
                val lineJson = linesArray.optJSONObject(lineIndex) ?: continue
                val episodesArray = lineJson.optJSONArray("episodes") ?: JSONArray()
                val episodes = buildList {
                    for (episodeIndex in 0 until episodesArray.length()) {
                        val episodeJson = episodesArray.optJSONObject(episodeIndex) ?: continue
                        val url = episodeJson.optString("url")
                        if (url.isBlank()) continue
                        add(
                            Episode(
                                index = episodeJson.optInt("index", episodeIndex + 1),
                                name = episodeJson.optString("name"),
                                url = url,
                            ),
                        )
                    }
                }
                if (episodes.isEmpty()) continue
                add(
                    PlayLine(
                        name = lineJson.optString("name"),
                        note = lineJson.optString("note").takeIf { it.isNotBlank() },
                        episodes = episodes,
                    ),
                )
            }
        }
        return VodDetail(
            summary = summary,
            director = optString("director").takeIf { it.isNotBlank() },
            actors = optString("actors").takeIf { it.isNotBlank() },
            content = optString("content").takeIf { it.isNotBlank() },
            lines = lines,
        )
    }

    private companion object {
        const val FILE_NAME = "detail_cache.json"

        /** 最多缓存多少部影片的详情，避免文件无限长大。 */
        const val MAX_ENTRIES = 60
    }
}
