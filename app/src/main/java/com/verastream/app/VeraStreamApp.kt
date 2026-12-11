package com.verastream.app

import android.app.Application
import android.widget.Toast
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.verastream.data.source.SourceRepository
import com.verastream.data.source.jar.SourceCrashMarker
import com.verastream.data.source.jar.SpiderCrashGuard
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import timber.log.Timber

@HiltAndroidApp
class VeraStreamApp : Application(), SingletonImageLoader.Factory {

    @Inject
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var sourceRepository: SourceRepository

    @Inject
    lateinit var crashMarker: SourceCrashMarker

    /** 图片专用的客户端：与接口共用连接池和超时，额外补上缓存头。 */
    private val imageClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            // 爬虫源的海报地址可能把 Referer / User-Agent 拼在 URL 后面，先拆出来再请求
            .addInterceptor(PosterHeadersInterceptor())
            .addNetworkInterceptor(PosterCacheInterceptor())
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        // 第三方爬虫线程出错时不要把整个 App 带走
        SpiderCrashGuard.install()
        // 旧版本同步把爬虫源地址补了斜杠，启动后静默修正，避免源能下载 jar 却没有数据
        CoroutineScope(Dispatchers.IO).launch { sourceRepository.repairLegacySourceTypes() }
        // 上次进程是被某个第三方源（多为 Python 爬虫）带走的：先关掉它再进界面，
        // 否则首页加载同一个源会一直闪退
        crashMarker.consume()?.let { crashed ->
            val name = runBlocking(Dispatchers.IO) {
                sourceRepository.disableCrashedSource(crashed.id)?.name
            } ?: crashed.name
            Toast.makeText(
                this,
                "「$name」上次导致启动崩溃，已自动关闭并标记为不可用",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { imageClient }))
            }
            // 海报读内存/磁盘缓存，站点没更新就直接复用，换图超过有效期后自动刷新
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, MEMORY_CACHE_PERCENT)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("poster_cache").toOkioPath())
                    .maxSizeBytes(DISK_CACHE_BYTES)
                    .build()
            }
            // 海报换图并不频繁：磁盘缓存命中就直接显示，不命中再走网络。
            .crossfade(true)
            .build()

    private companion object {
        const val MEMORY_CACHE_PERCENT = 0.25
        const val DISK_CACHE_BYTES = 256L * 1024 * 1024
    }
}
