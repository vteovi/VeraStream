package com.verastream.data.source.maccms

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource

/**
 * 苹果CMS 通用 XML 接口解析。
 *
 * XML 与 JSON 的字段名一致（vod_id/vod_name/...），页信息挂在 `<list>` 属性上：
 * ```xml
 * <rss><list page="1" pagecount="10" total="200">
 *   <video><vod_id>1</vod_id><vod_name>片名</vod_name>...</video>
 * </list></rss>
 * ```
 * 分类接口则是 `<list><class><type_id>..</type_id><type_name>..</type_name></class></list>`。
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
        val classNodes = list.getElementsByTagName("class")
        val classes = (0 until classNodes.length).mapNotNull {
            (classNodes.item(it) as? Element)?.toClassEntry()
        }

        val page = list.attr("page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val pageCount = (
            list.attr("pagecount")?.toIntOrNull()
                ?: list.attr("page_count")?.toIntOrNull()
                ?: 1
            ).coerceAtLeast(1)
        // 缺失时保持 0（未知），不能拿本页条数顶替，否则会被误判为"已到最后一页"
        val total = list.attr("total")?.toIntOrNull()?.takeIf { it > 0 } ?: 0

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
        val vodId = text("vod_id") ?: return null
        val name = text("vod_name") ?: return null
        return MacCmsVod(
            vodId = vodId,
            name = name,
            pic = text("vod_pic"),
            remarks = text("vod_remarks"),
            year = text("vod_year"),
            area = text("vod_area"),
            typeName = text("type_name") ?: text("vod_class"),
            actor = text("vod_actor"),
            director = text("vod_director"),
            content = text("vod_content") ?: text("vod_blurb"),
            playFrom = text("vod_play_from"),
            playUrl = text("vod_play_url"),
            playNote = text("vod_play_note"),
        )
    }

    private fun Element.toClassEntry(): MacCmsClass? {
        val typeId = text("type_id") ?: text("type_pid") ?: return null
        val name = text("type_name") ?: return null
        return MacCmsClass(
            typeId = typeId,
            name = name,
            parentId = text("type_pid"),
        )
    }
}
