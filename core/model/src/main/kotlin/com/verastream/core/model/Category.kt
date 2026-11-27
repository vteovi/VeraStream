package com.verastream.core.model

/** 源站分类，`parentId` 非空时表示二级分类。 */
data class Category(
    val sourceId: Long,
    val typeId: String,
    val name: String,
    val parentId: String? = null,
    val sortOrder: Int = 0,
)
