package com.verastream.data.source.jar

import com.verastream.data.source.maccms.MacCmsClass
import com.verastream.data.source.maccms.MacCmsPage
import com.verastream.data.source.maccms.MacCmsVod
import org.json.JSONArray
import org.json.JSONObject

/**
 * TVBox 爬虫返回的 JSON 与苹果CMS 结构的对应关系。
 * 爬虫标准字段是 `vod_*`，不少自写爬虫只用 `id` / `name` / `pic` 这类短字段，两种都兼容。
 */
internal object TvBoxJson {
    fun parsePage(json: String): MacCmsPage {
        val root = JSONObject(json)
        return MacCmsPage(
            code = root.int("code"),
            msg = root.str("msg"),
            page = root.int("page") ?: 1,
            pageCount = root.int("pagecount", "page_count") ?: 1,
            total = root.int("total") ?: 0,
            vods = root.optJSONArray("list").toVodList(),
            classes = root.optJSONArray("class").toClassList(),
        )
    }

    /**
     * `parse` 非 0 表示还需要网页解析（嗅探）才能拿到媒体地址：
     * 这类规则（drpy 的 `二级:'*'`）只给一个播放页地址，交给播放器用 WebView 嗅探真实流。
     */
    fun playback(json: String): JarPlayback? {
        val root = JSONObject(json)
        val url = root.str("url") ?: root.str("playUrl") ?: return null
        return JarPlayback(
            url = fixScheme(url),
            headers = headers(root.opt("header")),
            needSniff = (root.int("parse") ?: 0) != 0,
        )
    }

    private fun headers(element: Any?): Map<String, String> = when (element) {
        is JSONObject -> buildMap {
            element.keys().forEach { key -> element.str(key)?.let { put(key, it) } }
        }

        is String -> runCatching { headers(JSONObject(element)) }.getOrDefault(emptyMap())
        else -> emptyMap()
    }

    /** 有些爬虫只给 `host/path`，没有协议头，按 https 补全。 */
    private fun fixScheme(raw: String): String {
        val url = raw.trim()
        if (url.startsWith("http://") || url.startsWith("https://")) return url
        if (url.startsWith("//")) return "https:$url"
        if (url.startsWith("/") || url.contains(' ')) return url
        val host = url.substringBefore('/')
        return if (host.contains('.')) "https://$url" else url
    }

    private fun JSONArray?.toVodList(): List<MacCmsVod> {
        val array = this ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.toVod()?.let { add(it) }
            }
        }
    }

    private fun JSONObject.toVod(): MacCmsVod? {
        val vodId = str("vod_id", "id") ?: return null
        val name = str("vod_name", "name") ?: return null
        return MacCmsVod(
            vodId = vodId,
            name = name,
            pic = str("vod_pic", "pic"),
            remarks = str("vod_remarks", "remarks", "note"),
            year = str("vod_year", "year"),
            area = str("vod_area", "area"),
            typeName = str("type_name", "type"),
            actor = str("vod_actor", "actor"),
            director = str("vod_director", "director"),
            content = str("vod_content", "content", "desc"),
            playFrom = text("vod_play_from", "play_from"),
            playUrl = text("vod_play_url", "play_url"),
            playNote = text("vod_play_note", "play_note"),
        )
    }

    private fun JSONArray?.toClassList(): List<MacCmsClass> {
        val array = this ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val typeId = item.str("type_id", "id") ?: continue
                add(
                    MacCmsClass(
                        typeId = typeId,
                        name = item.str("type_name", "name") ?: typeId,
                        parentId = item.str("type_pid", "parent_id"),
                    ),
                )
            }
        }
    }

    /**
     * 播放信息允许写成数组：少数爬虫给 `["第1集$url", "第2集$url"]`，也有嵌套成
     * `[[集…], [集…]]` 的，这里统一拼回 TVBox 的 `$$$` / `#` 格式，避免整条线路丢掉。
     */
    private fun JSONObject.text(vararg keys: String): String? {
        keys.forEach { key ->
            if (!has(key) || isNull(key)) return@forEach
            when (val value = opt(key)) {
                is JSONArray -> {
                    val joined = (0 until value.length()).joinToString("$$$") { index ->
                        when (val item = value.opt(index)) {
                            is JSONArray -> (0 until item.length()).joinToString("#") { item.optString(it) }
                            else -> item?.toString().orEmpty()
                        }
                    }.trim()
                    if (joined.isNotEmpty()) return joined
                }

                else -> str(key)?.let { return it }
            }
        }
        return null
    }

    private fun JSONObject.str(vararg keys: String): String? {
        keys.forEach { key ->
            if (!has(key) || isNull(key)) return@forEach
            val text = when (val value = opt(key)) {
                is String -> value
                is Number, is Boolean -> value.toString()
                else -> null
            }?.trim()
            if (!text.isNullOrEmpty()) return text
        }
        return null
    }

    private fun JSONObject.int(vararg keys: String): Int? = str(*keys)?.toIntOrNull()
}
