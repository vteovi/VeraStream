package com.verastream.data.source.maccms

/**
 * 部分站点的线路给出的不是视频文件，而是一个网页播放页
 * （例如 `https://play.hhuus.com/play/xxxx`），页面里再用 JS（DPlayer）加载真正的 m3u8。
 * 播放器拿到网页会解析失败，所以需要先把页面里的媒体地址提取出来。
 */
internal object PlayPageResolver {

    /** 带扩展名的媒体地址，查询串一并带上。 */
    private val MEDIA_URL = Regex(
        """https?://[^\s"'<>\\]+?\.(?:m3u8|mp4|flv|mpd)(?:\?[^\s"'<>\\]*)?""",
        setOf(RegexOption.IGNORE_CASE),
    )

    /** 地址本身是否已经是可直接播放的媒体（或磁力/直播协议），是的话不用再抓网页。 */
    fun isDirectMedia(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        if (MEDIA_URL.containsMatchIn(trimmed)) return true
        val lower = trimmed.lowercase()
        return lower.startsWith("rtmp") ||
            lower.startsWith("rtsp") ||
            lower.startsWith("magnet:") ||
            lower.startsWith("ed2k:") ||
            lower.startsWith("thunder:")
    }

    /** 响应内容像不像 HTML 页面（不像说明地址本身就是媒体流）。 */
    fun isHtmlPage(body: String): Boolean {
        val head = body.trimStart().take(200).lowercase()
        return head.startsWith("<") || head.contains("<html") || head.contains("<!doctype")
    }

    /** 内容是不是 m3u8 播放列表。 */
    fun isPlaylist(body: String): Boolean = body.trimStart().startsWith("#EXTM3U")

    /** 从页面源码里取第一个媒体地址；取不到返回 null。 */
    fun extractMediaUrl(html: String): String? {
        // 页面脚本里常把斜杠转义成 `\/`，先还原再匹配
        val normalized = html.replace("\\/", "/")
        return MEDIA_URL.find(normalized)?.value?.replace("&amp;", "&")
    }
}
