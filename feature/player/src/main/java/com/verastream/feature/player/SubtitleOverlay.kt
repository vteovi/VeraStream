package com.verastream.feature.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.TrackGroup
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** 一条字幕：起止时间与文本。 */
data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

/** 片源自带的一条字幕轨，面板里用来手动挑语言。 */
data class TextTrackEntry(val group: TrackGroup, val label: String, val selected: Boolean)

/**
 * 轻量外挂字幕解析：支持 SRT / WebVTT / ASS / SSA。
 *
 * 只取纯文本，样式标签一律剥掉 —— 显示层统一用描边白字，
 * 各家字幕自带的字体、颜色、字号在手机小屏上反而更难读。
 * 解析结果由播放页自己按进度叠一层文字，不走播放内核的字幕轨道，
 * 这样 m3u8 / mp4 / 爬虫源都能挂同一份字幕。
 */
object SubtitleParser {

    /** 读文件并解析；失败时抛异常，异常消息可直接展示给用户。 */
    fun load(context: Context, uri: Uri): List<SubtitleCue> {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("读不到这个字幕文件")
        if (bytes.isEmpty()) error("字幕文件是空的")
        val cues = parse(uri.lastPathSegment.orEmpty().lowercase(), decode(bytes))
        if (cues.isEmpty()) error("没解析出字幕内容，确认是 srt / ass / vtt 格式")
        return cues
    }

    /** 先按 UTF-8 严格解码，失败再退 GBK：国内字幕站下发的 srt 有一半是 GBK。 */
    private fun decode(bytes: ByteArray): String {
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        val text = utf8 ?: String(bytes, Charset.forName("GBK"))
        return text.removePrefix("\uFEFF")
    }

    fun parse(fileName: String, raw: String): List<SubtitleCue> {
        val text = raw.removePrefix("\uFEFF")
        return when {
            fileName.endsWith(".ass") || fileName.endsWith(".ssa") ||
                text.contains("[Events]", ignoreCase = true) -> parseAss(text)

            else -> parseSrtLike(text)
        }
    }

    /** SRT 与 WebVTT 的文件结构一致，都用 `00:00:01,000 --> 00:00:04,000` 这种时间行。 */
    private fun parseSrtLike(text: String): List<SubtitleCue> {
        val lines = text.split("\r\n", "\n", "\r")
        val cues = mutableListOf<SubtitleCue>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (!line.contains("-->")) {
                index++
                continue
            }
            val halves = line.split("-->")
            val start = parseTimestamp(halves.getOrNull(0).orEmpty())
            // 时间行后面常带 "align:start position:10%"，取第一个空格前的部分
            val endRaw = halves.getOrNull(1).orEmpty().trim().substringBefore(' ')
            val end = parseTimestamp(endRaw)
            index++
            val buffer = StringBuilder()
            while (index < lines.size && lines[index].isNotBlank() && !lines[index].contains("-->")) {
                if (buffer.isNotEmpty()) buffer.append('\n')
                buffer.append(stripTags(lines[index]))
                index++
            }
            val content = buffer.toString().trim()
            if (start != null && end != null && end > start && content.isNotEmpty()) {
                cues += SubtitleCue(start, end, content)
            }
        }
        return cues.sortedBy { it.startMs }
    }

    /** ASS/SSA：只关心 [Events] 里的 Dialogue 行，字段顺序按 Format 行动态取。 */
    private fun parseAss(text: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        var inEvents = false
        var fields: List<String> = emptyList()
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            when {
                line.startsWith("[") -> inEvents = line.equals("[Events]", ignoreCase = true)
                inEvents && line.startsWith("Format:", ignoreCase = true) -> {
                    fields = line.substringAfter(':').split(',').map { it.trim().lowercase() }
                }

                inEvents && line.startsWith("Dialogue:", ignoreCase = true) -> {
                    // 文本字段自己可能带逗号，按字段数截断，最后一段保留剩余内容
                    val limit = fields.size.coerceAtLeast(10)
                    val parts = line.substringAfter(':').split(',', limit = limit)
                    val startIndex = fields.indexOf("start").takeIf { it >= 0 } ?: 1
                    val endIndex = fields.indexOf("end").takeIf { it >= 0 } ?: 2
                    val textIndex = fields.indexOf("text").takeIf { it >= 0 } ?: 9
                    val start = parseTimestamp(parts.getOrNull(startIndex).orEmpty())
                    val end = parseTimestamp(parts.getOrNull(endIndex).orEmpty())
                    val content = cleanAssText(parts.getOrNull(textIndex).orEmpty())
                    if (start != null && end != null && end > start && content.isNotBlank()) {
                        cues += SubtitleCue(start, end, content)
                    }
                }
            }
        }
        return cues.sortedBy { it.startMs }
    }

    /** 兼容 `00:00:01,000`、`00:00:01.000`、`0:00:01.00`（ASS 的厘秒）与两段式 `00:01.000`。 */
    private fun parseTimestamp(value: String): Long? {
        val cleaned = value.trim().replace(',', '.').replace('：', ':')
        if (!cleaned.contains(':')) return null
        val parts = cleaned.split(':')
        return runCatching {
            val hours = if (parts.size >= 3) parts[parts.size - 3].trim().toLong() else 0L
            val minutes = parts[parts.size - 2].trim().toLong()
            val seconds = parts.last().trim().toDouble()
            ((hours * 3600 + minutes * 60 + seconds) * 1000).toLong()
        }.getOrNull()
    }

    private fun stripTags(value: String): String = value
        .replace(TAG_REGEX, "")
        .replace("\\N", "\n")
        .replace("\\n", "\n")

    private fun cleanAssText(value: String): String = value
        .replace(ASS_STYLE_REGEX, "")
        .replace("\\N", "\n")
        .replace("\\n", "\n")
        .replace("\\h", " ")
        .trim()

    private val TAG_REGEX = Regex("<[^>]*>")
    private val ASS_STYLE_REGEX = Regex("\\{[^}]*\\}")
}
