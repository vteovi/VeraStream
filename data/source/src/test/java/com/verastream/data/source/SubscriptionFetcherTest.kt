package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.datastore.AppSettings
import com.verastream.core.model.DataError
import com.verastream.core.network.HttpEngine
import com.verastream.core.network.TextResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionFetcherTest {

    private val settings = AppSettings()

    @Test
    fun `JSON 直链直接返回内容`() = runTest {
        val fetcher = SubscriptionFetcher(
            FakeHttp(mapOf("https://a.example.com/config.json" to CONFIG)),
        )

        val result = fetcher.fetch("https://a.example.com/config.json", settings)

        assertTrue(result is AppResult.Success)
        assertEquals(CONFIG, (result as AppResult.Success).value)
    }

    @Test
    fun `网页里提取 json 链接再拉取`() = runTest {
        val html = """<html><body><a href="/files/tvbox.json">下载配置</a></body></html>"""
        val fetcher = SubscriptionFetcher(
            FakeHttp(
                mapOf(
                    "https://box.iqinu.com" to html,
                    "https://box.iqinu.com/files/tvbox.json" to CONFIG,
                ),
            ),
        )

        val result = fetcher.fetch("https://box.iqinu.com", settings)

        assertTrue(result is AppResult.Success)
        assertEquals(CONFIG, (result as AppResult.Success).value)
    }

    @Test
    fun `自动补全 https 前缀`() = runTest {
        val fetcher = SubscriptionFetcher(
            FakeHttp(mapOf("https://a.example.com/config.json" to CONFIG)),
        )

        val result = fetcher.fetch("a.example.com/config.json", settings)

        assertTrue(result is AppResult.Success)
    }

    @Test
    fun `网页里没有 json 链接时报错`() = runTest {
        val fetcher = SubscriptionFetcher(
            FakeHttp(mapOf("https://box.iqinu.com" to "<html>站点创建成功</html>")),
        )

        val result = fetcher.fetch("https://box.iqinu.com", settings)

        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is DataError.Parse)
    }

    @Test
    fun `TVBox 加密配置原样返回`() = runTest {
        val encrypted = "2423" + "ab".repeat(40)
        val fetcher = SubscriptionFetcher(
            FakeHttp(mapOf("https://box.iqinu.com" to encrypted)),
        )

        val result = fetcher.fetch("https://box.iqinu.com", settings)

        assertTrue(result is AppResult.Success)
        assertEquals(encrypted, (result as AppResult.Success).value)
    }

    @Test
    fun `非法链接返回解析错误`() = runTest {
        val fetcher = SubscriptionFetcher(FakeHttp(emptyMap()))

        val result = fetcher.fetch("not a url", settings)

        assertTrue(result is AppResult.Failure)
        assertTrue((result as AppResult.Failure).error is DataError.Parse)
    }

    @Test
    fun `中文域名转 punycode 后再请求`() = runTest {
        val fetcher = SubscriptionFetcher(
            FakeHttp(mapOf("http://www.xn--sss604efuw.cc/" to CONFIG)),
        )

        val result = fetcher.fetch("http://www.饭太硬.cc/", settings)

        assertTrue(result is AppResult.Success)
        assertEquals(CONFIG, (result as AppResult.Success).value)
    }

    @Test
    fun `导航页复制按钮里的接口地址也能识别`() = runTest {
        val html = """<div class="inner copy-btn" data-clipboard-text="http://tv.example.com/tvbox"></div>"""
        val fetcher = SubscriptionFetcher(
            FakeHttp(
                mapOf(
                    "https://nav.example.com/" to html,
                    "http://tv.example.com/tvbox" to CONFIG,
                ),
            ),
        )

        val result = fetcher.fetch("https://nav.example.com/", settings)

        assertTrue(result is AppResult.Success)
        assertEquals(CONFIG, (result as AppResult.Success).value)
    }

    private class FakeHttp(private val pages: Map<String, String>) : HttpEngine {
        override suspend fun getText(
            url: String,
            headers: Map<String, String>,
        ): AppResult<TextResponse> = pages[url]?.let {
            AppResult.Success(TextResponse(body = it, code = 200, finalUrl = url))
        } ?: AppResult.Failure(DataError.Http(404))
    }

    private companion object {
        const val CONFIG = """{"sites":[{"name":"A","type":1,"api":"https://a.example.com/api.php/provide/vod/"}]}"""
    }
}
