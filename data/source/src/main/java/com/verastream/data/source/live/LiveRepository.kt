package com.verastream.data.source.live

import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.common.originOf
import com.verastream.core.model.DataError
import com.verastream.core.model.LiveChannel
import com.verastream.core.model.LiveGroup
import com.verastream.core.model.LiveLoadResult
import com.verastream.core.model.LiveSource
import com.verastream.core.model.LiveSourceProblem
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 直播频道列表仓库：把导入订阅时记下的 m3u / txt / json 地址拉下来解析成分组频道。
 *
 * 每条直播源单独记录失败原因（[LiveLoadResult.problems]）：
 * 以前这里吞掉所有异常，直播页只剩一句「加载失败」，根本看不出是地址失效、
 * 是本地文件，还是爬虫型直播源压根没支持。
 */
@Singleton
class LiveRepository @Inject constructor(
    private val store: LiveSourceStore,
    private val client: OkHttpClient,
    private val dispatchers: AppDispatchers,
) {

    private var cached: LiveLoadResult? = null
    private var cachedAt = 0L

    suspend fun load(force: Boolean = false): AppResult<LiveLoadResult> = withContext(dispatchers.io) {
        val hit = cached
        if (!force && hit != null && hit.groups.isNotEmpty() &&
            System.currentTimeMillis() - cachedAt < CACHE_TTL_MS
        ) {
            return@withContext AppResult.Success(hit)
        }
        val sources = store.read()
        if (sources.isEmpty()) {
            return@withContext AppResult.Failure(
                DataError.Parse("还没有直播源，重新导入带直播的订阅后再试"),
            )
        }

        val groups = linkedMapOf<String, MutableList<LiveChannel>>()
        val problems = mutableListOf<LiveSourceProblem>()
        sources.forEach { source ->
            val target = listTarget(source)
            if (target == null) {
                problems += LiveSourceProblem(source.name, skipReason(source))
                return@forEach
            }
            val text = runCatching { fetch(target, source.ua) }.getOrElse { error ->
                problems += LiveSourceProblem(source.name, describe(error))
                return@forEach
            }
            val parsed = LiveListParser.parse(text)
            if (parsed.isEmpty()) {
                problems += LiveSourceProblem(source.name, "列表里没有可用的频道")
                return@forEach
            }
            val headers = requestHeaders(source.ua, target)
            parsed.forEach { group ->
                groups.getOrPut(group.name) { mutableListOf() }
                    .addAll(group.channels.map { it.copy(ua = source.ua, headers = headers) })
            }
        }

        val merged = groups.map { (name, channels) ->
            LiveGroup(name = name, channels = channels.distinctBy { it.name })
        }.filter { it.channels.isNotEmpty() }

        val result = LiveLoadResult(groups = merged, problems = problems)
        if (merged.isEmpty()) {
            return@withContext AppResult.Failure(
                DataError.Parse(problemSummary(problems) ?: "直播列表加载失败，请检查网络后重试"),
            )
        }
        cached = result
        cachedAt = System.currentTimeMillis()
        AppResult.Success(result)
    }

    /**
     * 把一条频道列表地址展开成频道。
     *
     * 点播源里的直播（JS / jar 的「直播」源）经常在详情里给的是 txt / m3u 列表地址
     * 而不是媒体流，直接交给播放器只会黑屏，这里先展开成频道再挑一条播。
     */
    suspend fun expandPlaylist(
        url: String,
        ua: String? = null,
        referer: String? = null,
    ): AppResult<List<LiveChannel>> = withContext(dispatchers.io) {
        val raw = url.trim()
        if (raw.isEmpty()) return@withContext AppResult.Failure(DataError.Empty("直播地址为空"))
        if (LivePlaylists.isLocalFile(raw)) {
            return@withContext AppResult.Failure(
                DataError.Empty("这是手机本地文件里的直播列表（clan://），App 读不到"),
            )
        }
        val target = LivePlaylists.resolve(raw) ?: raw
        val text = runCatching { fetch(target, ua) }.getOrElse { error ->
            return@withContext AppResult.Failure(DataError.Network(describe(error)))
        }
        val headers = requestHeaders(ua, referer ?: target)
        val channels = LiveListParser.parse(text)
            .flatMap { it.channels }
            .map { it.copy(ua = ua, headers = headers) }
            .distinctBy { it.name }
        if (channels.isEmpty()) {
            AppResult.Failure(DataError.Empty("直播列表里没有可用的频道"))
        } else {
            AppResult.Success(channels)
        }
    }

    /** 这条直播源能当列表源用时的真实地址；爬虫型 / 本地文件返回 null。 */
    private fun listTarget(source: LiveSource): String? {
        val raw = source.url.trim()
        if (raw.isEmpty()) return null
        if (LivePlaylists.isLocalFile(raw)) return null
        return LivePlaylists.resolve(raw) ?: raw.takeUnless { it.startsWith("proxy://", true) }
    }

    private fun skipReason(source: LiveSource): String {
        val raw = source.url.trim()
        return when {
            raw.isEmpty() && !source.api.isNullOrBlank() ->
                "爬虫型直播源（type=${source.type}，${source.api}），当前版本只支持列表型直播源"

            raw.isEmpty() -> "配置里没有给出直播列表地址"
            LivePlaylists.isLocalFile(raw) -> "手机本地文件里的直播列表（${raw.substringBefore("/")}…），App 读不到"
            else -> "proxy:// 地址里解不出真实列表地址"
        }
    }

    /** 失败源的摘要，直接给用户看：谁失败了、为什么。 */
    private fun problemSummary(problems: List<LiveSourceProblem>): String? {
        if (problems.isEmpty()) return null
        val detail = problems.take(MAX_PROBLEM_LINES).joinToString("；") { "${it.name}：${it.reason}" }
        val more = if (problems.size > MAX_PROBLEM_LINES) "（共 ${problems.size} 个源失败）" else ""
        return "直播列表加载失败：$detail$more"
    }

    private fun requestHeaders(ua: String?, origin: String?): Map<String, String> = buildMap {
        ua?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
        originOf(origin.orEmpty())?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
    }

    private fun describe(error: Throwable): String = when (error) {
        is UnknownHostException -> "域名解析失败"
        is SocketTimeoutException -> "连接超时"
        else -> error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
    }

    private fun fetch(url: String, ua: String?): String {
        val request = Request.Builder()
            .url(url)
            .apply { ua?.takeIf { it.isNotBlank() }?.let { header("User-Agent", it) } }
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
        const val MAX_PROBLEM_LINES = 3
    }
}
