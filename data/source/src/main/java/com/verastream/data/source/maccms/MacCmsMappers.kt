package com.verastream.data.source.maccms

import com.verastream.core.model.Source
import com.verastream.core.model.VodPage
import com.verastream.core.model.VodSummary

internal fun MacCmsVod.toSummary(source: Source): VodSummary = VodSummary(
    sourceId = source.id,
    sourceName = source.name,
    vodId = vodId,
    name = name,
    pic = pic,
    remarks = remarks,
    year = year,
    area = area,
    typeName = typeName,
)

internal fun MacCmsPage.toVodPage(source: Source): VodPage = VodPage(
    // 列表用 vodId 当 key，重复的条目会让 Compose 直接抛异常
    items = vods.distinctBy { it.vodId }.map { it.toSummary(source) },
    page = page,
    pageCount = pageCount,
    total = total,
)

/** 详情简介常带 HTML 标签与转义实体，展示前清理。 */
internal fun cleanDescription(raw: String?): String? {
    val text = raw ?: return null
    return text
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifEmpty { null }
}
