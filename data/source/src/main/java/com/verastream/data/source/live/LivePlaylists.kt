package com.verastream.data.source.live

/**
 * 直播列表地址的识别与还原。
 *
 * TVBox 里的直播地址有好几种形态：
 * - 直接地址：`https://xxx/live.txt`、`https://xxx/live.m3u`、`https://xxx/live.json`；
 * - 代理形态：`proxy://do=live&type=txt&ext=<base64 或 urlencode 后的地址>`；
 * - 手机本地文件：`clan://localhost/TVBox/live.txt`、`assets://live.txt`（App 读不到，要提示）。
 */
object LivePlaylists {

    /** 这个地址看起来是「频道列表」还是「一条媒体流」。 */
    fun looksLikePlaylist(url: String): Boolean {
        val raw = url.trim()
        if (raw.isEmpty()) return false
        if (raw.startsWith("proxy://", ignoreCase = true)) return true
        if (isLocalFile(raw)) return true
        val path = raw.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".m3u") || path.endsWith(".txt") || path.endsWith(".json")
    }

    /**
     * 还原成可以直接请求的列表地址。
     * `proxy://` 里的地址可能是 base64，也可能是 urlencode 过的，
     * 手机本地文件（`clan://` / `assets://`）无法请求，返回 null。
     */
    fun resolve(raw: String, decodeBase64: (String) -> String? = ::decodeBase64Text): String? {
        val url = raw.trim()
        if (url.isEmpty()) return null
        if (url.startsWith("proxy://", ignoreCase = true)) return proxyTarget(url, decodeBase64)
        if (isLocalFile(url)) return null
        return url
    }

    /** `clan://` / `assets://` / `file://` 这类本地文件地址。 */
    fun isLocalFile(url: String): Boolean {
        val raw = url.trim().lowercase()
        return raw.startsWith("clan://") || raw.startsWith("assets://") || raw.startsWith("file://")
    }

    private fun proxyTarget(url: String, decodeBase64: (String) -> String?): String? {
        val type = QUERY_TYPE.find(url)?.groupValues?.get(1)?.lowercase()
        // type=txt / m3u / json 才是列表代理；其它 proxy 出来的地址不是频道列表
        if (type != null && type !in PROXY_LIST_TYPES) return null
        val ext = QUERY_EXT.find(url)?.groupValues?.get(1) ?: return null
        return candidates(ext, decodeBase64).firstOrNull(::isRemoteUrl)
    }

    /** 候选地址：原文、urlencode 解码后的原文、两者的 base64 解码结果。 */
    private fun candidates(ext: String, decodeBase64: (String) -> String?): List<String> = buildList {
        val urlDecoded = runCatching { java.net.URLDecoder.decode(ext, "UTF-8") }.getOrDefault(ext)
        add(ext)
        if (urlDecoded != ext) add(urlDecoded)
        listOf(ext, urlDecoded).forEach { text ->
            decodeBase64(text)?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
        }
    }

    private fun isRemoteUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://")
    }

    private fun decodeBase64Text(text: String): String? = runCatching {
        String(android.util.Base64.decode(text, android.util.Base64.NO_WRAP), Charsets.UTF_8)
    }.getOrNull()

    private val QUERY_TYPE = Regex("""[?&]type=([^&]*)""", RegexOption.IGNORE_CASE)
    private val QUERY_EXT = Regex("""[?&]ext=([^&]*)""", RegexOption.IGNORE_CASE)
    private val PROXY_LIST_TYPES = setOf("txt", "m3u", "json", "list")
}
