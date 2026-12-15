package com.verastream.data.source.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveListParserTest {

    @Test
    fun `解析 json 分组频道列表`() {
        val json = """
            [
              {"group":"央视","channels":[
                {"name":"CCTV-1","urls":["http://a.com/1.m3u8","http://b.com/1.m3u8"]},
                {"name":"CCTV-2","url":"http://a.com/2.m3u8"}
              ]},
              {"group":"卫视","channels":[{"name":"湖南卫视","urls":["http://a.com/hn.m3u8"]}]}
            ]
        """.trimIndent()

        val groups = LiveListParser.parse(json)

        assertEquals(2, groups.size)
        assertEquals("央视", groups[0].name)
        assertEquals(listOf("CCTV-1", "CCTV-2"), groups[0].channels.map { it.name })
        assertEquals(2, groups[0].channels[0].urls.size)
        assertEquals(listOf("http://a.com/2.m3u8"), groups[0].channels[1].urls)
        assertEquals("卫视", groups[1].name)
    }

    @Test
    fun `json 列表支持 groups 包装与扁平写法`() {
        val wrapped = LiveListParser.parse(
            """{"groups":[{"name":"地方","channels":[{"name":"长沙","urls":["http://a.com/cs.m3u8"]}]}]}""",
        )
        assertEquals("地方", wrapped.single().name)
        assertEquals("长沙", wrapped.single().channels.single().name)

        val flat = LiveListParser.parse("""[{"name":"CCTV-1","url":"http://a.com/1.m3u8"}]""")
        assertEquals("CCTV-1", flat.single().channels.single().name)
    }

    @Test
    fun `解析 txt 列表并按分组归并`() {
        val txt = """
            央视,#genre#
            CCTV-1,http://a.com/1.m3u8#http://b.com/1.m3u8
            CCTV-2,http://a.com/2.m3u8
            卫视,#genre#
            湖南卫视,http://a.com/hn.m3u8
        """.trimIndent()

        val groups = LiveListParser.parse(txt)

        assertEquals(listOf("央视", "卫视"), groups.map { it.name })
        assertEquals(2, groups[0].channels[0].urls.size)
        assertEquals(1, groups[1].channels.size)
    }

    @Test
    fun `解析 m3u 列表`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-name="CCTV1" group-title="央视",CCTV-1
            http://a.com/1.m3u8
            #EXTINF:-1 group-title="卫视",湖南卫视
            http://a.com/hn.m3u8
        """.trimIndent()

        val groups = LiveListParser.parse(m3u)

        assertEquals(listOf("央视", "卫视"), groups.map { it.name })
        assertTrue(groups.all { it.channels.isNotEmpty() })
    }

    @Test
    fun `识别直播列表地址与媒体地址`() {
        assertTrue(LivePlaylists.looksLikePlaylist("http://a.com/live.txt"))
        assertTrue(LivePlaylists.looksLikePlaylist("http://a.com/live.m3u"))
        assertTrue(LivePlaylists.looksLikePlaylist("proxy://do=live&type=txt&ext=aHR0cA=="))
        assertTrue(!LivePlaylists.looksLikePlaylist("http://a.com/1.m3u8"))
        assertTrue(!LivePlaylists.looksLikePlaylist("http://a.com/live/ch1"))
    }

    @Test
    fun `proxy 地址解出真实列表地址`() {
        // aHR0cDovL2EuY29tL2xpdmUudHh0 是 http://a.com/live.txt 的 base64
        val url = LivePlaylists.resolve(
            "proxy://do=live&type=txt&ext=aHR0cDovL2EuY29tL2xpdmUudHh0",
            decodeBase64 = { text ->
                runCatching { String(java.util.Base64.getDecoder().decode(text)) }.getOrNull()
            },
        )
        assertEquals("http://a.com/live.txt", url)
    }

    @Test
    fun `本地文件地址不做请求`() {
        assertTrue(LivePlaylists.isLocalFile("clan://localhost/TVBox/live.txt"))
        assertEquals(null, LivePlaylists.resolve("clan://localhost/TVBox/live.txt"))
    }
}
