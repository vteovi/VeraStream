package com.verastream.data.source.maccms

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 苹果CMS JSON 解析。手工遍历 JsonElement 而不是强类型反序列化，
 * 因为各站字段类型会在整型与字符串之间漂移，强类型会直接解析失败。
 */
internal object MacCmsParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(body: String): AppResult<MacCmsPage> {
        // 去掉 UTF-8 BOM，否则 XML 头部的 < 判断会失效
        val trimmed = body.trim().trimStart('\uFEFF')
        if (trimmed.isEmpty()) return AppResult.Failure(DataError.Empty("接口返回空内容"))
        if (trimmed.startsWith("<")) {
            // XML 形态的通用接口（<rss><list><video>），字段名与 JSON 版一致
            return MacCmsXmlParser.parse(trimmed)
        }

        val root = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
            ?: return AppResult.Failure(DataError.Parse("接口返回的不是合法 JSON"))
        val obj = root as? JsonObject
            ?: return AppResult.Failure(DataError.Parse("接口返回结构不是 JSON 对象"))

        val code = obj.intValue("code")
        val vods = obj.arrayValue("list").mapNotNull { (it as? JsonObject)?.toVod() }
        val classes = obj.arrayValue("class").mapNotNull { (it as? JsonObject)?.toClassEntry() }
        // TVBox 系播放器只看 list，不看 code：有些站在正常返回数据时 code=0 甚至写别的值，
        // 只要带了列表就照常解析，避免把能用的站判成失败
        if (code != null && code != 1 && code != 200 && vods.isEmpty() && classes.isEmpty()) {
            val msg = obj.stringValue("msg") ?: "接口返回错误码 $code"
            return AppResult.Failure(DataError.Parse(msg))
        }

        val page = obj.intValue("page") ?: 1
        val pageCount = (obj.intValue("pagecount") ?: obj.intValue("page_count") ?: 1).coerceAtLeast(1)

        return AppResult.Success(
            MacCmsPage(
                code = code,
                msg = obj.stringValue("msg"),
                page = page.coerceAtLeast(1),
                pageCount = pageCount,
                // 缺失时保持 0（未知），不能拿本页条数顶替，否则会被误判为"已到最后一页"
                total = obj.intValue("total")?.takeIf { it > 0 } ?: 0,
                vods = vods,
                classes = classes,
            ),
        )
    }

    private fun JsonObject.toVod(): MacCmsVod? {
        val vodId = stringValue("vod_id") ?: return null
        val name = stringValue("vod_name") ?: return null
        return MacCmsVod(
            vodId = vodId,
            name = name,
            pic = stringValue("vod_pic"),
            remarks = stringValue("vod_remarks"),
            year = stringValue("vod_year"),
            area = stringValue("vod_area"),
            typeName = stringValue("type_name") ?: stringValue("vod_class"),
            actor = stringValue("vod_actor"),
            director = stringValue("vod_director"),
            content = stringValue("vod_content") ?: stringValue("vod_blurb"),
            playFrom = stringValue("vod_play_from"),
            playUrl = stringValue("vod_play_url"),
            playNote = stringValue("vod_play_note"),
        )
    }

    private fun JsonObject.toClassEntry(): MacCmsClass? {
        val typeId = stringValue("type_id") ?: stringValue("type_pid")
        val name = stringValue("type_name") ?: return null
        if (typeId == null) return null
        return MacCmsClass(
            typeId = typeId,
            name = name,
            parentId = stringValue("type_pid"),
        )
    }

    private fun JsonObject.stringValue(key: String): String? {
        val element = this[key] ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        val content = primitive.content.trim()
        return content.ifEmpty { null }
    }

    private fun JsonObject.intValue(key: String): Int? = stringValue(key)?.toIntOrNull()

    private fun JsonObject.arrayValue(key: String): List<JsonElement> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.toList()
    }
}
