package com.verastream.data.source.jar

/** 爬虫解析出的播放地址，连同它要求带的请求头。 */
data class JarPlayback(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    /** 爬虫要求网页嗅探（`parse` 非 0）：[url] 是播放页地址，真实流地址要靠 WebView 抓。 */
    val needSniff: Boolean = false,
)

/** 正在下载的爬虫 jar，供界面显示进度。 */
data class JarDownload(
    val url: String,
    val label: String,
    val receivedBytes: Long = 0L,
    /** 服务端没给 Content-Length 时为 0，界面显示不确定进度。 */
    val totalBytes: Long = 0L,
) {
    val percent: Int
        get() = if (totalBytes > 0) ((receivedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0

    val indeterminate: Boolean
        get() = totalBytes <= 0
}
