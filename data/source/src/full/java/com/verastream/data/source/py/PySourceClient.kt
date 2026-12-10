package com.verastream.data.source.py

import android.content.Context
import com.github.catvod.utils.Util
import com.verastream.chaquo.Loader
import com.verastream.chaquo.Spider
import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.core.network.HttpEngine
import com.verastream.data.source.jar.JarPlayback
import com.verastream.data.source.jar.SourceCrashMarker
import com.verastream.data.source.jar.SpiderCrashGuard
import com.verastream.data.source.jar.TvBoxJson
import com.verastream.data.source.maccms.MacCmsPage
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * TVBox 的 Python 爬虫源（`api` 指向 `.py`）调用入口。
 *
 * 流程与 FongMi TV 的 PyLoader 一致：把 `.py` 下载到 `filesDir/py` 缓存，
 * 交给 `:thirdparty:chaquo` 里的 Python 运行时加载，再把返回的 JSON
 * 按 TVBox 的结构（与 jar 爬虫完全相同）解析成 [MacCmsPage]。
 *
 * Python 只是脚本宿主，用到的 requests / lxml 等库由 Chaquopy 打包在 APK 里。
 */
@Singleton
class PySourceClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: HttpEngine,
    private val dispatchers: AppDispatchers,
    private val crashMarker: SourceCrashMarker,
) {

    /** 完整版打包了 Python 运行时，可以加载 `.py` 爬虫源。 */
    val isSupported: Boolean = true

    private val loader = Loader()
    private val spiders = ConcurrentHashMap<String, Spider>()
    private val initLock = Mutex()

    /**
     * 首页内容。与 jar 爬虫一样：优先 `homeContent`，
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
            // 多数 Python 源只实现两参的 searchContent，三参版本返回 null 时退回
            spider.searchContent(keyword, false, page.toString())
                .takeUnless { it.isBlank() || it == "null" }
                ?: spider.searchContent(keyword, false)
        }

    /** 让爬虫把播放页解析成真实播放地址；需要网页解析（parse=1）时返回 null。 */
    suspend fun playback(source: Source, flag: String, id: String): AppResult<JarPlayback?> =
        when (val result = call(source) { spider -> spider.playerContent(flag, id, emptyList()) }) {
            is AppResult.Success -> AppResult.Success(TvBoxJson.playback(result.value))
            is AppResult.Failure -> result
        }

    private suspend fun pageCall(
        source: Source,
        block: (Spider) -> String?,
    ): AppResult<MacCmsPage> = when (val result = call(source, block)) {
        is AppResult.Failure -> AppResult.Failure(result.error)
        is AppResult.Success -> runCatching { TvBoxJson.parsePage(result.value) }.fold(
            onSuccess = { page ->
                if (page.vods.isEmpty() && page.classes.isEmpty()) {
                    AppResult.Failure(DataError.Empty("「${source.name}」没有返回内容"))
                } else {
                    AppResult.Success(page)
                }
            },
            onFailure = { AppResult.Failure(DataError.Parse("Python 源返回的数据无法解析：${it.message.orEmpty()}")) },
        )
    }

    private suspend fun call(
        source: Source,
        block: (Spider) -> String?,
    ): AppResult<String> = withContext(dispatchers.io) {
        // Python 脚本崩溃是进程级的，Java 层拦不住：执行前先留标记，正常返回再清除，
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
                // 脚本把实例搞坏了，下次重新加载
                evict(spider)
                return@withContext AppResult.Failure(DataError.Unknown(t.message ?: "Python 源执行出错"))
            } finally {
                SpiderCrashGuard.exit()
            }
            if (json.isNullOrBlank()) {
                AppResult.Failure(DataError.Empty("「${source.name}」没有返回内容"))
            } else {
                AppResult.Success(json)
            }
        } finally {
            crashMarker.end()
        }
    }

    private suspend fun spiderFor(source: Source): AppResult<Spider> {
        val file = when (val result = ensureScript(source)) {
            is AppResult.Failure -> return AppResult.Failure(result.error)
            is AppResult.Success -> result.value
        }
        // 脚本更新后大小或时间会变，旧实例不再复用；模块名同时用它，避免旧代码残留
        val key = MODULE_PREFIX + Util.md5(source.apiUrl.trim()) + "_" + file.length() + "_" + file.lastModified()
        val cacheKey = key + "|" + source.ext.orEmpty()
        spiders[cacheKey]?.let { return AppResult.Success(it) }

        return initLock.withLock {
            spiders[cacheKey]?.let { return@withLock AppResult.Success(it) }
            runCatching {
                SpiderCrashGuard.enter()
                try {
                    val spider = loader.spider(context, key, file.absolutePath)
                    spider.init(context, source.ext.orEmpty())
                    spiders[cacheKey] = spider
                    AppResult.Success(spider)
                } finally {
                    SpiderCrashGuard.exit()
                }
            }.getOrElse { AppResult.Failure(DataError.Unknown("加载 Python 源失败：${it.message.orEmpty()}")) }
        }
    }

    /** 某个实例出错后不再复用，避免坏状态一直传染。 */
    private fun evict(spider: Spider) {
        spiders.entries.removeAll { it.value === spider }
    }

    /**
     * 确保 `.py` 已经下载到本地。与爬虫 jar 一样按地址缓存，
     * 脚本本身很小，首次加载后进程重启也能直接复用。
     */
    private suspend fun ensureScript(source: Source): AppResult<File> = withContext(dispatchers.io) {
        val api = source.apiUrl.trim()
        if (!api.startsWith("http://") && !api.startsWith("https://")) {
            return@withContext AppResult.Failure(DataError.Parse("Python 源地址需要以 http 开头"))
        }
        val file = File(dir(), Util.md5(api) + ".py")
        if (file.exists() && file.length() > 0L) return@withContext AppResult.Success(file)

        when (val result = http.getText(api)) {
            is AppResult.Failure -> result
            is AppResult.Success -> {
                val body = result.value.body
                if (body.isBlank()) {
                    return@withContext AppResult.Failure(DataError.Empty("Python 源内容为空"))
                }
                runCatching {
                    val temp = File(file.parentFile, file.name + ".part")
                    temp.writeText(body)
                    if (file.exists()) file.delete()
                    if (!temp.renameTo(file)) {
                        temp.copyTo(file, overwrite = true)
                        temp.delete()
                    }
                }.getOrElse {
                    return@withContext AppResult.Failure(
                        DataError.Unknown("保存 Python 源失败：${it.message.orEmpty()}"),
                    )
                }
                AppResult.Success(file)
            }
        }
    }

    private fun dir(): File = File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    private companion object {
        const val DIR_NAME = "py"

        /** Python 模块名只能是标识符，统一加前缀避免以数字开头。 */
        const val MODULE_PREFIX = "vs_"
    }
}
