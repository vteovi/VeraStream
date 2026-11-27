package com.verastream.data.source.maccms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MacCmsPlayUrlParserTest {

    private val origin = "http://api.example.com"

    /** 线路分隔符，避免在字符串模板里写 `$`。 */
    private val lineSep = "\$\$\$"

    @Test
    fun `正常多线路多分集`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = "线路一${lineSep}线路二",
            playUrl = "第01集\$http://cdn.example.com/1.m3u8#第02集\$http://cdn.example.com/2.m3u8" +
                "${lineSep}正片\$http://cdn2.example.com/a.mp4",
            playNote = null,
            origin = origin,
        )

        assertEquals(2, lines.size)
        assertEquals("线路一", lines[0].name)
        assertEquals(2, lines[0].episodes.size)
        assertEquals("第01集", lines[0].episodes[0].name)
        assertEquals("http://cdn.example.com/1.m3u8", lines[0].episodes[0].url)
        assertEquals("线路二", lines[1].name)
        assertEquals(1, lines[1].episodes.size)
        assertEquals("正片", lines[1].episodes[0].name)
    }

    @Test
    fun `播放地址为 null 或空串`() {
        assertTrue(MacCmsPlayUrlParser.parse(null, null, null, origin).isEmpty())
        assertTrue(MacCmsPlayUrlParser.parse("线路一", "", null, origin).isEmpty())
        assertTrue(MacCmsPlayUrlParser.parse("线路一", "   ", null, origin).isEmpty())
    }

    @Test
    fun `线路数与地址数不一致时以较少一方为准`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = "线路一${lineSep}线路二${lineSep}线路三",
            playUrl = "第1集\$http://cdn.example.com/1.m3u8",
            playNote = null,
            origin = origin,
        )

        assertEquals(1, lines.size)
        assertEquals("线路一", lines[0].name)
    }

    @Test
    fun `缺少线路名时按序号补全`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = null,
            playUrl = "第1集\$http://cdn.example.com/1.m3u8${lineSep}第1集\$http://cdn.example.com/2.m3u8",
            playNote = null,
            origin = origin,
        )

        assertEquals(listOf("线路1", "线路2"), lines.map { it.name })
    }

    @Test
    fun `分集串没有美元符时整串当作地址`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = "线路一",
            playUrl = "http://cdn.example.com/1.m3u8#http://cdn.example.com/2.m3u8",
            playNote = null,
            origin = origin,
        )

        val episodes = lines.single().episodes
        assertEquals(2, episodes.size)
        assertEquals("1", episodes[0].name)
        assertEquals("http://cdn.example.com/1.m3u8", episodes[0].url)
        assertEquals("2", episodes[1].name)
    }

    @Test
    fun `地址本身含美元符时只以第一个切分`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = "线路一",
            playUrl = "第1集\$http://cdn.example.com/1.m3u8?sign=a\$b",
            playNote = null,
            origin = origin,
        )

        val episode = lines.single().episodes.single()
        assertEquals("第1集", episode.name)
        assertEquals("http://cdn.example.com/1.m3u8?sign=a\$b", episode.url)
    }

    @Test
    fun `分集串以美元符开头时名称退化为序号`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = "线路一",
            playUrl = "\$http://cdn.example.com/1.m3u8",
            playNote = null,
            origin = origin,
        )

        val episode = lines.single().episodes.single()
        assertEquals("1", episode.name)
        assertEquals("http://cdn.example.com/1.m3u8", episode.url)
    }

    @Test
    fun `相对地址按接口域名补全`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = "线路一",
            playUrl = "第1集\$/vod/1.m3u8#第2集\$vod/2.m3u8#第3集\$//cdn.example.com/3.m3u8",
            playNote = null,
            origin = origin,
        )

        val urls = lines.single().episodes.map { it.url }
        assertEquals("http://api.example.com/vod/1.m3u8", urls[0])
        assertEquals("http://api.example.com/vod/2.m3u8", urls[1])
        assertEquals("https://cdn.example.com/3.m3u8", urls[2])
    }

    @Test
    fun `磁力与 ed2k 地址标记为不可播放但保留`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = "线路一",
            playUrl = "第1集\$magnet:?xt=urn:btih:abc#第2集\$ed2k://|file|a.mkv|1|h|/",
            playNote = null,
            origin = origin,
        )

        val episodes = lines.single().episodes
        assertEquals(2, episodes.size)
        assertFalse(episodes[0].playable)
        assertFalse(episodes[1].playable)
    }

    @Test
    fun `分集名重复时保持顺序并递增序号`() {
        val lines = MacCmsPlayUrlParser.parse(
            playFrom = "线路一",
            playUrl = "第01集\$http://cdn.example.com/1.m3u8#第01集\$http://cdn.example.com/2.m3u8",
            playNote = null,
            origin = origin,
        )

        val episodes = lines.single().episodes
        assertEquals(2, episodes.size)
        assertEquals(listOf(1, 2), episodes.map { it.index })
        assertEquals(listOf("第01集", "第01集"), episodes.map { it.name })
    }
}
