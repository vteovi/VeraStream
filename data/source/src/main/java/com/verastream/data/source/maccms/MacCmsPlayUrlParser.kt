package com.verastream.data.source.maccms

/**
 * `vod_play_url` 解析器，纯函数、无 Android 依赖，覆盖各站点常见的畸形数据：
 *
 * 1. 播放地址为空 / 线路数不一致
 * 2. 分集串里没有 `$`
 * 3. 地址本身带 `$`（CDN 参数）
 * 4. 相对地址
 * 5. 磁力 / ed2k / 空地址
 * 6. 分集名重复
 */
internal object MacCmsPlayUrlParser {

    private const val LINE_SEPARATOR = "$$$"
    private const val EPISODE_SEPARATOR = "#"

    fun parse(
        playFrom: String?,
        playUrl: String?,
        playNote: String?,
        origin: String?,
    ): List<com.verastream.core.model.PlayLine> {
        val urlSegments = playUrl.orEmpty().split(LINE_SEPARATOR)
        if (urlSegments.all { it.isBlank() }) return emptyList()

        val fromSegments = playFrom.orEmpty()
            .split(LINE_SEPARATOR)
            .map { it.trim() }
        val noteSegments = playNote.orEmpty()
            .split(LINE_SEPARATOR)
            .map { it.trim() }

        // 线路名只用来起名，不参与裁剪：有的爬虫只给一个名字却给了好几条地址，
        // 按 TVBox 的做法全部保留，名字对不上时退回「线路N」
        return urlSegments.mapIndexedNotNull { index, segment ->
            val episodes = parseEpisodes(segment, origin)
            if (episodes.isEmpty()) return@mapIndexedNotNull null
            val name = fromSegments.getOrNull(index)?.takeIf { it.isNotBlank() } ?: "线路${index + 1}"
            com.verastream.core.model.PlayLine(
                name = name,
                note = noteSegments.getOrNull(index)?.takeIf { it.isNotBlank() },
                episodes = episodes,
            )
        }
    }

    private fun parseEpisodes(segment: String, origin: String?): List<com.verastream.core.model.Episode> {
        if (segment.isBlank()) return emptyList()
        return segment.split(EPISODE_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexed { index, raw ->
                val separatorIndex = raw.indexOf('$')
                val name: String
                val url: String
                if (separatorIndex <= 0) {
                    // 没有 `$` 或首字符就是 `$`：整串视为地址，名称退化
                    name = ""
                    url = if (separatorIndex == 0) raw.substring(1).trim() else raw
                } else {
                    name = raw.substring(0, separatorIndex).trim()
                    url = raw.substring(separatorIndex + 1).trim()
                }
                com.verastream.core.model.Episode(
                    index = index + 1,
                    name = name.ifBlank { "${index + 1}" },
                    url = absolutize(url, origin),
                )
            }
    }

    private fun absolutize(url: String, origin: String?): String {
        if (url.isBlank()) return url
        val lower = url.lowercase()
        if (lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("rtmp") ||
            lower.startsWith("rtsp") ||
            lower.startsWith("magnet:") ||
            lower.startsWith("ed2k:") ||
            lower.startsWith("thunder:")
        ) {
            return url
        }
        if (url.startsWith("//")) return "https:$url"
        if (origin.isNullOrBlank()) {
            // 有些接口直接给 `host/path`，没有协议头，按 https 补全，否则播放器拿不到流
            val host = url.substringBefore('/')
            return if (!url.startsWith("/") && !url.contains(' ') && host.contains('.')) {
                "https://$url"
            } else {
                url
            }
        }
        return if (url.startsWith("/")) origin + url else "$origin/$url"
    }
}
