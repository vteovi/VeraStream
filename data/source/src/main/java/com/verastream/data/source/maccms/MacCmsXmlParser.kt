package com.verastream.data.source.maccms

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource

/**
 * 苹果CMS 通用 XML 接口解析，兼容两套字段命名：
 *
 * 1. 与 JSON 版一致的 `vod_id/vod_name/...`（`<rss><list page pagecount total><video>`）
 * 2. 苹果CMS 官方 XML（`version="5.1"`）的 `id/name/pic/note/des`，
 *    播放地址放在 `<dl><dd flag="m3u8">第1集$http://...#第2集$http://...</dd></dl>`
 *
 * 分类两种写法都支持：`<class><type_id>..</type_id><type_name>..</type_name></class>`
 * 与通用接口的 `<class><ty id="1">电影</ty></class>`。
 * 用平台自带的 DOM 解析，不引入额外依赖。
 */
internal object MacCmsXmlParser {

    fun parse(body: String): AppResult<MacCmsPage> = try {
        val factory = DocumentBuilderFactory.newInstance()
        // 防 XXE：禁用 DTD（个别实现不支持该 feature，忽略即可，数据源由用户自行添加）
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.isExpandEntityReferences = false }

        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(body)))
        val list = document.documentElement.firstChildElement("list")
            ?: return AppResult.Failure(DataError.Parse("XML 缺少 list 节点"))

        val videoNodes = list.getElementsByTagName("video")
        val vods = (0 until videoNodes.length).mapNotNull {
            (videoNodes.item(it) as? Element)?.toVod()
        }
        val classes = parseClasses(list)

        val page = list.attr("page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val pageCount = (
            list.attr("pagecount")?.toIntOrNull()
                ?: list.attr("page_count")?.toIntOrNull()
                ?: 1
            ).coerceAtLeast(1)
        // 缺失时保持 0（未知），不能拿本页条数顶替，否则会被误判为"已到最后一页"
        val total = (
            list.attr("total")?.toIntOrNull()
                ?: list.attr("recordcount")?.toIntOrNull()
            )?.takeIf { it > 0 } ?: 0

        AppResult.Success(
            MacCmsPage(
                code = 1,
                page = page,
                pageCount = pageCount,
                total = total,
                vods = vods,
                classes = classes,
            ),
        )
    } catch (e: Exception) {
        AppResult.Failure(DataError.Parse("XML 解析失败：${e.message}"))
    }

    private fun Element.attr(name: String): String? {
        if (!hasAttribute(name)) return null
        return getAttribute(name).trim().ifEmpty { null }
    }

    private fun Element.firstChildElement(tag: String): Element? {
        val children = childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && node.tagName == tag) return node
        }
        return null
    }

    /** 取元素内指定标签的文本，空串视为缺失。 */
    private fun Element.text(tag: String): String? =
        getElementsByTagName(tag).item(0)?.textContent?.trim()?.ifEmpty { null }

    private fun Element.toVod(): MacCmsVod? {
        // 兼容 vod_id（JSON 风格）与 id（官方 XML 风格）
        val vodId = text("vod_id") ?: text("id") ?: attr("id") ?: return null
        val name = text("vod_name") ?: text("name") ?: return null
        val ddPlay = readDdPlay()
        return MacCmsVod(
            vodId = vodId,
            name = name,
            pic = text("vod_pic") ?: text("pic"),
            remarks = text("vod_remarks") ?: text("note"),
            year = text("vod_year") ?: text("year"),
            area = text("vod_area") ?: text("area"),
            typeName = text("type_name") ?: text("vod_class") ?: text("type"),
            actor = text("vod_actor") ?: text("actor"),
            director = text("vod_director") ?: text("director"),
            content = text("vod_content") ?: text("vod_blurb") ?: text("des") ?: text("content"),
            playFrom = text("vod_play_from") ?: ddPlay?.first,
            playUrl = text("vod_play_url") ?: ddPlay?.second,
            playNote = text("vod_play_note"),
        )
    }

    /**
     * 官方 XML 的播放地址结构：`<dl><dd flag="m3u8">第1集$url#第2集$url</dd><dd flag="...">...</dd></dl>`。
     * 转成苹果CMS 的 `$$$` 多线路分隔形式，复用同一套播放地址解析。
     */
    private fun Element.readDdPlay(): Pair<String?, String?>? {
        val ddNodes = getElementsByTagName("dd")
        if (ddNodes.length == 0) return null
        val flags = mutableListOf<String>()
        val urls = mutableListOf<String>()
        for (i in 0 until ddNodes.length) {
            val dd = ddNodes.item(i) as? Element ?: continue
            val content = dd.textContent?.trim().orEmpty()
            if (content.isEmpty()) continue
            flags += dd.attr("flag")?.takeIf { it.isNotBlank() } ?: "线路${urls.size + 1}"
            urls += content
        }
        if (urls.isEmpty()) return null
        return flags.joinToString("$$$") to urls.joinToString("$$$")
    }

    /** 分类节点：先按 `<class><type_id>` 解析，取不到再按 `<ty id="">名称</ty>` 兜底。 */
    private fun parseClasses(list: Element): List<MacCmsClass> {
        val classNodes = list.getElementsByTagName("class")
        val parsed = (0 until classNodes.length).mapNotNull {
            (classNodes.item(it) as? Element)?.toClassEntry()
        }
        if (parsed.isNotEmpty()) return parsed
        val tyNodes = list.getElementsByTagName("ty")
        return (0 until tyNodes.length).mapNotNull {
            (tyNodes.item(it) as? Element)?.toTyEntry()
        }
    }

    private fun Element.toClassEntry(): MacCmsClass? {
        val typeId = text("type_id") ?: attr("id") ?: text("type_pid") ?: return null
        val name = text("type_name") ?: return null
        return MacCmsClass(
            typeId = typeId,
            name = name,
            parentId = text("type_pid"),
        )
    }

    private fun Element.toTyEntry(): MacCmsClass? {
        val typeId = attr("id") ?: return null
        val name = textContent?.trim()?.ifEmpty { null } ?: return null
        return MacCmsClass(typeId = typeId, name = name)
    }
}
