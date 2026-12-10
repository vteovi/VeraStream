package com.verastream.data.source.jar

import android.content.Context
import com.github.catvod.Init
import com.github.catvod.crawler.Spider
import com.github.catvod.net.OkHttp
import com.github.catvod.utils.Path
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    suspend fun playbackUrl(source: Source, flag: String, id: String): AppResult<String?> =
        when (val result = call(source) { spider -> spider.playerContent(flag, id, emptyList()) }) {
            is AppResult.Success -> AppResult.Success(TvBoxJson.playUrl(result.value))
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
        val json = runCatching { block(spider) }
            .getOrElse { return@withContext AppResult.Failure(DataError.Unknown(it.message ?: "爬虫执行出错")) }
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
            spider.init(context, source.ext.orEmpty())
            spiders[cacheKey] = spider
            AppResult.Success(spider)
        }.getOrElse { AppResult.Failure(DataError.Unknown("加载爬虫失败：${it.message.orEmpty()}")) }
    }

    private suspend fun loaderFor(source: Source): AppResult<DexClassLoader> {
        val key = jarKey(source)
        loaders[key]?.let { return AppResult.Success(it) }
        val mutex = locks.getOrPut(key) { Mutex() }
        return mutex.withLock {
            loaders[key]?.let { return@withLock AppResult.Success(it) }
            val file = when (val result = ensureJar(source)) {
                is AppResult.Failure -> return@withLock AppResult.Failure(result.error)
                is AppResult.Success -> result.value
            }
            runCatching {
                val loader = DexClassLoader(
                    file.absolutePath,
                    Path.jar().absolutePath,
                    null,
                    context.classLoader,
                )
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

    /** 下载或复用缓存的 jar；jar 地址可能带 `;md5;xxx` 校验段。 */
    private fun ensureJar(source: Source): AppResult<File> {
        val raw = source.jarUrl.orEmpty().trim()
        val url = raw.substringBefore(";md5;").trim()
        if (url.isBlank()) return AppResult.Failure(DataError.Parse("该源没有配置 jar 地址"))
        val md5 = raw.substringAfter(";md5;", "").trim()
        val file = Path.jar(url)

        if (file.exists() && file.length() > 0) {
            val intact = md5.isBlank() || Util.md5(file).equals(md5, ignoreCase = true)
            if (intact) return AppResult.Success(file)
        }
        if (!url.startsWith("http")) {
            val local = Path.local(url)
            return if (local.exists()) {
                AppResult.Success(local)
            } else {
                AppResult.Failure(DataError.Parse("找不到 jar 文件：$url"))
            }
        }

        val downloaded = runCatching {
            OkHttp.newCall(url).execute().use { response ->
                val body = response.body ?: return@use false
                if (!response.isSuccessful) return@use false
                Path.write(file, body.bytes())
                true
            }
        }.getOrDefault(false)

        return when {
            downloaded && file.length() > 0 -> AppResult.Success(file)
            file.exists() && file.length() > 0 -> AppResult.Success(file)
            else -> AppResult.Failure(DataError.Network("下载 jar 失败：$url"))
        }
    }

    private fun jarKey(source: Source): String = Util.md5(source.jarUrl.orEmpty())
}
