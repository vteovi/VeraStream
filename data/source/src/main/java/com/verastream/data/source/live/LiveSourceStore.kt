package com.verastream.data.source.live

import android.content.Context
import com.verastream.core.model.LiveSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

/**
 * 直播源地址的本地存储。
 *
 * 直播列表是导入订阅时顺手记下来的（TVBox 配置的 `lives`），
 * 数量很少，用单独的 SharedPreferences 存 JSON，避免为了它改数据库结构。
 */
@Singleton
class LiveSourceStore @Inject constructor(
    @ApplicationContext context: Context,
) {

    private val prefs = context.getSharedPreferences("live_sources", Context.MODE_PRIVATE)

    fun read(): List<LiveSource> {
        val raw = prefs.getString(KEY_SOURCES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val url = obj.optString("url").trim()
                    if (url.isEmpty()) continue
                    add(
                        LiveSource(
                            name = obj.optString("name").ifBlank { "直播" },
                            url = url,
                            ua = obj.optString("ua").takeIf { it.isNotBlank() },
                            playerType = obj.optInt("playerType", 0),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** 合并新导入的直播源：按地址去重，重复导入不会出现两份。 */
    fun merge(sources: List<LiveSource>) {
        if (sources.isEmpty()) return
        val merged = (read() + sources).distinctBy { it.url }
        val array = JSONArray()
        merged.forEach { source ->
            array.put(
                JSONObject().apply {
                    put("name", source.name)
                    put("url", source.url)
                    source.ua?.let { put("ua", it) }
                    put("playerType", source.playerType)
                },
            )
        }
        prefs.edit().putString(KEY_SOURCES, array.toString()).apply()
    }

    private companion object {
        const val KEY_SOURCES = "sources"
    }
}
