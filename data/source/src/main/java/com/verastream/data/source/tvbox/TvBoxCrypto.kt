package com.verastream.data.source.tvbox

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * TVBox 加密配置解码。
 *
 * 网络上是十六进制文本，解出来是：
 * `$#<key>#$` + AES-128-CBC(PKCS7) 密文 + 尾部 13 字节 IV。
 * key 与 IV 不足 16 字节时用 ASCII '0' 右补，超出则截断（与 TVBox 官方实现一致）。
 */
object TvBoxCrypto {

    private const val IV_LENGTH = 13
    private const val KEY_LENGTH = 16
    private const val HEAD_START = 0x24 // '$'
    private const val HEAD_SEP = 0x23 // '#'

    /** 解不开或不是加密配置时返回 null。 */
    fun decode(content: String): String? {
        val text = content.trim()
        if (text.isEmpty()) return null
        val raw = when {
            text.startsWith("\$#") -> text.toByteArray(Charsets.UTF_8)
            text.startsWith("2423") -> hexToBytes(text) ?: return null
            else -> return null
        }
        if (raw.size < 32) return null

        val keyStart = indexOf(raw, byteArrayOf(HEAD_START.toByte(), HEAD_SEP.toByte()), 0)
        if (keyStart !in 0..8) return null
        val keyEnd = indexOf(raw, byteArrayOf(HEAD_SEP.toByte(), HEAD_START.toByte()), keyStart + 2)
        if (keyEnd < 0) return null

        val bodyStart = keyEnd + 2
        val bodyEnd = raw.size - IV_LENGTH
        if (bodyEnd <= bodyStart) return null
        val body = raw.copyOfRange(bodyStart, bodyEnd)
        if (body.size % 16 != 0) return null

        val key = String(raw, keyStart + 2, keyEnd - keyStart - 2, Charsets.UTF_8)
        val iv = String(raw, bodyEnd, IV_LENGTH, Charsets.UTF_8)

        return runCatching {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(padKey(key), "AES"),
                IvParameterSpec(padKey(iv)),
            )
            val plain = String(cipher.doFinal(body), Charsets.UTF_8).trim()
            if (plain.startsWith("{") || plain.startsWith("[")) plain else null
        }.getOrNull()
    }

    /** 不足 16 字节用 '0' 右补，超出则截断。 */
    private fun padKey(value: String): ByteArray {
        val bytes = value.trim().toByteArray(Charsets.UTF_8)
        val out = ByteArray(KEY_LENGTH) { 0x30 }
        bytes.copyInto(out, 0, 0, minOf(bytes.size, KEY_LENGTH))
        return out
    }

    private fun hexToBytes(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        val out = ByteArray(text.length / 2)
        for (i in out.indices) {
            val high = hexValue(text[i * 2])
            val low = hexValue(text[i * 2 + 1])
            if (high < 0 || low < 0) return null
            out[i] = ((high shl 4) or low).toByte()
        }
        return out
    }

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty()) return -1
        for (i in from..haystack.size - needle.size) {
            var matched = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return i
        }
        return -1
    }
}
