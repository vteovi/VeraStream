package com.verastream.data.source.maccms

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MacCmsParserTest {

    @Test
    fun `解析正常响应并把数字型字段转成字符串`() {
        val body = """
            {
              "code": 1,
              "msg": "数据列表",
              "page": 1,
              "pagecount": "10",
              "total": 200,
              "list": [
                {
                  "vod_id": 123,
                  "vod_name": "测试影片",
                  "vod_pic": "http://img.example.com/a.jpg",
                  "vod_remarks": "更新至10集",
                  "vod_year": 2024,
                  "vod_area": "大陆",
                  "type_name": "动作片",
                  "vod_content": "<p>简介&nbsp;内容</p>",
                  "vod_play_from": "线路一",
                  "vod_play_url": "第1集${'$'}http://cdn.example.com/1.m3u8"
                }
              ],
              "class": [
                { "type_id": 1, "type_name": "电影" },
                { "type_id": 2, "type_name": "电视剧" }
              ]
            }
        """.trimIndent()

        val result = MacCmsParser.parse(body)
        assertTrue(result is AppResult.Success)
        val page = (result as AppResult.Success).value

        assertEquals(10, page.pageCount)
        assertEquals(1, page.vods.size)
        assertEquals("123", page.vods[0].vodId)
        assertEquals("2024", page.vods[0].year)
        assertEquals(2, page.classes.size)
        assertEquals("1", page.classes[0].typeId)
    }

    @Test
    fun `缺少 list 与 class 字段时返回空集合而不是失败`() {
        val result = MacCmsParser.parse("""{"code":1,"msg":"ok"}""")
        assertTrue(result is AppResult.Success)
        val page = (result as AppResult.Success).value
        assertTrue(page.vods.isEmpty())
        assertTrue(page.classes.isEmpty())
        assertEquals(1, page.pageCount)
    }

    @Test
    fun `缺少识别字段的条目被丢弃`() {
        val body = """
            {
              "code": 1,
              "list": [
                { "vod_name": "没有 id" },
                { "vod_id": "456" },
                { "vod_id": "789", "vod_name": "有效条目" }
              ]
            }
        """.trimIndent()

        val page = (MacCmsParser.parse(body) as AppResult.Success).value
        assertEquals(1, page.vods.size)
        assertEquals("789", page.vods[0].vodId)
    }

    @Test
    fun `XML 响应分流到 XML 解析，缺少 list 节点报解析错误`() {
        val result = MacCmsParser.parse("""<?xml version="1.0" encoding="utf-8"?><rss></rss>""")
        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is DataError.Parse)
    }

    @Test
    fun `非法 JSON 返回解析错误`() {
        val result = MacCmsParser.parse("this is not json")
        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is DataError.Parse)
    }

    @Test
    fun `错误码透传源站提示`() {
        val result = MacCmsParser.parse("""{"code":0,"msg":"参数错误"}""")
        assertTrue(result is AppResult.Failure)
        val error = (result as AppResult.Failure).error
        assertEquals("参数错误", error.message)
    }

    @Test
    fun `空响应返回空数据错误`() {
        val result = MacCmsParser.parse("   ")
        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is DataError.Empty)
    }
}
