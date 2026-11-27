package com.verastream.core.network

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * 三级字符集判定：BOM → Content-Type → 页面 meta → 默认 UTF-8，最后用 GBK 兜底。
 *
 * 部分苹果CMS 站点仍返回 GBK，直接按 UTF-8 解码会把中文变成乱码，
 * 因此用替换字符数量比较两种解码结果，选择更可靠的一个。
 */
object CharsetSniffer {

    private val META_CHARSET_REGEX = Regex(
        """charset\s*=\s*["']?\s*([A-Za-z0-9_\-]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun decode(bytes: ByteArray, contentType: String?): String {
        if (bytes.isEmpty()) return ""

        bomCharset(bytes)?.let { charset ->
            return stripBom(String(bytes, charset))
        }
        headerCharset(contentType)?.let { charset ->
            val text = runCatching { String(bytes, charset) }.getOrNull()
            if (text != null) return stripBom(text)
        }
        metaCharset(bytes)?.let { charset ->
            val text = runCatching { String(bytes, charset) }.getOrNull()
            if (text != null) return stripBom(text)
        }

        val utf8 = String(bytes, StandardCharsets.UTF_8)
        if (!utf8.contains(REPLACEMENT_CHAR)) return utf8

        val gbk = runCatching { String(bytes, Charset.forName("GBK")) }.getOrNull() ?: return utf8
        return if (gbk.count { it == REPLACEMENT_CHAR } <= utf8.count { it == REPLACEMENT_CHAR }) gbk else utf8
    }

    private const val REPLACEMENT_CHAR = '\uFFFD'

    private fun bomCharset(bytes: ByteArray): Charset? = when {
        bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte() -> StandardCharsets.UTF_8

        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> StandardCharsets.UTF_16BE
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> StandardCharsets.UTF_16LE
        else -> null
    }

    private fun stripBom(text: String): String =
        if (text.startsWith('\uFEFF')) text.substring(1) else text

    private fun headerCharset(contentType: String?): Charset? {
        val value = contentType ?: return null
        val match = META_CHARSET_REGEX.find(value) ?: return null
        return runCatching { Charset.forName(match.groupValues[1]) }.getOrNull()
    }

    private fun metaCharset(bytes: ByteArray): Charset? {
        val headSize = minOf(bytes.size, 2048)
        val head = String(bytes, 0, headSize, StandardCharsets.ISO_8859_1)
        val match = META_CHARSET_REGEX.find(head) ?: return null
        val name = match.groupValues[1]
        if (name.equals("utf-8", ignoreCase = true) || name.equals("utf8", ignoreCase = true)) {
            return StandardCharsets.UTF_8
        }
        return runCatching { Charset.forName(name) }.getOrNull()
    }
}
