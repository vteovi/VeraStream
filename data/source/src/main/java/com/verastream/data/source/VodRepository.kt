package com.verastream.data.source

import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.common.originOf
import com.verastream.core.database.dao.CategoryDao
import com.verastream.core.database.dao.SourceDao
import com.verastream.core.database.entity.SourceEntity
import com.verastream.core.database.toEntity
import com.verastream.core.database.toModel
import com.verastream.core.datastore.AppSettings
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.Category
import com.verastream.core.model.DataError
import com.verastream.core.model.Episode
import com.verastream.core.model.PlayLine
import com.verastream.core.model.PlaybackTarget
import com.verastream.core.model.SearchGroup
import com.verastream.core.model.Source
import com.verastream.core.model.SourceType
import com.verastream.core.model.VodDetail
import com.verastream.core.model.VodPage
import com.verastream.core.model.VodSummary
import com.verastream.core.network.HttpEngine
import com.verastream.data.source.jar.JarPlayback
import com.verastream.data.source.jar.JarSourceClient
import com.verastream.data.source.js.JsSourceClient
import com.verastream.data.source.live.LivePlaylists
import com.verastream.data.source.live.LiveRepository
import com.verastream.data.source.maccms.MacCmsClient
import com.verastream.data.source.maccms.MacCmsPage
import com.verastream.data.source.maccms.MacCmsPlayUrlParser
import com.verastream.data.source.maccms.MacCmsUrl
import com.verastream.data.source.maccms.MacCmsVod
import com.verastream.data.source.maccms.PlayPageResolver
import com.verastream.data.source.maccms.cleanDescription
import com.verastream.data.source.maccms.toSummary
import com.verastream.data.source.maccms.toVodPage
import com.verastream.data.source.parse.ParseApiStore
import com.verastream.data.source.py.PySourceClient
import java.net.URI
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 播放目标解析结果，供播放器直接使用。 */
data class ResolvedPlayback(
    val detail: VodDetail,
    val lineIndex: Int,
    val episodeIndex: Int,
    /** 不为空表示该分集只能给到网页地址，真实流地址交给播放器用 WebView 嗅探。 */
    val sniffUrl: String? = null,
    /** 嗅探网页时要带的请求头（Referer / User-Agent）。 */
    val sniffHeaders: Map<String, String> = emptyMap(),
) {
    val line: PlayLine? get() = detail.lines.getOrNull(lineIndex)
    val episode: Episode? get() = line?.episodes?.getOrNull(episodeIndex)
}

/** 播放页解析结果：详情，以及需要嗅探时的网页地址与请求头。 */
private data class PlayPage(
    val detail: VodDetail,
    val sniffUrl: String? = null,
    val sniffHeaders: Map<String, String> = emptyMap(),
)

