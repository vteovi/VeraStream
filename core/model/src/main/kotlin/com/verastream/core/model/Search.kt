package com.verastream.core.model

/** 聚合搜索中单个源的结果；`error` 非空时表示该源失败，其余源不受影响。 */
data class SearchGroup(
    val sourceId: Long,
    val sourceName: String,
    val health: SourceHealth,
    val hits: List<VodSummary> = emptyList(),
    val page: Int = 1,
    val pageCount: Int = 1,
    val error: DataError? = null,
)
