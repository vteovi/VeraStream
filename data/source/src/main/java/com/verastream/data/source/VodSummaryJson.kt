package com.verastream.data.source

import com.verastream.core.model.VodSummary
import org.json.JSONObject

/**
 * 影片简要信息的 JSON 互转，首页缓存与分类缓存共用，
 * 保证两边存下来的字段完全一致、可以互相读取。
 */
internal fun VodSummary.toJson(): JSONObject = JSONObject().apply {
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

internal fun JSONObject.toVodSummary(): VodSummary = VodSummary(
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
