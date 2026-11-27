package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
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
    fun `TVBox 配置只提取苹果CMS 接口型的源`() {
        val raw = """
            {
              "sites": [
                { "key": "csp_A", "name": "XPath源", "type": 3, "api": "csp_A" },
                { "key": "spider_B", "name": "Spider源", "type": 0, "api": "csp_B" },
                { "key": "api_cms", "name": "CMS源", "type": 1, "api": "https://c.example.com/api.php/provide/vod/" },
                { "key": "api_douban", "name": "豆瓣", "type": 1, "api": "https://douban.example.com/api" }
              ]
            }
        """.trimIndent()

        val result = (parser.parse(raw) as AppResult.Success).value
        assertEquals(1, result.entries.size)
        assertEquals("CMS源", result.entries[0].name)
        assertEquals(3, result.skipped.size)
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
}
