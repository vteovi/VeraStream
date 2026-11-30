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
)

data class Episode(
    val index: Int,
    val name: String,
    val url: String,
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
            else -> total > page * maxOf(items.size, 1)
        }
}
