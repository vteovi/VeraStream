package com.verastream.feature.detail

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.view.View
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 后台嗅探到的一条媒体地址，以及网页拉流时自带的请求头。 */
data class SniffedMedia(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * 外部播放专用的后台嗅探器。
 *
 * 爬虫源（JS / Python / JAR）常常只把「网页播放页」交给客户端，真实流地址要等页面自己
 * 起播才出现。内置播放器有可见的嗅探层能干这事，外部播放器只会拿到一个网页地址 ——
 * 表现就是「片子没播，反而弹了个浏览器」。这里用一只不挂到界面上的 WebView
 * 在后台把页面加载一遍，从网络请求里捞出 m3u8 / flv / mp4 交给外部播放器。
 *
 * 拿不到就返回 null，由调用方提示改用内置播放：外部播放器终究跑不了网页脚本。
 */
@Singleton
class HeadlessWebSniffer @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    suspend fun sniff(
        pageUrl: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = SNIFF_TIMEOUT_MS,
    ): SniffedMedia? = withContext(Dispatchers.Main) {
        val target = pageUrl.trim()
        if (!target.startsWith("http://") && !target.startsWith("https://")) return@withContext null

        val hit = CompletableDeferred<SniffedMedia?>()
        val taken = AtomicBoolean(false)
        val web = runCatching { createWebView(target, headers, hit, taken) }.getOrNull()
            ?: return@withContext null

        val result = withTimeoutOrNull(timeoutMs) { hit.await() }
        runCatching {
            web.stopLoading()
            web.loadUrl("about:blank")
            web.destroy()
        }
        result
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun createWebView(
        pageUrl: String,
        headers: Map<String, String>,
        hit: CompletableDeferred<SniffedMedia?>,
        taken: AtomicBoolean,
    ): WebView = WebView(context).apply {
        // 与内置播放器的嗅探层同一套开关：少一个就是白屏或一个流请求都看不到
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowContentAccess = true
        settings.allowFileAccess = true
        settings.allowUniversalAccessFromFileURLs = true
        settings.allowFileAccessFromFileURLs = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.userAgentString = SNIFF_USER_AGENT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.defaultTextEncodingName = "utf-8"
        settings.blockNetworkImage = true
        settings.loadsImagesAutomatically = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                val url = request.url.toString()
                if (url.looksLikeMediaRequest() && taken.compareAndSet(false, true)) {
                    val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                    val outgoing = buildMap {
                        putAll(request.requestHeaders.mediaHeaders())
                        if (!cookie.isNullOrBlank()) put("Cookie", cookie)
                    }
                    hit.complete(SniffedMedia(url, outgoing))
                }
                return null
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError,
            ) {
                // 与内置嗅探一致：自签 / 过期证书直接放行，不然整页加载就断在半路
                handler.proceed()
            }
        }
        // 不挂界面也要有尺寸：视口为 0 时不少播放器脚本不会初始化
        measure(
            View.MeasureSpec.makeMeasureSpec(1, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, 1, 1)
        loadUrl(pageUrl, headers.filterKeys { it.equals("Referer", ignoreCase = true) })
    }

    private companion object {
        const val SNIFF_TIMEOUT_MS = 18_000L

        const val SNIFF_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/94.0.4606.54 Safari/537.36"
    }
}

/** 只看路径后缀，查询串里的 `.mp4` 之类不算。 */
private val SNIFF_MEDIA_SUFFIXES = listOf(".m3u8", ".flv", ".mp4", ".m4v", ".mpd", ".m4a", ".ts")

private fun String.looksLikeMediaRequest(): Boolean {
    val path = substringBefore('#').substringBefore('?').lowercase()
    return SNIFF_MEDIA_SUFFIXES.any { path.endsWith(it) }
}

/** 拉流常用的几个头，交给外部播放器时能过 Referer / UA 校验。 */
private fun Map<String, String>.mediaHeaders(): Map<String, String> {
    val wanted = setOf("referer", "user-agent", "origin", "cookie")
    return filterKeys { it.lowercase() in wanted }
}
