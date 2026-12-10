package com.verastream.core.model

/** 列表、搜索结果中的影片摘要，字段都可能在源站缺失。 */
data class VodSummary(
    val sourceId: Long,
    val sourceName: String,
    val vodId: String,
    val name: String,
    val pic: String? = null,
    val remarks: String? = null,
    val year: String? = null,
    val area: String? = null,
    val typeName: String? = null,
)

/** 详情页数据。 */
data class VodDetail(
    val summary: VodSummary,
    val director: String? = null,
    val actors: String? = null,
    val content: String? = null,
    val lines: List<PlayLine> = emptyList(),
) {
    val hasPlayableLine: Boolean
        get() = lines.any { line -> line.episodes.any { it.playable } }
}

/** 一条播放线路，对应苹果CMS 的 `vod_play_from` 中的一项。 */
data class PlayLine(
    val name: String,
    val note: String? = null,
    val episodes: List<Episode> = emptyList(),
) {
    /** 线路里有可播放的 m3u8 链接（兼容性最好，默认优先展示这种线路）。 */
    val hasPlayableM3u8: Boolean
        get() = episodes.any { it.playable && it.url.contains("m3u8", ignoreCase = true) }
}

data class Episode(
    val index: Int,
    val name: String,
    val url: String,
    /** 爬虫解析播放地址时要求的请求头（Referer / User-Agent 等），没有则为空。 */
    val headers: Map<String, String> = emptyMap(),
) {
    val playable: Boolean
        get() = url.isNotBlank() &&
            !url.startsWith("magnet:", ignoreCase = true) &&
            !url.startsWith("ed2k:", ignoreCase = true)
}

/** 分页结果。 */
data class VodPage(
    val items: List<VodSummary> = emptyList(),
    val page: Int = 1,
    val pageCount: Int = 1,
    val total: Int = 0,
) {
    val hasNextPage: Boolean
        get() = when {
            pageCount > 1 -> page < pageCount
            // 部分采集接口不返回 pagecount（恒为 1），改用 total 推断是否还有下一页
            total > 0 -> total > page * maxOf(items.size, 1)
            // pagecount 与 total 都缺失：本页有数据就先认为还有下一页，
            // 请求到空页（或整页都是重复内容）时由调用方终止
            else -> items.isNotEmpty()
        }
}
