package com.verastream.data.source.js

import android.content.Context
import com.github.tvbox.osc.util.js.JsRuntime
import com.github.tvbox.osc.util.js.JsSpider
import com.github.tvbox.osc.util.js.MD5
import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.data.source.jar.JarPlayback
import com.verastream.data.source.jar.SourceCrashMarker
import com.verastream.data.source.jar.SpiderCrashGuard
import com.verastream.data.source.jar.TvBoxJson
import com.verastream.data.source.maccms.MacCmsPage
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * TVBox 的 JS 爬虫源（`api` 指向 `.js`，多为 drpy）调用入口。
 *
 * 脚本由 [JsSpider] 在 QuickJS 里执行，返回的 JSON 结构与 jar / Python 爬虫完全相同，
 * 因此这里统一按 [TvBoxJson] 解析成 [MacCmsPage]。
 * QuickJS 是进程内原生库，脚本出错可能导致进程级崩溃，所以调用前后同样留崩溃标记。
 */
@Singleton
class JsSourceClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AppDispatchers,
    private val crashMarker: SourceCrashMarker,
) {

    /** 当前设备是否打包了可用的 QuickJS 原生库。 */
    val isSupported: Boolean = JsRuntime.prepare(context)

    private val spiders = ConcurrentHashMap<String, JsSpider>()
    private val initLock = Mutex()

    /**
     * 首页内容。与 jar / Python 爬虫一样：优先 `homeContent`，
     * 列表为空时用 `homeVideoContent` 的推荐位兜底。
     */
    suspend fun homeContent(source: Source): AppResult<MacCmsPage> {
        val primary = pageCall(source) { spider -> spider.homeContent(true) }
        val page = (primary as? AppResult.Success)?.value
        if (page != null && page.vods.isNotEmpty()) return primary

        val fallback = pageCall(source) { spider -> spider.homeVideoContent() }
        val fallbackPage = (fallback as? AppResult.Success)?.value
        if (fallbackPage != null && fallbackPage.vods.isNotEmpty()) {
            return AppResult.Success(fallbackPage.copy(classes = page?.classes ?: fallbackPage.classes))
        }
        return primary
    }

    suspend fun categoryContent(source: Source, typeId: String, page: Int): AppResult<MacCmsPage> =
        pageCall(source) { spider ->
            spider.categoryContent(typeId, page.toString(), true, HashMap())
        }

    suspend fun detailContent(source: Source, vodId: String): AppResult<MacCmsPage> =
        pageCall(source) { spider -> spider.detailContent(listOf(vodId)) }

    suspend fun searchContent(source: Source, keyword: String, page: Int): AppResult<MacCmsPage> =
        pageCall(source) { spider ->
            // 有些脚本只实现两参版本，页码版本返回空时退回
            spider.searchContent(keyword, false, page.toString())
                .takeUnless { it.isBlank() || it == "null" }
                ?: spider.searchContent(keyword, false)
        }

    /** 让脚本把播放页解析成真实播放地址；需要网页嗅探（parse=1）时返回 null。 */
    suspend fun playback(source: Source, flag: String, id: String): AppResult<JarPlayback?> =
        when (val result = call(source) { spider -> spider.playerContent(flag, id, emptyList()) }) {
            is AppResult.Success -> AppResult.Success(TvBoxJson.playback(result.value))
            is AppResult.Failure -> result
        }

    private suspend fun pageCall(
        source: Source,
        block: (JsSpider) -> String?,
    ): AppResult<MacCmsPage> = when (val result = call(source, block)) {
        is AppResult.Failure -> AppResult.Failure(result.error)
        is AppResult.Success -> runCatching { TvBoxJson.parsePage(result.value) }.fold(
            onSuccess = { page ->
                if (page.vods.isEmpty() && page.classes.isEmpty()) {
                    // 带上脚本原始返回值，方便区分「返回 {}」和「返回空/HTML」这两种情况
                    val raw = result.value.take(160).replace("\n", " ")
                    AppResult.Failure(
                        DataError.Empty(withLogs(source, "「${source.name}」没有返回内容（脚本返回：$raw）")),
                    )
                } else {
                    AppResult.Success(page)
                }
            },
            onFailure = {
                AppResult.Failure(
                    DataError.Parse(withLogs(source, "JS 源返回的数据无法解析：${it.message.orEmpty()}")),
                )
            },
        )
    }

    private suspend fun call(
        source: Source,
        block: (JsSpider) -> String?,
    ): AppResult<String> = withContext(dispatchers.io) {
        if (!isSupported) {
            return@withContext AppResult.Failure(DataError.Parse("当前设备不支持 JS 源"))
        }
        // 脚本崩溃是进程级的，Java 层拦不住：执行前先留标记，正常返回再清除，
        // 下次启动如果标记还在，就把这个源关掉，避免一打开 App 就闪退
        crashMarker.begin(source)
        try {
            val spider = when (val result = spiderFor(source)) {
                is AppResult.Failure -> return@withContext AppResult.Failure(result.error)
                is AppResult.Success -> result.value
            }
            val json = try {
                SpiderCrashGuard.enter()
                block(spider)
            } catch (e: CancellationException) {
                evict(spider)
                throw e
            } catch (t: Throwable) {
                // 先把日志拼进提示，再销毁实例（销毁后日志就取不到了）
                val message = withLogs(source, t.message ?: "JS 源执行出错")
                // 脚本把实例搞坏了，下次重新加载
                evict(spider)
                return@withContext AppResult.Failure(DataError.Unknown(message))
            } finally {
                SpiderCrashGuard.exit()
            }
            if (json.isNullOrBlank()) {
                AppResult.Failure(DataError.Empty(withLogs(source, "「${source.name}」没有返回内容")))
            } else {
                AppResult.Success(json)
            }
        } finally {
            crashMarker.end()
        }
    }

    private suspend fun spiderFor(source: Source): AppResult<JsSpider> {
        val api = source.apiUrl.trim()
        if (!api.startsWith("http://") && !api.startsWith("https://")) {
            return AppResult.Failure(DataError.Parse("JS 源地址需要以 http 开头"))
        }
        val ext = source.ext.orEmpty()
        val cacheKey = MD5.encode(api) + "|" + ext
        spiders[cacheKey]?.let { return AppResult.Success(it) }

        return initLock.withLock {
            spiders[cacheKey]?.let { return@withLock AppResult.Success(it) }
            runCatching {
                SpiderCrashGuard.enter()
                try {
                    val spider = JsSpider(context, cacheKey, api)
                    spider.init(ext)
                    spiders[cacheKey] = spider
                    AppResult.Success(spider)
                } finally {
                    SpiderCrashGuard.exit()
                }
            }.getOrElse {
                AppResult.Failure(DataError.Unknown("加载 JS 源失败：${it.message.orEmpty()}"))
            }
        }
    }

    /** 某个实例出错后不再复用，避免坏状态一直传染。 */
    private fun evict(spider: JsSpider) {
        spiders.entries.removeAll { it.value === spider }
        runCatching { spider.destroy() }
    }

    /** 把脚本最近的控制台输出附在错误提示后面，规则本身报错时能直接看到原因。 */
    private fun withLogs(source: Source, message: String): String {
        val cacheKey = MD5.encode(source.apiUrl.trim()) + "|" + source.ext.orEmpty()
        val logs = spiders[cacheKey]?.let { runCatching { it.logsText() }.getOrNull() }.orEmpty().trim()
        if (logs.isBlank()) return message
        val tail = if (logs.length > 600) logs.takeLast(600) else logs
        return "$message\n脚本日志：$tail"
    }
}
