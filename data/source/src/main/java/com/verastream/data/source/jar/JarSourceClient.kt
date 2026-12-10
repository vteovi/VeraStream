package com.verastream.data.source.jar

import android.content.Context
import com.github.catvod.Init
import com.github.catvod.crawler.Spider
import com.github.catvod.utils.Util
import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.data.source.maccms.MacCmsPage
import dalvik.system.DexClassLoader
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 爬虫解析出的播放地址，连同它要求带的请求头。 */
data class JarPlayback(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * TVBox 的 Java 爬虫源（`type: 3`，`api` 形如 `csp_Xxx`）调用入口。
 *
 * 流程与 FongMi TV 的 JarLoader 一致：下载 jar 到缓存目录，用 [DexClassLoader]
 * 加载后反射 `com.github.catvod.spider.Init.init(Context)`，
 * 再实例化 `com.github.catvod.spider.Xxx` 并调用 `init(context, ext)`。
 * 爬虫本身依赖的 `com.github.catvod.*` 工具类由 `:thirdparty:catvod` 提供。
 */
@Singleton
class JarSourceClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloads: JarDownloadManager,
    private val dispatchers: AppDispatchers,
) {

    private val loaders = ConcurrentHashMap<String, DexClassLoader>()
    private val spiders = ConcurrentHashMap<String, Spider>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    init {
        // 爬虫里的 Path / Prefers 等都通过 Init 取 Context
        runCatching { Init.set(context.applicationContext) }
    }

    suspend fun homeContent(source: Source): AppResult<MacCmsPage> =
        pageCall(source) { spider -> spider.homeContent(true) }

    suspend fun categoryContent(source: Source, typeId: String, page: Int): AppResult<MacCmsPage> =
        pageCall(source) { spider ->
            spider.categoryContent(typeId, page.toString(), true, HashMap())
        }

    suspend fun detailContent(source: Source, vodId: String): AppResult<MacCmsPage> =
        pageCall(source) { spider -> spider.detailContent(listOf(vodId)) }

    suspend fun searchContent(source: Source, keyword: String, page: Int): AppResult<MacCmsPage> =
        pageCall(source) { spider ->
            // 多数爬虫只实现带页码的三参版本，个别老爬虫只有两参版本
            spider.searchContent(keyword, false, page.toString())
                .ifBlank { spider.searchContent(keyword, false) }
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
            onFailure = { AppResult.Failure(DataError.Parse("爬虫返回的数据无法解析：${it.message.orEmpty()}")) },
        )
    }

    private suspend fun call(
        source: Source,
        block: (Spider) -> String?,
    ): AppResult<String> = withContext(dispatchers.io) {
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
            // 爬虫把实例搞坏了，下次重新 new 一个
            evict(spider)
            return@withContext AppResult.Failure(DataError.Unknown(t.message ?: "爬虫执行出错"))
        } finally {
            SpiderCrashGuard.exit()
        }
        if (json.isNullOrBlank()) {
            AppResult.Failure(DataError.Empty("「${source.name}」没有返回内容"))
        } else {
            AppResult.Success(json)
        }
    }

    private suspend fun spiderFor(source: Source): AppResult<Spider> {
        val api = source.apiUrl.trim()
        if (!api.startsWith("csp_")) {
            return AppResult.Failure(DataError.Parse("不支持的爬虫接口：$api"))
        }
        val cacheKey = jarKey(source) + api + source.ext.orEmpty()
        spiders[cacheKey]?.let { return AppResult.Success(it) }

        val loader = when (val result = loaderFor(source)) {
            is AppResult.Failure -> return AppResult.Failure(result.error)
            is AppResult.Success -> result.value
        }
        return runCatching {
            val clazz = loader.loadClass("com.github.catvod.spider." + api.removePrefix("csp_"))
            val spider = clazz.getDeclaredConstructor().newInstance() as? Spider
                ?: return AppResult.Failure(DataError.Parse("$api 不是 TVBox 爬虫类"))
            SpiderCrashGuard.enter()
            try {
                spider.init(context, source.ext.orEmpty())
            } finally {
                SpiderCrashGuard.exit()
            }
            spiders[cacheKey] = spider
            AppResult.Success(spider)
        }.getOrElse { AppResult.Failure(DataError.Unknown("加载爬虫失败：${it.message.orEmpty()}")) }
    }

    /** 某个爬虫实例出错后不再复用，避免坏状态一直传染。 */
    private fun evict(spider: Spider) {
        spiders.entries.removeAll { it.value === spider }
    }

    private suspend fun loaderFor(source: Source): AppResult<DexClassLoader> {
        val file = when (val result = downloads.ensure(source.jarUrl.orEmpty(), source.name)) {
            is AppResult.Failure -> return AppResult.Failure(result.error)
            is AppResult.Success -> result.value
        }
        // jar 被替换后大小或时间会变，旧 DexClassLoader 不再复用
        val key = Util.md5(source.jarUrl.orEmpty()) + ":" + file.length() + ":" + file.lastModified()
        loaders[key]?.let { return AppResult.Success(it) }
        val mutex = locks.getOrPut(key) { Mutex() }
        return mutex.withLock {
            loaders[key]?.let { return@withLock AppResult.Success(it) }
            runCatching {
                val dexDir = File(context.cacheDir, "jar-dex").apply { if (!exists()) mkdirs() }
                val loader = DexClassLoader(file.absolutePath, dexDir.absolutePath, null, context.classLoader)
                // jar 里的 Init 负责把 Context 交给爬虫内部工具类，失败不影响调用
                runCatching {
                    loader.loadClass("com.github.catvod.spider.Init")
                        .getMethod("init", Context::class.java)
                        .invoke(null, context)
                }
                loaders[key] = loader
                AppResult.Success(loader)
            }.getOrElse { AppResult.Failure(DataError.Unknown("加载 jar 失败：${it.message.orEmpty()}")) }
        }
    }

    private fun jarKey(source: Source): String = Util.md5(source.jarUrl.orEmpty())
}