/** 首页聚合、分类浏览、聚合搜索、详情。 */
@Singleton
class VodRepository @Inject constructor(
    private val sourceDao: SourceDao,
    private val categoryDao: CategoryDao,
    private val client: MacCmsClient,
    private val jarClient: JarSourceClient,
    private val pyClient: PySourceClient,
    private val jsClient: JsSourceClient,
    private val http: HttpEngine,
    private val sourceRepository: SourceRepository,
    private val settingsRepository: SettingsRepository,
    private val feedCache: HomeFeedCache,
    private val browseCache: BrowseCache,
    private val detailCache: DetailCache,
    private val parseApiStore: ParseApiStore,
    private val liveRepository: LiveRepository,
    private val dispatchers: AppDispatchers,
) {

    /**
     * 列表里最近显示过的海报（key = `源id|影片id`）。
     * 有些爬虫源的详情接口会在 `vod_pic` 里返回广告图，详情页海报优先沿用列表这张，
     * 保证点进去前后是同一张图。只放内存里、限制条数，重启后自然失效。
     */
    private val listPosters: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > MAX_REMEMBERED_POSTERS
        },
    )

    /** 记下列表里每张海报，供详情页兜底使用。 */
    private fun rememberListPosters(source: Source, vods: List<MacCmsVod>) {
        vods.forEach { vod ->
            val pic = vod.pic?.takeIf { it.isNotBlank() } ?: return@forEach
            listPosters["${source.id}|${vod.vodId}"] = pic
        }
    }

    /** 详情页海报：爬虫源优先用列表里那张，避免详情接口返回广告图。 */
    private fun preferredPoster(source: Source, summary: VodSummary): VodSummary {
        if (source.type == SourceType.CMS) return summary
        val listPic = listPosters["${source.id}|${summary.vodId}"]?.takeIf { it.isNotBlank() }
            ?: return summary
        return if (listPic == summary.pic) summary else summary.copy(pic = listPic)
    }

    /**
     * 爬虫 / 规则源（js 规则源尤其常见）返回的海报常是相对路径或省了协议头，
     * 直接交给图片库是加载不出来的，这里按站点地址补全成完整 URL。
     */
    private fun fixedPoster(source: Source, pic: String?): String? {
        val raw = pic?.trim().orEmpty()
        if (raw.isEmpty()) return pic
        if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("data:")) {
            return raw
        }
        val base = siteOrigin(source) ?: return raw
        return when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> base + raw
            else -> "$base/$raw"
        }
    }

    /** 站点根地址：爬虫源优先看 ext（通常就是站点地址），否则退回接口地址。 */
    private fun siteOrigin(source: Source): String? {
        val url = source.ext?.takeIf { it.startsWith("http") } ?: source.apiUrl
        if (!url.startsWith("http")) return null
        return runCatching {
            val uri = URI(url)
            buildString {
                append(uri.scheme).append("://").append(uri.host)
                if (uri.port > 0) append(':').append(uri.port)
            }
        }.getOrNull()
    }

    /** 把一页影片的海报地址都补全。 */
    private fun fixVodPics(source: Source, vods: List<MacCmsVod>): List<MacCmsVod> =
        vods.map { vod ->
            val fixed = fixedPoster(source, vod.pic)
            if (fixed == vod.pic) vod else vod.copy(pic = fixed)
        }

    /**
     * 首页渐进式加载：先发出占位行，每个源拉完立刻推一次，
     * 不必等所有源返回，慢源不会拖住首屏海报的显示。
     */
    fun homeFeedFlow(limitPerSource: Int = 12): Flow<List<SourceFeed>> = channelFlow {
        val sources = withContext(dispatchers.io) { sourceDao.getUsable() }
        if (sources.isEmpty()) {
            send(emptyList())
            return@channelFlow
        }
        val settings = settingsRepository.current()
        val slots = arrayOfNulls<SourceFeed>(sources.size)
        // 上次拉到的内容先顶上：冷启动也能立刻铺出海报，再等网络结果逐个覆盖
        val cached = feedCache.read()
        sources.forEachIndexed { index, entity ->
            val items = cached[entity.id]
            if (!items.isNullOrEmpty()) {
                slots[index] = SourceFeed(source = entity.toModel(), items = items)
            }
        }

        fun snapshot(): List<SourceFeed> = sources.mapIndexed { index, entity ->
            slots[index] ?: SourceFeed(source = entity.toModel())
        }

        send(snapshot())

        val results = Channel<Pair<Int, SourceFeed>>(Channel.UNLIMITED)
        coroutineScope {
            sources.forEachIndexed { index, entity ->
                launch(dispatchers.io) {
                    results.send(index to loadFeedRow(entity.toModel(), settings, limitPerSource))
                }
            }
            repeat(sources.size) {
                val (index, row) = results.receive()
                // 刷新失败但上次有内容时继续显示旧内容，不要把整行换成错误框
                slots[index] = if (row.items.isEmpty() && row.error != null) {
                    slots[index]?.takeIf { it.items.isNotEmpty() } ?: row
                } else {
                    row
                }
                persistCache(sources, slots)
                send(snapshot())
            }
            results.close()
        }
    }

    /** 把当前各行成功拿到的列表写回缓存，供下次冷启动先显示。 */
    private suspend fun persistCache(sources: List<SourceEntity>, slots: Array<SourceFeed?>) {
        val rows = buildMap {
            slots.forEachIndexed { index, feed ->
                if (feed != null && feed.items.isNotEmpty()) put(sources[index].id, feed.items)
            }
        }
        feedCache.write(rows)
    }

    /** 单独拉取某个源的一行，用于首页某一行失败后的重试，不影响其他源。 */
    suspend fun feedFor(sourceId: Long, limitPerSource: Int = 12): SourceFeed? =
        withContext(dispatchers.io) {
            val entity = sourceDao.getById(sourceId) ?: return@withContext null
            val row = loadFeedRow(entity.toModel(), settingsRepository.current(), limitPerSource)
            if (row.items.isNotEmpty()) {
                feedCache.write(feedCache.read() + (sourceId to row.items))
            }
            row
        }

    private suspend fun loadFeedRow(
        source: Source,
        settings: AppSettings,
        limitPerSource: Int,
    ): SourceFeed {
        val startedAt = System.currentTimeMillis()
        return when (val result = fetchListPage(source, settings, typeId = null, page = 1)) {
            is AppResult.Success -> {
                sourceRepository.recordOutcome(source, true, System.currentTimeMillis() - startedAt)
                val vods = fixVodPics(source, result.value.vods)
                rememberListPosters(source, vods)
                SourceFeed(
                    source = source,
                    items = vods.distinctBy { it.vodId }
                        .take(limitPerSource)
                        .map { it.toSummary(source) },
                )
            }

            is AppResult.Failure -> {
                sourceRepository.recordOutcome(source, false)
                SourceFeed(source = source, error = result.error)
            }
        }
    }

    /** 分类树，带 24 小时缓存；网络失败时回退到旧缓存。 */
    /** 只读本地库里的分类，不发请求：进入分类页时先用它铺标签栏。 */
    suspend fun cachedCategories(sourceId: Long): List<Category> = withContext(dispatchers.io) {
        categoryDao.getBySource(sourceId).map { it.toModel() }
    }

    /** 只读分类页第一页的本地缓存，不发请求。 */
    suspend fun cachedBrowsePage(sourceId: Long, typeId: String?): CachedBrowsePage? =
        browseCache.read(sourceId, typeId)

    suspend fun categories(sourceId: Long, forceRefresh: Boolean = false): AppResult<List<Category>> =
        withContext(dispatchers.io) {
            val cached = categoryDao.getBySource(sourceId)
            val cachedAt = categoryDao.latestCachedAt(sourceId) ?: 0L
            val isFresh = System.currentTimeMillis() - cachedAt < CATEGORY_TTL_MS
            if (!forceRefresh && cached.isNotEmpty() && isFresh) {
                return@withContext AppResult.Success(cached.map { it.toModel() })
            }

            val source = sourceDao.getById(sourceId)?.toModel()
                ?: return@withContext AppResult.Failure(DataError.Unknown("源不存在"))
            val result = fetchCategories(source, settingsRepository.current())
            when (result) {
                is AppResult.Success -> {
                    val now = System.currentTimeMillis()
                    // 有的爬虫会返回重复的分类 id，界面标签与分页器用 id 当 key，重复会直接崩
                    val entities = result.value.classes
                        .filter { it.typeId.isNotBlank() }
                        .distinctBy { it.typeId }
                        .mapIndexed { index, item ->
                            Category(
                                sourceId = sourceId,
                                typeId = item.typeId,
                                name = item.name,
                                parentId = item.parentId,
                                sortOrder = index,
                            ).toEntity(now)
                        }
                    if (entities.isNotEmpty()) categoryDao.replaceForSource(sourceId, entities)
                    AppResult.Success(entities.map { it.toModel() })
                }

                is AppResult.Failure ->
                    if (cached.isNotEmpty()) AppResult.Success(cached.map { it.toModel() }) else result
            }
        }

    suspend fun browse(
        sourceId: Long,
        typeId: String?,
        page: Int = 1,
        year: String? = null,
        area: String? = null,
        order: String? = null,
    ): AppResult<VodPage> = withContext(dispatchers.io) {
        val source = sourceDao.getById(sourceId)?.toModel()
            ?: return@withContext AppResult.Failure(DataError.Unknown("源不存在"))
        val result = fetchListPage(source, settingsRepository.current(), typeId, page, year, area, order)
        when (result) {
            is AppResult.Success -> {
                sourceRepository.recordOutcome(source, true)
                val vods = fixVodPics(source, result.value.vods)
                rememberListPosters(source, vods)
                val vodPage = result.value.copy(vods = vods).toVodPage(source)
                // 第一页顺手存进分类缓存，下次进页面先拿它铺海报
                if (page == 1) browseCache.write(sourceId, typeId, vodPage.items, vodPage.hasNextPage)
                AppResult.Success(vodPage)
            }

            is AppResult.Failure -> {
                sourceRepository.recordOutcome(source, false)
                result
            }
        }
    }

    /** 只读详情缓存，不发请求：进详情页时先用它立刻渲染。 */
    suspend fun cachedDetail(sourceId: Long, vodId: String): CachedDetail? =
        withContext(dispatchers.io) {
            val cached = detailCache.read(sourceId, vodId) ?: return@withContext null
            val source = sourceDao.getById(sourceId)?.toModel() ?: return@withContext cached
            val summary = preferredPoster(source, cached.detail.summary)
            if (summary == cached.detail.summary) {
                cached
            } else {
                cached.copy(detail = cached.detail.copy(summary = summary))
            }
        }

    suspend fun detail(sourceId: Long, vodId: String): AppResult<VodDetail> = withContext(dispatchers.io) {
        val source = sourceDao.getById(sourceId)?.toModel()
            ?: return@withContext AppResult.Failure(DataError.Unknown("源不存在"))
        val result = when (source.type) {
            SourceType.PYTHON -> pyClient.detailContent(source, vodId)
            SourceType.JAR -> jarClient.detailContent(source, vodId)
            SourceType.JS -> jsClient.detailContent(source, vodId)
            else -> client.fetch(
                source = source,
                url = MacCmsUrl.detail(source.apiUrl, vodId),
                settings = settingsRepository.current(),
            )
        }
        if (result is AppResult.Failure) {
            // 直播类源（IPTV / 「直播」JS 源）的 vod_id 常常就是频道地址，
            // 脚本的 detail 经常会直接报错或什么都不回。这种 id 先按直播兜底，
            // 否则用户看到的就是「打开失败」，明明地址就在手里。
            val live = liveDetail(null, vodId) ?: crawlerPlayableDetail(source, vodId)
            if (live == null) {
                sourceRepository.recordOutcome(source, false)
                return@withContext result
            }
            sourceRepository.recordOutcome(source, true)
            val detail = VodDetail(
                summary = preferredPoster(source, live.toSummary(source)),
                lines = parseLines(live, source),
            )
            // 没有线路的详情不进缓存：否则下次进来会先被空页面顶上，修好的源也看不出来
            if (detail.lines.isNotEmpty()) detailCache.write(detail)
            return@withContext AppResult.Success(detail)
        }
        // 有的爬虫（IPTV 类 JS 源最典型）详情里回传的 vod_id 会和请求时的 id 不一致：
        // 比如 `分组$$$订阅地址` 只回传 `分组`。这里必须以请求时的 id 为准，
        // 否则播放页、收藏、历史都会拿这个残缺 id 再回源取详情，脚本直接报错。
        var vod = (result as AppResult.Success).value.vods.firstOrNull()?.copy(vodId = vodId)
        var lines = vod?.let { parseLines(it, source) }.orEmpty()
        // 爬虫 / JS 源的详情常常只给影片信息、不给播放字段（直播类的尤其常见）。
        // TVBox 遇到这种详情会按 ext 里的站点地址直连一次采集接口再取，这里做同样的事，
        // 否则界面只能停在没有线路的状态上。
        if (source.type != SourceType.CMS && lines.isEmpty()) {
            val fallback = fallbackDetail(source, vodId)
            val fallbackLines = fallback?.let { parseLines(it, source) }.orEmpty()
            if (fallback != null && fallbackLines.isNotEmpty()) {
                vod = fallback
                lines = fallbackLines
            }
        }
        // 直播类源：详情里没有线路，但 vod_id（或详情里的播放字段）带着频道 / 列表地址
        if (lines.isEmpty()) {
            val live = liveDetail(vod, vodId) ?: crawlerPlayableDetail(source, vodId, vod)
            if (live != null) {
                vod = live
                lines = parseLines(live, source)
            }
        }
        if (vod == null) {
            sourceRepository.recordOutcome(source, false)
            return@withContext AppResult.Failure(DataError.Empty("该源没有返回影片详情"))
        }
        sourceRepository.recordOutcome(source, true)
        val detail = VodDetail(
            summary = preferredPoster(
                source,
                vod.copy(pic = fixedPoster(source, vod.pic)).toSummary(source),
            ),
            director = vod.director,
            actors = vod.actor,
            content = cleanDescription(vod.content),
            // m3u8 线路兼容性最好，稳定排序到最前（详情页与播放页共用此顺序，索引才一致）
            lines = lines.sortedByDescending { it.hasPlayableM3u8 },
        )
        // 存一份详情，下次进同一部影片先渲染缓存；没有线路的不存，免得把空状态钉在缓存里
        if (detail.lines.isNotEmpty()) detailCache.write(detail)
        AppResult.Success(detail)
    }

    /** 把影片的 `vod_play_from` / `vod_play_url` 解析成播放线路。 */
    private fun parseLines(vod: MacCmsVod, source: Source): List<PlayLine> =
        MacCmsPlayUrlParser.parse(
            playFrom = vod.playFrom,
            playUrl = vod.playUrl,
            playNote = vod.playNote,
            origin = originOf(source.apiUrl),
        )

    /**
     * 直播类源的详情兜底。
     *
     * 「点播源里的直播」（IPTV 类 JS 源、jar 里的直播站点）普遍把频道地址直接当 vod_id：
     * `分组$$$http://xxx/live.txt` 或干脆就是 `http://xxx/live.m3u8`。这类源的 detail
     * 要么什么都不回，要么只回影片信息，界面就停在没有线路的状态。
     * 这里把 id 里能认出来的地址合成一条「直播」线路，至少点进去能播。
     */
    private fun liveDetail(vod: MacCmsVod?, vodId: String): MacCmsVod? {
        val urls = liveUrlsIn(vodId).ifEmpty { liveUrlsIn(vod?.playUrl.orEmpty()) }
        if (urls.isEmpty()) return null
        val playUrl = urls.mapIndexed { index, url ->
            "${if (index == 0) "直播" else "线路${index + 1}"}$$url"
        }.joinToString("#")
        val base = vod ?: MacCmsVod(vodId = vodId, name = "直播")
        return base.copy(playFrom = "直播", playUrl = playUrl, playNote = null)
    }

    /**
     * 爬虫源详情失败、或者详情里没有线路时的兜底：把 vod_id 本身当播放 id，合成一条可点的线路。
     *
     * 规则型爬虫（`csp_XBiubiu` 一类站点页爬虫，订阅里的「切片┃斗鱼直播」就是它）的
     * `playerContent` 并不解析视频，只把站点地址和 id 拼起来、标上 `parse=1`，
     * 让客户端自己去网页里找流；而这类源的详情规则一旦对不上站点新版页面，
     * `vod_play_url` 就是空的 —— 界面只剩「该源没有返回可播放的线路」，连点都点不进去。
     * TVBox 在这种情况下直接按 vod_id 播，这里照做。
     */
    private fun crawlerPlayableDetail(
        source: Source,
        vodId: String,
        vod: MacCmsVod? = null,
    ): MacCmsVod? {
        if (source.type == SourceType.CMS) return null
        // 斗鱼类直播源：能认出房间号就直接给标准房间页，绕开订阅里那些多余的 id 包装
        douyuRoomPage(source, vodId)?.let { page ->
            val base = vod ?: MacCmsVod(vodId = vodId, name = vodId)
            return base.copy(playFrom = "播放", playUrl = "播放\$page", playNote = null)
        }
        val id = vodId.trim()
        // id 里带分隔符会把 play_url 的语法弄坏，宁可放弃兜底
        if (id.isEmpty() || id.any { it == '$' || it == '#' }) return null
        val base = vod ?: MacCmsVod(vodId = id, name = id)
        // `\$` 是字面量：play_url 必须是「线路名$地址」，写成模板会被当成变量插值
        return base.copy(playFrom = "播放", playUrl = "播放\$id", playNote = null)
    }

    /**
     * 斗鱼房间页地址。
     *
     * 房间页必须是「域名 + 房间号」：id 多带一个字符（`?rid=`、分组前缀、双层域名）拼出来的
     * 就是不存在的房间，页面白底、只剩页脚、标题为空，嗅探自然一个流请求都看不到。
     */
    private fun douyuRoomPage(source: Source, vodId: String): String? {
        val douyuLike = source.name.contains("斗鱼") ||
            source.apiUrl.contains("douyu", ignoreCase = true) ||
            source.ext.orEmpty().contains("douyu", ignoreCase = true)
        if (!douyuLike) return null
        val rid = Regex("douyu\\.com/(\\d{3,})").find(vodId)?.groupValues?.get(1)
            ?: Regex("^(\\d{3,})$").find(vodId.trim())?.groupValues?.get(1)
            ?: return null
        return "https://www.douyu.com/$rid"
    }

    /** 从 vod_id 这种「分组$$$地址」里挑出真正的直播地址。 */
    private fun liveUrlsIn(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val parts = text.split("$$$", "#", "$", ",").map { it.trim() }
        return parts.filter(::looksLikeLiveUrl).distinct()
    }

    /**
     * 只认「像直播流或频道列表」的地址。
     * 有些采集站的 vod_id 本身就是个详情页 URL，不能拿来当直播线路，否则详情一失败
     * 就会凭空多出一条播不了的「直播」线路。
     */
    private fun looksLikeLiveUrl(url: String): Boolean {
        val lower = url.lowercase()
        val hasScheme = liveSchemes.any(lower::startsWith)
        if (!hasScheme) return false
        return LIVE_URL_HINTS.any(lower::contains)
    }

    /**
     * 蜘蛛详情兜底：与 TVBox 的 `fallbackDetail` 同一套策略。
     *
     * 爬虫 / JS 源详情里没有播放字段时，按 `ext` 里的站点地址直接请求该站的详情接口
     * （App 接口 / `?ac=detail&ids=`），能拿到带播放地址的数据就继续用。
     * 这类接口普遍按 User-Agent 放行，UA 与 TVBox 保持一致。
     */
    private suspend fun fallbackDetail(source: Source, vodId: String): MacCmsVod? {
        val ext = source.ext.orEmpty().split("###").first().trim()
        if (!ext.startsWith("http://") && !ext.startsWith("https://")) return null
        val urls = buildList {
            if (ext.contains("api.php/app") || ext.contains("xgapp")) {
                add(ext + (if (ext.endsWith("/")) "" else "/") + "video_detail?id=" + vodId)
            } else if (ext.contains(".vod")) {
                add("$ext/detail?vod_id=$vodId")
            }
            add(ext + (if (ext.contains("?")) "&" else "?") + "ac=detail&ids=" + vodId)
        }
        val headers = mapOf("User-Agent" to FALLBACK_DETAIL_UA)
        urls.forEach { url ->
            val body = (http.getText(url, headers) as? AppResult.Success)?.value?.body.orEmpty()
            parseFallbackDetail(body)?.let { return it }
        }
        return null
    }

    /** 详情兜底返回：`data.list[0]` / `data` 本身 / `list[0]` 都可能，只认带播放字段的那条。 */
    private fun parseFallbackDetail(body: String): MacCmsVod? {
        if (body.isBlank()) return null
        val root = runCatching { org.json.JSONObject(body) }.getOrNull() ?: return null
        val data = root.optJSONObject("data")
        val item = data?.optJSONArray("list")?.optJSONObject(0)
            ?: data?.takeIf { it.has("vod_play_url") || it.has("vod_play_from") }
            ?: root.optJSONArray("list")?.optJSONObject(0)
            ?: return null
        if (!item.has("vod_play_url") && !item.has("vod_play_from")) return null
        val vodId = item.opt("vod_id")?.toString()?.takeIf { it.isNotBlank() }
            ?: item.opt("id")?.toString()?.takeIf { it.isNotBlank() }
            ?: return null
        val name = item.opt("vod_name")?.toString()?.takeIf { it.isNotBlank() }
            ?: item.opt("name")?.toString()?.takeIf { it.isNotBlank() }
            ?: return null
        fun text(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
            item.opt(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        }
        return MacCmsVod(
            vodId = vodId,
            name = name,
            pic = text("vod_pic", "pic"),
            remarks = text("vod_remarks", "remarks"),
            year = text("vod_year", "year"),
            area = text("vod_area", "area"),
            typeName = text("type_name", "type"),
            actor = text("vod_actor", "actor"),
            director = text("vod_director", "director"),
            content = text("vod_content", "content", "desc"),
            playFrom = text("vod_play_from", "play_from"),
            playUrl = text("vod_play_url", "play_url"),
            playNote = text("vod_play_note", "play_note"),
        )
    }

    /** 解析播放目标：拉详情并按线路/分集索引定位，索引越界时回退到第一项。 */
    suspend fun resolvePlayback(target: PlaybackTarget): AppResult<ResolvedPlayback> =
        when (val detailResult = detail(target.sourceId, target.vodId)) {
            is AppResult.Failure -> detailResult
            is AppResult.Success -> resolvePlayback(detailResult.value, target)
        }

    /**
     * 用已经加载在内存里的详情解析播放目标。
     * 详情页本来就持有 [detail]，走这里可以省掉一次详情接口请求，外部播放能立刻拉起。
     */
    suspend fun resolvePlayback(detail: VodDetail, target: PlaybackTarget): AppResult<ResolvedPlayback> {
        val source = withContext(dispatchers.io) {
            sourceDao.getById(detail.summary.sourceId)?.toModel()
        }
        if (detail.lines.isEmpty()) {
            // 爬虫源走到这里说明连按 vod_id 兜底的线路都没有（detail 里已试过），确实播不了
            return AppResult.Failure(DataError.Empty("该源没有可播放的线路"))
        }
        val lineIndex = target.lineIndex.coerceIn(0, detail.lines.lastIndex)
        val episodes = detail.lines[lineIndex].episodes
        val episodeIndex = if (episodes.isEmpty()) 0 else target.episodeIndex.coerceIn(0, episodes.lastIndex)
        // 有的线路给的是网页播放页，先换成页面里的真实媒体地址再交给播放器
        return when (val playable = resolvePlayPage(detail, lineIndex, episodeIndex, source)) {
            is AppResult.Success -> AppResult.Success(
                ResolvedPlayback(
                    detail = playable.value.detail,
                    lineIndex = lineIndex,
                    episodeIndex = episodeIndex,
                    sniffUrl = playable.value.sniffUrl,
                    sniffHeaders = playable.value.sniffHeaders,
                ),
            )

            is AppResult.Failure -> playable
        }
    }

    /**
     * 线路地址是 HTML 播放页时，抓页面源码取其中的 m3u8/mp4 地址，
     * 取不到再试 `<播放页>/index.m3u8`。地址本身是媒体流时原样返回。
     * 确认是播放页却怎么都解析不出来时交给播放器用 WebView 嗅探，不再把网页丢给它硬解。
     */
    private suspend fun resolvePlayPage(
        detail: VodDetail,
        lineIndex: Int,
        episodeIndex: Int,
        source: Source?,
    ): AppResult<PlayPage> {
        val line = detail.lines.getOrNull(lineIndex) ?: return AppResult.Success(PlayPage(detail))
        val episode = line.episodes.getOrNull(episodeIndex) ?: return AppResult.Success(PlayPage(detail))

        // 爬虫源先让爬虫解析：即使是直链，也常常需要它返回的 Referer / User-Agent 才能拉流
        if (source != null && source.type != SourceType.CMS) {
            val result = when (source.type) {
                SourceType.PYTHON -> pyClient.playback(source, line.name, episode.url)
                SourceType.JS -> jsClient.playback(source, line.name, episode.url)
                else -> jarClient.playback(source, line.name, episode.url)
            }
            val playback = (result as? AppResult.Success<JarPlayback?>)?.value
            if (playback != null && playback.url.isNotBlank()) {
                // 爬虫标记了 needSniff（drpy 的二级='*'）：它给的只是网页地址，交给播放器去嗅探
                if (playback.needSniff) {
                    return AppResult.Success(
                        PlayPage(
                            detail = detail,
                            sniffUrl = playback.url.ifBlank { episode.url },
                            sniffHeaders = playback.headers,
                        ),
                    )
                }
                return AppResult.Success(
                    PlayPage(
                        detail.replacingEpisode(lineIndex, episodeIndex, playback.url, playback.headers),
                    ),
                )
            }
        }

        // 直播类源给的常常是 txt / m3u 频道列表地址，而不是一条媒体流：
        // 直接丢给播放器只会黑屏。这里先展开成频道，用第一条线路播。
        if (LivePlaylists.looksLikePlaylist(episode.url)) {
            val expanded = withTimeoutOrNull(LIVE_EXPAND_TIMEOUT_MS) {
                liveRepository.expandPlaylist(
                    url = episode.url,
                    ua = episode.headers["User-Agent"],
                    referer = episode.headers["Referer"],
                )
            }
            val channel = (expanded as? AppResult.Success)?.value?.firstOrNull()
            val stream = channel?.urls?.firstOrNull()
            if (!stream.isNullOrBlank()) {
                return AppResult.Success(
                    PlayPage(
                        detail.replacingEpisode(
                            lineIndex,
                            episodeIndex,
                            stream,
                            episode.headers + channel.headers,
                        ),
                    ),
                )
            }
        }

        if (PlayPageResolver.isDirectMedia(episode.url)) return AppResult.Success(PlayPage(detail))

        val settings = settingsRepository.current()
        val headers = buildMap {
            put("User-Agent", settings.userAgent.ifBlank { AppSettings.DEFAULT_USER_AGENT })
            originOf(episode.url)?.let { put("Referer", it) }
        }
        val page = withTimeoutOrNull(settings.readTimeoutMs + PAGE_TIMEOUT_GRACE_MS) {
            http.getText(episode.url, headers)
        }?.let { (it as? AppResult.Success)?.value }

        // 不像网页说明这个地址本身就是媒体流（只是没有扩展名），保持原样即可
        if (page != null && !PlayPageResolver.isHtmlPage(page.body)) return AppResult.Success(PlayPage(detail))

        val mediaUrl = page?.body?.let(PlayPageResolver::extractMediaUrl)
            ?: probeIndexPlaylist(episode.url, headers)
        if (mediaUrl == null) {
            // 播放页源码里没有直链：先按订阅里的解析接口（TVBox 的 parses）试一次，
            // 还是不行才交给播放器用 WebView 嗅探
            when (val parsed = resolveByParseApi(line.name, episode.url)) {
                is ParseTarget.Media -> return AppResult.Success(
                    PlayPage(
                        detail.replacingEpisode(
                            lineIndex,
                            episodeIndex,
                            parsed.url,
                            headers + parsed.headers,
                        ),
                    ),
                )

                is ParseTarget.WebPage -> return AppResult.Success(
                    PlayPage(detail = detail, sniffUrl = parsed.url, sniffHeaders = headers),
                )

                null -> Unit
            }
            // 播放页里多半是 JS 动态加载的，交给播放器用 WebView 嗅探
            return AppResult.Success(
                PlayPage(detail = detail, sniffUrl = episode.url, sniffHeaders = headers),
            )
        }

        val episodes = line.episodes.toMutableList()
        episodes[episodeIndex] = episode.copy(url = mediaUrl)
        val lines = detail.lines.toMutableList()
        lines[lineIndex] = line.copy(episodes = episodes)
        return AppResult.Success(PlayPage(detail.copy(lines = lines)))
    }

    /** 解析接口的解析结果：直链（带请求头），或需要嗅探的网页。 */
    private sealed interface ParseTarget {
        data class Media(val url: String, val headers: Map<String, String>) : ParseTarget
        data class WebPage(val url: String) : ParseTarget
    }

    /**
     * 用订阅里的解析接口解析播放页，对齐 TVBox 的 `parses` / `SuperParse`：
     * `type = 1` 是 JSON 接口，并发请求直到有一个给出真实地址；
     * `type = 0` 是网页解析，把「接口地址 + 播放页」交给 WebView 嗅探。
     * [flag] 是线路名，接口 `ext` 里声明了 `{"flag":[...]}` 时只用于这些线路。
     */
    private suspend fun resolveByParseApi(flag: String, pageUrl: String): ParseTarget? {
        val apis = parseApiStore.read()
        if (apis.isEmpty()) return null
        // 有接口声明自己适用于这条线路时只在它们中间选，一个都没声明就全部尝试
        val candidates = apis.filter { matchesFlag(it, flag) }.ifEmpty { apis }
        val jsonApis = candidates.filter { it.type == 1 && it.url.isNotBlank() }
        if (jsonApis.isNotEmpty()) {
            val hit = coroutineScope {
                jsonApis.map { api -> async(dispatchers.io) { callJsonParse(api, pageUrl) } }
                    .awaitAll()
                    .firstOrNull { it != null }
            }
            if (hit != null) return hit
        }
        return candidates.firstOrNull { it.type == 0 && it.url.isNotBlank() }
            ?.let { ParseTarget.WebPage(joinParseUrl(it.url, pageUrl)) }
    }

    /** 接口的 `ext` 里可以写 `{"flag":["线路名"]}`，表示它只用于这些线路。 */
    private fun matchesFlag(api: com.verastream.core.model.ParseApi, flag: String): Boolean {
        val ext = api.ext.orEmpty()
        if (!ext.contains("flag")) return false
        return runCatching {
            val array = org.json.JSONObject(ext).optJSONArray("flag") ?: return@runCatching false
            (0 until array.length()).any { array.optString(it) == flag }
        }.getOrDefault(false)
    }

    /** JSON 解析接口：请求 `接口地址 + 播放页`，从 `{url}` / `{data:{url}}` 里取真实地址。 */
    private suspend fun callJsonParse(
        api: com.verastream.core.model.ParseApi,
        pageUrl: String,
    ): ParseTarget.Media? {
        val body = withTimeoutOrNull(PARSE_API_TIMEOUT_MS) {
            http.getText(joinParseUrl(api.url, pageUrl))
        }?.let { (it as? AppResult.Success)?.value?.body } ?: return null
        val root = runCatching { org.json.JSONObject(body) }.getOrNull() ?: return null
        val playUrl = root.optJSONObject("data")?.optString("url").orEmpty()
            .ifBlank { root.optString("url") }
            .trim()
        if (!playUrl.startsWith("http://") && !playUrl.startsWith("https://")) return null
        // 接口把原地址原样返回，说明它也没解析出东西
        if (playUrl == pageUrl) return null
        val headers = buildMap {
            root.optString("user-agent").trim().takeIf { it.isNotEmpty() }
                ?.let { put("User-Agent", it) }
            root.optString("referer").trim().takeIf { it.isNotEmpty() }
                ?.let { put("Referer", it) }
        }
        return ParseTarget.Media(playUrl, headers)
    }

    /** 解析接口普遍写成 `https://jx.xxx/?url=`，直接把播放页拼在后面即可。 */
    private fun joinParseUrl(base: String, target: String): String {
        val trimmed = base.trim()
        if (trimmed.contains("{url}")) return trimmed.replace("{url}", target)
        return trimmed + target
    }

    /** 检查 `<播放页>/index.m3u8` 是不是真的播放列表，是就返回这个地址。 */
    private suspend fun probeIndexPlaylist(pageUrl: String, headers: Map<String, String>): String? {
        val candidate = pageUrl.trimEnd('/') + "/index.m3u8"
        val body = withTimeoutOrNull(PAGE_PROBE_TIMEOUT_MS) {
            http.getText(candidate, headers)
        }?.let { (it as? AppResult.Success)?.value?.body } ?: return null
        return candidate.takeIf { PlayPageResolver.isPlaylist(body) }
    }

    /**
     * 聚合搜索：每个源独立并发，结果按完成顺序逐个发出，
     * 单源失败只体现在该组的 `error` 上。
     * [sourceId] 不为空时只搜索这一个源（分类页的“本站搜索”）。
     */
    fun search(
        keyword: String,
        page: Int = 1,
        sourceId: Long? = null,
        /** 聚合搜索最多搜几个站点；为空时用设置里的「搜索站点上限」。 */
        sourceLimit: Int? = null,
    ): Flow<SearchGroup> = channelFlow {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return@channelFlow

        val settings = settingsRepository.current()
        val sources = withContext(dispatchers.io) {
            if (sourceId != null) {
                listOfNotNull(sourceDao.getById(sourceId))
            } else {
                sourceDao.getUsable().take(sourceLimit ?: settings.maxSearchSources)
            }
        }
        val semaphore = Semaphore(SEARCH_CONCURRENCY)

        sources.forEach { entity ->
            launch(dispatchers.io) {
                val source = entity.toModel()
                val group = semaphore.withPermit {
                    val result = fetchSearchPage(source, settings, trimmed, page)
                    when (result) {
                        is AppResult.Success -> {
                            sourceRepository.recordOutcome(source, true)
                            val vods = fixVodPics(source, result.value.vods)
                            rememberListPosters(source, vods)
                            SearchGroup(
                                sourceId = source.id,
                                sourceName = source.name,
                                health = source.health,
                                hits = vods.distinctBy { it.vodId }
                                    .map { it.toSummary(source) },
                                page = result.value.page,
                                pageCount = result.value.pageCount,
                            )
                        }

                        is AppResult.Failure -> {
                            sourceRepository.recordOutcome(source, false)
                            SearchGroup(
                                sourceId = source.id,
                                sourceName = source.name,
                                health = source.health,
                                error = result.error,
                            )
                        }
                    }
                }
                send(group)
            }
        }
    }

    /** 分类树：CMS 源取 `ac=list`，爬虫源取 `homeContent` 里的 `class`。 */
    private suspend fun fetchCategories(source: Source, settings: AppSettings): AppResult<MacCmsPage> =
        when (source.type) {
            SourceType.JAR -> jarClient.homeContent(source)
            SourceType.PYTHON -> pyClient.homeContent(source)
            SourceType.JS -> jsClient.homeContent(source)
            else -> client.fetch(source, MacCmsUrl.classes(source.apiUrl), settings)
        }

    private suspend fun fetchListPage(
        source: Source,
        settings: AppSettings,
        typeId: String?,
        page: Int,
        year: String? = null,
        area: String? = null,
        order: String? = null,
    ): AppResult<MacCmsPage> {
        // 爬虫源没有苹果CMS 的筛选参数，首页走 homeContent，分类页走 categoryContent
        when (source.type) {
            SourceType.JAR -> return if (typeId.isNullOrBlank()) {
                homePage(page) { jarClient.homeContent(source) }
            } else {
                jarClient.categoryContent(source, typeId, page)
            }

            SourceType.PYTHON -> return if (typeId.isNullOrBlank()) {
                homePage(page) { pyClient.homeContent(source) }
            } else {
                pyClient.categoryContent(source, typeId, page)
            }

            SourceType.JS -> return if (typeId.isNullOrBlank()) {
                homePage(page) { jsClient.homeContent(source) }
            } else {
                jsClient.categoryContent(source, typeId, page)
            }

            else -> Unit
        }
        var primary = client.fetch(
            source = source,
            url = MacCmsUrl.list(source.apiUrl, typeId, page, year, area, order, detail = true),
            settings = settings,
        )
        // 首页（无分类）有些采集站不认 `ac=detail`，要么报错要么给空列表，
        // 但 `ac=list` 会带最近更新；影枢的首页也是取 ac=list 的 list 字段，这里对齐。
        if (typeId.isNullOrBlank() && page <= 1 &&
            (primary is AppResult.Failure || (primary is AppResult.Success && primary.value.vods.isEmpty()))
        ) {
            val classesPage = client.fetch(source, MacCmsUrl.classes(source.apiUrl), settings)
            if (classesPage is AppResult.Success && classesPage.value.vods.isNotEmpty()) {
                primary = classesPage
            }
        }
        var result = fallbackIfNeeded(primary) {
            client.fetch(
                source = source,
                url = MacCmsUrl.list(source.apiUrl, typeId, page, year, area, order, detail = false),
                settings = settings,
            )
        }
        // TVBoxOS 的 type 4 采集接口只认 `filter=true&ext=<base64>`，
        // 前面两种形态都拿不到数据时再按它的写法试一次，避免整站显示为空
        if (result is AppResult.Failure || (result is AppResult.Success && result.value.vods.isEmpty())) {
            val filtered = client.fetch(
                source = source,
                url = MacCmsUrl.filterList(source.apiUrl, typeId, page),
                settings = settings,
            )
            if (filtered is AppResult.Success &&
                (filtered.value.vods.isNotEmpty() || filtered.value.classes.isNotEmpty())
            ) {
                result = filtered
            }
        }
        return result
    }

    /**
     * 爬虫源的首页接口不支持页码：只有第一页，之后直接给空页，
     * 让「最新」标签翻到底时干净地停下，不再重复请求同一份内容。
     */
    private suspend fun homePage(page: Int, load: suspend () -> AppResult<MacCmsPage>): AppResult<MacCmsPage> =
        if (page <= 1) load() else AppResult.Success(MacCmsPage(page = page, pageCount = 1))

    private suspend fun fetchSearchPage(
        source: Source,
        settings: AppSettings,
        keyword: String,
        page: Int,
    ): AppResult<MacCmsPage> {
        when (source.type) {
            SourceType.JAR -> return jarClient.searchContent(source, keyword, page)
            SourceType.PYTHON -> return pyClient.searchContent(source, keyword, page)
            SourceType.JS -> return jsClient.searchContent(source, keyword, page)
            else -> Unit
        }
        val primary = client.fetch(
            source = source,
            url = MacCmsUrl.search(source.apiUrl, keyword, page, detail = true),
            settings = settings,
        )
        return fallbackIfNeeded(primary) {
            client.fetch(
                source = source,
                url = MacCmsUrl.search(source.apiUrl, keyword, page, detail = false),
                settings = settings,
            )
        }
    }

    /** 只有结构性失败才降级到 `ac=videolist`，网络类失败直接返回。 */
    private suspend fun fallbackIfNeeded(
        primary: AppResult<MacCmsPage>,
        fallback: suspend () -> AppResult<MacCmsPage>,
    ): AppResult<MacCmsPage> {
        if (primary is AppResult.Success) return primary
        val error = (primary as AppResult.Failure).error
        if (error is DataError.Network || error is DataError.Timeout) return primary
        return fallback()
    }

    /** 把某一集的播放地址（和爬虫要求的请求头）替换成解析后的真实地址。 */
    private fun VodDetail.replacingEpisode(
        lineIndex: Int,
        episodeIndex: Int,
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): VodDetail {
        val line = lines[lineIndex]
        val episodes = line.episodes.toMutableList()
        episodes[episodeIndex] = episodes[episodeIndex].copy(
            url = url,
            headers = if (headers.isEmpty()) episodes[episodeIndex].headers else headers,
        )
        val newLines = lines.toMutableList()
        newLines[lineIndex] = line.copy(episodes = episodes)
        return copy(lines = newLines)
    }

    private companion object {
        const val CATEGORY_TTL_MS = 24 * 60 * 60 * 1000L
        const val SEARCH_CONCURRENCY = 4
        /** 抓播放页时的超时余量（与接口请求一致）。 */
        const val PAGE_TIMEOUT_GRACE_MS = 5_000L

        /** 探测 `<播放页>/index.m3u8` 的超时。 */
        const val PAGE_PROBE_TIMEOUT_MS = 8_000L

        /** 展开直播频道列表（txt / m3u）的超时。 */
        const val LIVE_EXPAND_TIMEOUT_MS = 20_000L

        /** 直播地址认这些协议。 */
        val liveSchemes = listOf("http://", "https://", "rtmp://", "rtsp://")

        /** 直播地址里常见的特征：媒体后缀或频道列表后缀。 */
        val LIVE_URL_HINTS = listOf(".m3u8", ".m3u", ".flv", ".txt", ".json", "/live", "live/", "hls", "/tv")

        /** 列表海报最多记这么多条，够覆盖最近浏览过的内容即可。 */
        const val MAX_REMEMBERED_POSTERS = 1_500

        /** 蜘蛛详情兜底的 UA：这类 App 接口按它放行，与 TVBox 保持一致。 */
        const val FALLBACK_DETAIL_UA = "Dart/2.14 (dart:io);LoamenWebKit/524"

        /** 单个解析接口最多等这么久，等不到就当它不可用（多个接口并发，不叠加）。 */
        const val PARSE_API_TIMEOUT_MS = 6_000L
    }
}
