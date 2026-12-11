package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionParserTest {

    private val parser = SubscriptionParser()

    @Test
    fun `解析自有订阅格式`() {
        val raw = """
            {
              "version": 1,
              "name": "我的源",
              "sources": [
                { "name": "站点A", "api": "https://a.example.com/api.php/provide/vod/" },
                { "name": "站点B", "api": "https://b.example.com/api.php/provide/vod/", "enabled": false }
              ]
            }
        """.trimIndent()

        val result = parser.parse(raw)
        assertTrue(result is AppResult.Success)
        val entries = (result as AppResult.Success).value.entries
        assertEquals(2, entries.size)
        assertEquals("站点A", entries[0].name)
        assertTrue(entries[0].enabled)
        assertEquals(false, entries[1].enabled)
    }

    @Test
    fun `解析裸数组`() {
        val raw = """[{"name":"站点A","api":"https://a.example.com/api.php/provide/vod/"}]"""
        val entries = (parser.parse(raw) as AppResult.Success).value.entries
        assertEquals(1, entries.size)
        assertEquals("站点A", entries[0].name)
    }

    @Test
    fun `TVBox 配置提取采集接口与 JS 源`() {
        val raw = """
            {
              "sites": [
                { "key": "csp_A", "name": "XPath源", "type": 3, "api": "csp_A" },
                { "key": "spider_B", "name": "Spider源", "type": 0, "api": "csp_B" },
                { "key": "api_cms", "name": "CMS源", "type": 1, "api": "https://c.example.com/api.php/provide/vod/" },
                { "key": "api_douban", "name": "豆瓣", "type": 3, "api": "./js/豆瓣.js" }
              ]
            }
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        assertEquals(2, result.entries.size)
        assertEquals("CMS源", result.entries[0].name)
        // JS 源的 api 是脚本地址，相对路径交给订阅导入按配置地址补全
        assertEquals(SourceType.JS, result.entries[1].type)
        assertEquals("./js/豆瓣.js", result.entries[1].api)
        assertEquals(2, result.skipped.size)
    }

    @Test
    fun `TVBox 配置里的 js 脚本识别为 JS 源`() {
        val raw = """
            {
              "sites": [
                { "key": "js_A", "name": "JS源", "type": 3,
                  "api": "https://a.example.com/js/drpy.js?ver=2",
                  "ext": { "site": "https://a.example.com" } },
                { "key": "js_B", "name": "普通采集", "type": 1,
                  "api": "https://b.example.com/api.php/provide/vod/" }
              ]
            }
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        assertEquals(2, result.entries.size)
        assertEquals(SourceType.JS, result.entries[0].type)
        assertEquals("https://a.example.com/js/drpy.js?ver=2", result.entries[0].api)
        assertEquals("""{"site":"https://a.example.com"}""", result.entries[0].ext)
        assertEquals(SourceType.CMS, result.entries[1].type)
        assertEquals(0, result.skipped.size)
    }

    @Test
    fun `csp 爬虫源的 ext 是采集接口时按采集站导入`() {
        val raw = """
            {
              "sites": [
                { "name": "西瓜影院", "type": 3, "api": "csp_MacCmsApi",
                  "ext": "https://caiji.xgzyapi.com/api.php/provide/vod/" },
                { "name": "规则源", "type": 3, "api": "csp_WebRule",
                  "ext": "http://box.iqinu.com/json/rule/kxyy.json" }
              ]
            }
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        // 西瓜影院的 ext 就是采集接口，直接建成采集站；规则源没有 jar，仍然跳过
        assertEquals(1, result.entries.size)
        assertEquals("西瓜影院", result.entries[0].name)
        assertEquals(SourceType.CMS, result.entries[0].type)
        assertEquals(1, result.skipped.size)
    }

    @Test
    fun `采集站接口不是苹果CMS 标准路径也能导入`() {
        val raw = """
            {
              "sites": [
                { "name": "星光4K", "type": 1, "api": "https://xkykmovie.com/api/maccms" },
                { "name": "自建接口", "type": 1, "api": "https://vod.example.com/vodjson" }
              ]
            }
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        assertEquals(2, result.entries.size)
        assertEquals(0, result.skipped.size)
    }

    @Test
    fun `TVBox 配置中未标注 type 的苹果CMS 源也能识别`() {
        val raw = """
            {
              "sites": [
                { "name": "无type的CMS", "api": "https://d.example.com/api.php/provide/vod/" }
              ]
            }
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        assertEquals(1, result.entries.size)
        assertEquals("无type的CMS", result.entries[0].name)
    }

    @Test
    fun `TVBox spider 源从 ext 里挖出苹果CMS 接口`() {
        val raw = """
            {
              "sites": [
                { "key": "spider_A", "name": "聚合源", "type": 3,
                  "ext": "https://cj.example.com/api.php/provide/vod/" },
                { "key": "spider_B", "name": "对象ext", "type": 3,
                  "ext": { "site": "https://ys.example.com/api.php/v1.vod" } },
                { "key": "spider_C", "name": "纯脚本", "type": 3,
                  "ext": "http://x.example.com/douban.json" }
              ]
            }
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        assertEquals(2, result.entries.size)
        assertEquals(1, result.skipped.size)
    }

    @Test
    fun `TVBox 配置里的 py 脚本识别为 Python 源`() {
        val raw = """
            {
              "sites": [
                { "key": "py_A", "name": "Python源", "type": 3, "api": "https://a.example.com/spider.py", "ext": "./json" },
                { "key": "py_B", "name": "相对路径", "type": 3, "api": "./spider.py" }
              ]
            }
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        // 相对路径也是 Python 源，由订阅导入按配置地址补全
        assertEquals(2, result.entries.size)
        assertEquals(SourceType.PYTHON, result.entries[0].type)
        assertEquals("https://a.example.com/spider.py", result.entries[0].api)
        assertEquals("./json", result.entries[0].ext)
        assertEquals("Python源", result.entries[0].name)
        assertEquals(SourceType.PYTHON, result.entries[1].type)
        assertEquals("./spider.py", result.entries[1].api)
        assertEquals(0, result.skipped.size)
    }

    @Test
    fun `能解析 TVBox 加密配置`() {
        val plain = """
            {"sites":[{"name":"加密源","type":1,"api":"https://e.example.com/api.php/provide/vod/"}]}
        """.trimIndent()

        val result = parser.parse(encryptTvBox(plain))
        assertTrue(result is AppResult.Success)
        assertEquals(1, (result as AppResult.Success).value.entries.size)
    }

    @Test
    fun `多仓 urls 解析为待拉取地址`() {
        val raw = """
            {"urls":[{"url":"https://a.example.com/sub1.json","name":"子仓"},"https://b.example.com/sub2.json"]}
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        assertEquals(2, result.subscriptionUrls.size)
    }

    @Test
    fun `重复接口只保留一个`() {
        val raw = """
            [
              {"name":"A","api":"https://a.example.com/api.php/provide/vod/"},
              {"name":"A2","api":"https://a.example.com/api.php/provide/vod"}
            ]
        """.trimIndent()

        val entries = (parser.parse(raw) as AppResult.Success).value.entries
        assertEquals(1, entries.size)
    }

    @Test
    fun `无法识别的格式返回解析错误`() {
        val result = parser.parse("""{"foo":"bar"}""")
        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is DataError.Parse)
    }

    @Test
    fun `非 JSON 内容返回解析错误`() {
        val result = parser.parse("<html></html>")
        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is DataError.Parse)
    }

    @Test
    fun `解析 zyfun 的 tbl_site 格式`() {
        val raw = """
            {"tbl_site":[{"key":"k1","name":"站点A","api":"https://a.example.com/api.php/provide/vod/","type":1}]}
        """.trimIndent()

        val entries = (parser.parse(raw) as AppResult.Success).value.entries
        assertEquals(1, entries.size)
        assertEquals("站点A", entries[0].name)
    }

    @Test
    fun `sites 包在 data 对象里也能解析`() {
        val raw = """
            {"sites":{"default":1,"data":[{"key":"k1","name":"站点A","api":"https://a.example.com/api.php/provide/vod/","type":1}]}}
        """.trimIndent()

        val entries = (parser.parse(raw) as AppResult.Success).value.entries
        assertEquals(1, entries.size)
    }

    @Test
    fun `JSONP 包裹的配置也能解析`() {
        val raw = """
            callback({"sites":[{"name":"站点A","type":1,"api":"https://a.example.com/api.php/provide/vod/"}]});
        """.trimIndent()

        val entries = (parser.parse(raw) as AppResult.Success).value.entries
        assertEquals(1, entries.size)
    }

    @Test
    fun `带 BOM 的配置文件也能解析`() {
        val raw = "\uFEFF" + """{"sites":[{"name":"站点A","type":1,"api":"https://a.example.com/api.php/provide/vod/"}]}"""

        val entries = (parser.parse(raw) as AppResult.Success).value.entries
        assertEquals(1, entries.size)
    }

    /** 按 TVBox 规则加密：`$#key#$` + AES-128-CBC 密文 + 13 字节 IV，输出十六进制。 */
    private fun encryptTvBox(plain: String): String {
        val key = "123456"
        val iv = "1795703377520"
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(pad16(key), "AES"),
            javax.crypto.spec.IvParameterSpec(pad16(iv)),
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
