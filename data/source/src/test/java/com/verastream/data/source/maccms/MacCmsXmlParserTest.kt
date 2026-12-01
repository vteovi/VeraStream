package com.verastream.data.source.maccms

import com.verastream.core.common.AppResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MacCmsXmlParserTest {

    @Test
    fun `解析标准列表 XML 并读取分页属性`() {
        val body = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="xml">
              <list page="2" pagecount="10" total="200" limit="20">
                <video>
                  <vod_id>123</vod_id>
                  <vod_name>测试影片</vod_name>
                  <vod_pic>http://img.example.com/a.jpg</vod_pic>
                  <vod_remarks>更新至10集</vod_remarks>
                  <vod_year>2024</vod_year>
                  <vod_area>大陆</vod_area>
                  <type_name>动作片</type_name>
                  <vod_content>简介内容</vod_content>
                  <vod_play_from>线路一</vod_play_from>
                  <vod_play_url>第1集${'$'}http://cdn.example.com/1.m3u8</vod_play_url>
                </video>
                <video>
                  <vod_name>没有 id 的条目</vod_name>
                </video>
              </list>
            </rss>
        """.trimIndent()

        val result = MacCmsXmlParser.parse(body)
        assertTrue(result is AppResult.Success)
        val page = (result as AppResult.Success).value

        assertEquals(2, page.page)
        assertEquals(10, page.pageCount)
        assertEquals(200, page.total)
        // 缺 vod_id 的条目被丢弃
        assertEquals(1, page.vods.size)
        val vod = page.vods[0]
        assertEquals("123", vod.vodId)
        assertEquals("测试影片", vod.name)
        assertEquals("2024", vod.year)
        assertEquals("动作片", vod.typeName)
        assertEquals("线路一", vod.playFrom)
        assertTrue(page.classes.isEmpty())
    }

    @Test
    fun `解析分类 XML 的 class 节点`() {
        val body = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="xml">
              <list id="0">
                <class>
                  <type_id>1</type_id>
                  <type_name>电影</type_name>
                  <type_pid>0</type_pid>
                </class>
                <class>
                  <type_id>2</type_id>
                  <type_name>电视剧</type_name>
                  <type_pid>0</type_pid>
                </class>
              </list>
            </rss>
        """.trimIndent()

        val result = MacCmsXmlParser.parse(body)
        assertTrue(result is AppResult.Success)
        val page = (result as AppResult.Success).value

        assertEquals(2, page.classes.size)
        assertEquals("1", page.classes[0].typeId)
        assertEquals("电影", page.classes[0].name)
        assertEquals("2", page.classes[1].typeId)
        assertTrue(page.vods.isEmpty())
    }

    @Test
    fun `分页属性缺失时按第一页处理且 total 记为未知`() {
        val body = """
            <rss><list><video><vod_id>1</vod_id><vod_name>唯一</vod_name></video></list></rss>
        """.trimIndent()

        val result = MacCmsXmlParser.parse(body)
        assertTrue(result is AppResult.Success)
        val page = (result as AppResult.Success).value
        assertEquals(1, page.page)
        assertEquals(1, page.pageCount)
        // 0 表示未知：不能用本页条数顶替，否则会被误判成已到最后一页
        assertEquals(0, page.total)
    }

    @Test
    fun `官方XML接口的字段名与dd播放地址能解析`() {
        val body = """
            <rss version="5.1">
              <list page="1" pagecount="20" recordcount="400">
                <video>
                  <id>88</id>
                  <name>通用接口影片</name>
                  <pic>http://img.example.com/a.jpg</pic>
                  <type>动作片</type>
                  <note>更新至3集</note>
                  <year>2024</year>
                  <area>大陆</area>
                  <des><![CDATA[<p>简介内容</p>]]></des>
                  <dl>
                    <dd flag="m3u8"><![CDATA[第1集${'$'}http://cdn.example.com/1.m3u8#第2集${'$'}http://cdn.example.com/2.m3u8]]></dd>
                    <dd flag="ck"><![CDATA[第1集${'$'}http://cdn.example.com/1.mp4]]></dd>
                  </dl>
                </video>
                <class>
                  <ty id="1">电影</ty>
                  <ty id="2">电视剧</ty>
                </class>
              </list>
            </rss>
        """.trimIndent()

        val result = MacCmsParser.parse(body)
        assertTrue(result is AppResult.Success)
        val page = (result as AppResult.Success).value
        assertEquals(20, page.pageCount)
        assertEquals(400, page.total)
        assertEquals(2, page.classes.size)
        assertEquals("1", page.classes[0].typeId)
        assertEquals("电影", page.classes[0].name)

        val vod = page.vods.single()
        assertEquals("88", vod.vodId)
        assertEquals("通用接口影片", vod.name)
        assertEquals("动作片", vod.typeName)
        assertEquals("更新至3集", vod.remarks)
        assertEquals("m3u8\$\$\$ck", vod.playFrom)
        assertTrue(vod.playUrl?.contains("http://cdn.example.com/1.m3u8") == true)
    }

    @Test
    fun `缺少 list 节点返回解析失败`() {        val result = MacCmsXmlParser.parse("<rss><error>bad</error></rss>")
        assertTrue(result is AppResult.Failure)
    }

    @Test
    fun `非法 XML 返回解析失败而不是崩溃`() {
        val result = MacCmsXmlParser.parse("<rss><list><video>")
        assertTrue(result is AppResult.Failure)
    }

    @Test
    fun `入口解析器把 XML 响应自动分流到 XML 解析`() {
        val body = """
            <rss version="xml">
              <list page="1" pagecount="3" total="60">
                <video><vod_id>9</vod_id><vod_name>经入口分流</vod_name></video>
              </list>
            </rss>
        """.trimIndent()

        val result = MacCmsParser.parse(body)
        assertTrue(result is AppResult.Success)
        val page = (result as AppResult.Success).value
        assertEquals(3, page.pageCount)
        assertEquals("经入口分流", page.vods[0].name)
    }
}
