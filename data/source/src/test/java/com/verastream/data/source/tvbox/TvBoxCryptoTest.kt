package com.verastream.data.source.tvbox

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvBoxCryptoTest {

    private val json = """{"sites":[{"name":"A","api":"https://a.com/api.php/provide/vod/"}]}"""

    @Test
    fun `解密十六进制加密配置`() {
        val encoded = encrypt(json, key = "123456", iv = "1795703377520")

        assertEquals(json, TvBoxCrypto.decode(encoded))
    }

    @Test
    fun `非加密内容返回 null`() {
        assertNull(TvBoxCrypto.decode(json))
    }

    @Test
    fun `密文长度不是 16 的倍数时返回 null`() {
        val encoded = encrypt(json, key = "123456", iv = "1795703377520")

        assertNull(TvBoxCrypto.decode(encoded.dropLast(2)))
    }

    private fun encrypt(plain: String, key: String, iv: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(pad16(key), "AES"),
            IvParameterSpec(pad16(iv)),
        )
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val bytes = "\$#$key#\$".toByteArray(Charsets.UTF_8) + body + iv.toByteArray(Charsets.UTF_8)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun pad16(value: String): ByteArray {
        val out = ByteArray(16) { 0x30 }
        val bytes = value.toByteArray(Charsets.UTF_8)
        bytes.copyInto(out, 0, 0, minOf(bytes.size, 16))
        return out
    }
}
