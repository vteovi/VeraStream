package com.verastream.data.source.maccms

/** 苹果CMS 返回的影片条目，字段按源站可能缺失。 */
data class MacCmsVod(
    val vodId: String,
    val name: String,
    val pic: String? = null,
    val remarks: String? = null,
    val year: String? = null,
    val area: String? = null,
    val typeName: String? = null,
    val actor: String? = null,
    val director: String? = null,
    val content: String? = null,
    val playFrom: String? = null,
    val playUrl: String? = null,
    val playNote: String? = null,
)

data class MacCmsClass(
    val typeId: String,
    val name: String,
    val parentId: String? = null,
)

data class MacCmsPage(
    val code: Int? = null,
    val msg: String? = null,
    val page: Int = 1,
    val pageCount: Int = 1,
    val total: Int = 0,
    val vods: List<MacCmsVod> = emptyList(),
    val classes: List<MacCmsClass> = emptyList(),
)
