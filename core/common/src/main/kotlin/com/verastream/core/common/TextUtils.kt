package com.verastream.core.common

/** 把毫秒格式化为 `mm:ss` 或 `h:mm:ss`。 */
fun formatPlaybackPosition(positionMs: Long): String {
    if (positionMs <= 0L) return "00:00"
    val totalSeconds = positionMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

/**
 * 归一化苹果CMS 接口地址：去掉尾部空白与查询串，保证以 `/` 结尾，
 * 便于协议层统一追加 `?ac=xxx`。
 */
fun normalizeApiUrl(raw: String): String {
    var url = raw.trim()
    val queryIndex = url.indexOf('?')
    if (queryIndex >= 0) url = url.substring(0, queryIndex)
    val fragmentIndex = url.indexOf('#')
    if (fragmentIndex >= 0) url = url.substring(0, fragmentIndex)
    if (url.isEmpty()) return url
    if (!url.endsWith("/")) url = "$url/"
    return url
}

/** 从接口地址推断源站首页，用于补全相对播放地址。 */
fun originOf(apiUrl: String): String? {
    val schemeEnd = apiUrl.indexOf("://")
    if (schemeEnd <= 0) return null
    val pathStart = apiUrl.indexOf('/', schemeEnd + 3)
    return if (pathStart < 0) apiUrl else apiUrl.substring(0, pathStart)
}

/** 空串与 `null` 统一视为缺失。 */
fun String?.orNullIfBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
