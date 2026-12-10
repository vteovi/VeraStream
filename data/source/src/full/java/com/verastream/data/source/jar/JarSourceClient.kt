package com.verastream.data.source.jar

import android.content.Context
import android.os.Build
import com.github.catvod.Init
import com.github.catvod.crawler.JarResourceClassLoader
import com.github.catvod.crawler.Spider
import com.github.catvod.utils.Util
import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.data.source.maccms.MacCmsPage
import dalvik.system.BaseDexClassLoader
import dalvik.system.DexClassLoader
import dalvik.system.InMemoryDexClassLoader
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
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
    private val downloads: JarDownloadManager,
    private val dispatchers: AppDispatchers,
    private val crashMarker: SourceCrashMarker,
) {

    /** 完整版打包了爬虫运行时，可以加载 jar 爬虫源。 */
    val isSupported: Boolean = true

    private val loaders = ConcurrentHashMap<String, BaseDexClassLoader>()
    private val spiders = ConcurrentHashMap<String, Spider>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    init {
        // 爬虫里的 Path / Prefers 等都通过 Init 取 Context
        runCatching { Init.set(context.applicationContext) }
    }

    /**
     * 首页内容。很多爬虫把推荐位放在 [homeVideoContent] 里，`homeContent` 只返回分类，
     * 只调前者会表现为「这个源点开什么都没有」，这里做一次兜底。
     */
    suspend fun homeContent(source: Source): AppResult<MacCmsPage> {
        val primary = pageCall(source) { spider -> spider.homeContent(true) }
        val page = (primary as? AppResult.Success)?.value
        if (page != null && page.vods.isNotEmpty()) return primary

        val fallback = pageCall(source) { spider -> spider.homeVideoContent() }
        val fallbackPage = (fallback as? AppResult.Success)?.value
        if (fallbackPage != null && fallbackPage.vods.isNotEmpty()) {
            // 分类仍以 homeContent 为准，推荐位只补列表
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
        // 爬虫脚本可能把进程带走（native 崩溃），执行前留标记，正常返回再清除；
        // 下次启动发现标记还在就把这个源关掉，避免启动即闪退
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
        } finally {
            crashMarker.end()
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

    private suspend fun loaderFor(source: Source): AppResult<BaseDexClassLoader> {
        val file = when (val result = downloads.ensure(source.jarUrl.orEmpty(), source.name)) {
            is AppResult.Failure -> return AppResult.Failure(result.error)
            is AppResult.Success -> result.value
        }
        // jar 被替换后大小或时间会变，旧类加载器不再复用
        val key = Util.md5(source.jarUrl.orEmpty()) + ":" + file.length() + ":" + file.lastModified()
        loaders[key]?.let { return AppResult.Success(it) }
        val mutex = locks.getOrPut(key) { Mutex() }
        return mutex.withLock {
            loaders[key]?.let { return@withLock AppResult.Success(it) }
            runCatching {
                val dexDir = File(context.cacheDir, "jar-dex").apply { if (!exists()) mkdirs() }
                val loader = createClassLoader(file, dexDir)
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

    /**
     * 与 TVBoxOS-Mobile 的 JarLoader.createClassLoader 同一套策略。
     *
     * Android 14（API 34）起系统禁止 DexClassLoader 加载可写目录里的 dex，
     * 只能把 classes*.dex 读进内存交给 [InMemoryDexClassLoader]；
     * 而它从内存加载时找不到 jar 内资源（爬虫会 `getResourceAsStream("assets/xxx.so")` 取自带 native 库），
     * 所以把能从 jar 里读资源的 [JarResourceClassLoader] 挂成它的 parent。
     *
     * 14 以下沿用 DexClassLoader（它本身就能读 jar 内资源），jar 设成只读。
     */
    private fun createClassLoader(jar: File, optDir: File): BaseDexClassLoader {
        if (Build.VERSION.SDK_INT >= SDK_ANDROID_14) {
            try {
                val buffers = readDexBuffers(jar)
                if (buffers != null && buffers.isNotEmpty()) {
                    val parent = JarResourceClassLoader(jar, context.classLoader)
                    return InMemoryDexClassLoader(buffers, parent)
                }
            } catch (t: Throwable) {
                t.printStackTrace()
            }
        }
        runCatching { jar.setReadOnly() }
        return DexClassLoader(jar.absolutePath, optDir.absolutePath, null, context.classLoader)
    }

    /**
     * 读出 jar/zip（或裸 dex）里的所有 classes*.dex。
     *
     * 内存是这条路的硬约束：dex 只能整份放进直接内存，所以裸 dex 用文件只读映射（零拷贝），
     * zip 里的条目按 entry 大小一次 allocateDirect 再边读边写，峰值只留一份，避免 OOM。
     */
    private fun readDexBuffers(jar: File): Array<ByteBuffer>? {
        val head = ByteArray(4)
        FileInputStream(jar).use { it.read(head) }
        if (head.size == 4 && head[0] == 'd'.code.toByte() && head[1] == 'e'.code.toByte() &&
            head[2] == 'x'.code.toByte() && head[3] == '\n'.code.toByte()
        ) {
            return arrayOf(mapReadOnly(jar))
        }
        ZipFile(jar).use { zip ->
            val names = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.endsWith(".dex") && !it.name.contains('/') }
                .map { it.name }
                .sorted()
                .toList()
            if (names.isEmpty()) return null
            return Array(names.size) { index ->
                val entry = zip.getEntry(names[index]) ?: error("dex entry missing: ${names[index]}")
                readEntryToDirect(zip.getInputStream(entry), entry.size)
            }
        }
    }

    /** 裸 dex：文件映射成只读 ByteBuffer，零拷贝。 */
    private fun mapReadOnly(file: File): ByteBuffer = FileInputStream(file).use { input ->
        val channel: FileChannel = input.channel
        channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
    }

    /** 按 entry 的 uncompressed size 一次分配直接内存，边读边写；size 未知时退回整块读。 */
    private fun readEntryToDirect(input: InputStream, size: Long): ByteBuffer {
        if (size <= 0L || size > Int.MAX_VALUE) {
            val bytes = input.use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(bytes.size)
            buffer.put(bytes)
            buffer.flip()
            return buffer
        }
        val buffer = ByteBuffer.allocateDirect(size.toInt())
        val chunk = ByteArray(64 * 1024)
        input.use { ins ->
            var total = 0L
            while (total < size) {
                var len = ins.read(chunk)
                if (len <= 0) break
                if (total + len > size) len = (size - total).toInt()
                buffer.put(chunk, 0, len)
                total += len
            }
        }
        buffer.flip()
        return buffer
    }

    private fun jarKey(source: Source): String = Util.md5(source.jarUrl.orEmpty())

    private companion object {
        /** Android 14(API 34) 起系统禁止 DexClassLoader 加载可写目录里的 dex。 */
        const val SDK_ANDROID_14 = 34
    }
}
