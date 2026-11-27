package com.verastream.data.source

import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.core.model.SubscriptionParseResult
import com.verastream.core.model.VodSummary

/** 首页中单个源的一行内容，`error` 非空表示该源拉取失败。 */
data class SourceFeed(
    val source: Source,
    val items: List<VodSummary> = emptyList(),
    val error: DataError? = null,
) {
    val isUsable: Boolean get() = error == null && items.isNotEmpty()
}

/** 订阅导入结果。 */
data class ImportSummary(
    val added: Int = 0,
    val updated: Int = 0,
    val skipped: List<SubscriptionParseResult.SkippedEntry> = emptyList(),
)
