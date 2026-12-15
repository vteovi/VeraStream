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
 *
 * `type` / `api` / `ext` 一并存下来：爬虫型直播源（`type` 非 0）没有列表地址，
 * 只留 url 的话这些源会在导入之后变得无法解释。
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
                    val api = obj.optString("api").takeIf { it.isNotBlank() }
                    // 既没有列表地址也没有脚本入口的条目没法用，直接跳过
                    if (url.isEmpty() && api == null) continue
                    add(
                        LiveSource(
                            name = obj.optString("name").ifBlank { "直播" },
                            url = url,
                            ua = obj.optString("ua").takeIf { it.isNotBlank() },
                            playerType = obj.optInt("playerType", 0),
                            type = obj.optInt("type", 0),
                            api = api,
                            ext = obj.optString("ext").takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** 合并新导入的直播源：按地址去重，重复导入不会出现两份。 */
    fun merge(sources: List<LiveSource>) {
        if (sources.isEmpty()) return
        val merged = (read() + sources).distinctBy { it.key }
        val array = JSONArray()
        merged.forEach { source ->
            array.put(
                JSONObject().apply {
                    put("name", source.name)
                    put("url", source.url)
                    source.ua?.let { put("ua", it) }
                    put("playerType", source.playerType)
                    put("type", source.type)
                    source.api?.let { put("api", it) }
                    source.ext?.let { put("ext", it) }
                },
            )
        }
        prefs.edit().putString(KEY_SOURCES, array.toString()).apply()
    }

    /** 去重键：列表源看地址，爬虫源看脚本入口。 */
    private val LiveSource.key: String
        get() = url.ifEmpty { "api:" + api.orEmpty() + "|" + name }

    private companion object {
        const val KEY_SOURCES = "sources"
    }
}
