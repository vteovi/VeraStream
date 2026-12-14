package com.verastream.data.source.parse

import android.content.Context
import com.verastream.core.model.ParseApi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

/**
 * 订阅里 `parses`（网页解析接口）的本地存储。
 *
 * 数量很少，和直播源一样用单独的 SharedPreferences 存 JSON，不必为它改数据库结构。
 * 播放时按线路名挑选接口，把播放页解析成真实流地址。
 */
@Singleton
class ParseApiStore @Inject constructor(
    @ApplicationContext context: Context,
) {

    private val prefs = context.getSharedPreferences("parse_apis", Context.MODE_PRIVATE)

    fun read(): List<ParseApi> {
        val raw = prefs.getString(KEY_APIS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val name = obj.optString("name").trim()
                    val url = obj.optString("url").trim()
                    if (name.isEmpty() || url.isEmpty()) continue
                    add(
                        ParseApi(
                            name = name,
                            type = obj.optInt("type", 0),
                            url = url,
                            ext = obj.optString("ext").takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** 合并新导入的解析接口：按「名称 + 地址」去重，重复导入不会出现两份。 */
    fun merge(apis: List<ParseApi>) {
        if (apis.isEmpty()) return
        val merged = (read() + apis).distinctBy { it.name + "|" + it.url }
        val array = JSONArray()
        merged.forEach { api ->
            array.put(
                JSONObject().apply {
                    put("name", api.name)
                    put("type", api.type)
                    put("url", api.url)
                    api.ext?.let { put("ext", it) }
                },
            )
        }
        prefs.edit().putString(KEY_APIS, array.toString()).apply()
    }

    private companion object {
        const val KEY_APIS = "apis"
    }
}
