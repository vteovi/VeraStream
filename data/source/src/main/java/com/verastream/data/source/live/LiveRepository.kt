package com.verastream.data.source.live

import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.LiveChannel
import com.verastream.core.model.LiveGroup
import com.verastream.core.model.LiveSource
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 直播频道列表仓库：把导入订阅时记下的 m3u / txt 地址拉下来解析成分组频道。
 * 列表不大，内存里缓存几分钟，避免每次进直播页都重新下载。
 */
@Singleton
class LiveRepository @Inject constructor(
    private val store: LiveSourceStore,
    private val client: OkHttpClient,
    private val dispatchers: AppDispatchers,
) {

    private var cached: List<LiveGroup> = emptyList()
    private var cachedAt = 0L

    suspend fun load(force: Boolean = false): AppResult<List<LiveGroup>> = withContext(dispatchers.io) {
        if (!force && cached.isNotEmpty() && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
            return@withContext AppResult.Success(cached)
        }
        val sources = store.read()
        if (sources.isEmpty()) {
            return@withContext AppResult.Failure(
                DataError.Parse("还没有直播源，重新导入带直播的订阅后再试"),
            )
        }

        val groups = linkedMapOf<String, MutableList<LiveChannel>>()
        sources.forEach { source ->
            val text = runCatching { fetch(source) }.getOrNull()
            if (text.isNullOrBlank()) return@forEach
            LiveListParser.parse(text).forEach { group ->
                groups.getOrPut(group.name) { mutableListOf() }
                    .addAll(group.channels.map { it.copy(ua = source.ua) })
            }
        }
        val merged = groups.map { (name, channels) ->
            LiveGroup(name = name, channels = channels.distinctBy { it.name })
        }.filter { it.channels.isNotEmpty() }

        if (merged.isEmpty()) {
            AppResult.Failure(DataError.Parse("直播列表加载失败，请检查网络后重试"))
        } else {
            cached = merged
            cachedAt = System.currentTimeMillis()
            AppResult.Success(merged)
        }
    }

    private fun fetch(source: LiveSource): String {
        val request = Request.Builder()
            .url(source.url)
            .apply { source.ua?.takeIf { it.isNotBlank() }?.let { header("User-Agent", it) } }
            .build()
        // 直播列表服务器普遍偏慢，单独给宽松一点的超时
        val client = this.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val CACHE_TTL_MS = 5 * 60 * 1000L
    }
}
