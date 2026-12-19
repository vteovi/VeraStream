package com.verastream.feature.player

import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** 在线字幕库里的一条结果。 */
data class OnlineSubtitle(
    /** 文件名（带语言/版本标记，用于列表展示）。 */
    val fileName: String,
    /** 语言显示名，取不到时为空。 */
    val language: String,
    /** 格式：srt / ass / ssa / vtt。 */
    val format: String,
    /** 字幕直链。 */
    val url: String,
)

/**
 * 在线字幕库：迅雷字幕库的公开接口，不需要 API Key，中文影视命中率最高。
 *
 * 只做两件事：按片名搜、按直链下载并解成纯文本。
 * 字幕文件常是 gzip 包、UTF-16 或 GBK，统一在这里解码干净，
 * 交给 [SubtitleParser] 的就只有纯文本。
 */
object OnlineSubtitleApi {

    private const val ENDPOINT = "https://api-shoulei-ssl.xunlei.com/oracle/subtitle"
    private const val USER_AGENT = "VeraStream/1.0"

    /** 播放页自己渲染字幕，只认这几种纯文本格式。 */
    private val SUPPORTED = setOf("srt", "ass", "ssa", "vtt")

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /**
     * 按片名搜索字幕；返回空列表表示没搜到。
     * 出错抛异常，异常消息已经是给用户看的中文。
     */
    fun search(keyword: String): List<OnlineSubtitle> {
        val name = keyword.trim()
        if (name.isEmpty()) return emptyList()
        val url = "$ENDPOINT?gcid=&cid=&name=" + URLEncoder.encode(name, "UTF-8")
        val root = runCatching { JSONObject(String(fetch(url), Charsets.UTF_8)) }
            .getOrElse { error("字幕库返回的内容看不懂，稍后再试") }
        val data = root.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<OnlineSubtitle>(data.length())
        val seen = HashSet<String>()
        for (index in 0 until data.length()) {
            val item = data.optJSONObject(index) ?: continue
            val link = item.str("url")
            if (link.isEmpty() || !seen.add(link)) continue
            val format = item.str("ext").lowercase().ifBlank { "srt" }
            if (format !in SUPPORTED) continue
            val baseName = item.str("name").ifBlank { "subtitle.$format" }
            val extra = item.str("extra_name")
            val display = if (extra.isEmpty()) baseName else "$baseName $extra"
            val declared = item.optJSONArray("languages")
                ?.let { if (it.length() > 0) it.optString(0) else "" }
                .orEmpty()
            out += OnlineSubtitle(
                fileName = display,
                language = if (declared.isBlank()) guessLanguage(display) else normalizeLanguage(declared),
                format = format,
                url = link,
            )
        }
        return out
    }

    /** 下载字幕并返回纯文本，格式问题直接抛异常。 */
    fun downloadText(url: String): String {
        var bytes = fetch(url)
        // gzip 按魔数判断：有的直链本身就是 .gz 文件，http 层不会自动解压
        if (bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
            bytes = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        }
        val text = decode(bytes)
        if (text.isBlank()) error("字幕内容为空，换一条试试")
        if (!looksLikeSubtitle(text)) error("下载到的不是有效字幕，换一条试试")
        return text
    }

    /**
     * 从剧名猜搜索词：去掉扩展名、集数、分辨率、编码等发行信息。
     * 字幕是按片名搜的，带「第01集」「1080p」会让命中率掉一大截。
     */
    fun suggestQuery(title: String): String {
        var name = title.substringAfterLast('/').substringAfterLast('\\')
        name = Regex("\\.[A-Za-z0-9]{2,4}$").replace(name, "")
        name = Regex("第\\s*\\d+\\s*[集话話期]|\\bEP?\\s*\\d+\\b", RegexOption.IGNORE_CASE)
            .replace(name, " ")
        name = name.replace(Regex("[._]"), " ")
        name = Regex("\\[[^\\]]*\\]|\\([^)]*\\)").replace(name, " ")
        name = Regex(
            "\\b(2160p|1080p|720p|480p|4k|uhd|web[- ]?dl|webrip|bluray|blu-ray|bdrip|hdtv|" +
                "x264|x265|h\\.?264|h\\.?265|hevc|avc|aac|ac3|dts|ddp?\\d?(\\.\\d)?|10bit|8bit|" +
                "hdr|remux|proper|repack|extended)\\b",
            RegexOption.IGNORE_CASE,
        ).replace(name, " ")
        return name.replace(Regex("\\s+"), " ").trim()
    }

    private fun fetch(url: String): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .build()
        val result = runCatching { client.newCall(request).execute() }
            .getOrElse { error("连不上字幕库，检查网络后重试") }
        return result.use { response ->
            if (!response.isSuccessful) error("字幕库返回 HTTP ${response.code}")
            val bytes = response.body?.bytes() ?: error("字幕库返回了空内容")
            if (bytes.isEmpty()) error("字幕库返回了空内容")
            bytes
        }
    }

    private fun looksLikeSubtitle(text: String): Boolean =
        text.contains("-->") || text.contains("[Script Info]") || text.contains("Dialogue:")

    /** BOM 优先，其次严格 UTF-8，最后按 GB18030 兜底（国内字幕大量是 GBK）。 */
    private fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) {
                return String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16LE"))
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16BE"))
            }
        }
        val hasUtf8Bom = bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        val body = if (hasUtf8Bom) bytes.copyOfRange(3, bytes.size) else bytes
        val strictUtf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        }.getOrNull()
        return (strictUtf8 ?: String(body, Charset.forName("GB18030"))).removePrefix("\uFEFF")
    }

    private fun guessLanguage(name: String): String {
        fun hit(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(name)
        return when {
            hit("(cht|big5|繁|繁體)") -> "繁体中文"
            hit("(chs|chi|简|簡|中字|中文|gb)") -> "简体中文"
            hit("(\\beng\\b|english)") -> "英文"
            hit("(\\bjpn\\b|japanese|日语|日文)") -> "日文"
            hit("(\\bkor\\b|korean|韩语|韩文)") -> "韩文"
            else -> ""
        }
    }

    /** 迅雷的 languages 字段是「简体」「繁体」这种短名，补成完整说法。 */
    private fun normalizeLanguage(raw: String): String = when (raw.trim()) {
        "简体", "简中", "简" -> "简体中文"
        "繁体", "繁中", "繁" -> "繁体中文"
        "英语" -> "英文"
        "日语" -> "日文"
        "韩语" -> "韩文"
        "双语" -> "中英双语"
        else -> raw.trim()
    }

    /** 接口缺字段时会给字符串 "null"，统一按空处理。 */
    private fun JSONObject.str(key: String): String {
        val value = optString(key, "")
        return if (value == "null") "" else value
    }
}
