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
import com.verastream.data.source.maccms.MacCmsClient
import com.verastream.data.source.maccms.MacCmsPage
import com.verastream.data.source.maccms.MacCmsPlayUrlParser
import com.verastream.data.source.maccms.MacCmsUrl
import com.verastream.data.source.maccms.MacCmsVod
import com.verastream.data.source.maccms.PlayPageResolver
import com.verastream.data.source.maccms.cleanDescription
import com.verastream.data.source.maccms.toSummary
import com.verastream.data.source.maccms.toVodPage
import com.verastream.data.source.py.PySourceClient
import java.net.URI
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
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
        when (result) {
            is AppResult.Success -> {
                // 有的爬虫（IPTV 类 JS 源最典型）详情里回传的 vod_id 会和请求时的 id 不一致：
                // 比如 `分组$$$订阅地址` 只回传 `分组`。这里必须以请求时的 id 为准，
                // 否则播放页、收藏、历史都会拿这个残缺 id 再回源取详情，脚本直接报错。
                val vod = result.value.vods.firstOrNull()
                    ?.let { it.copy(vodId = vodId) }
                    ?: return@withContext AppResult.Failure(DataError.Empty("该源没有返回影片详情"))
                sourceRepository.recordOutcome(source, true)
                val lines = MacCmsPlayUrlParser.parse(
                    playFrom = vod.playFrom,
                    playUrl = vod.playUrl,
                    playNote = vod.playNote,
                    origin = originOf(source.apiUrl),
                )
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
                // 存一份详情，下次进同一部影片先渲染缓存
                detailCache.write(detail)
                AppResult.Success(detail)
            }

            is AppResult.Failure -> {
                sourceRepository.recordOutcome(source, false)
                result
            }
        }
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
        if (detail.lines.isEmpty()) {
            return AppResult.Failure(DataError.Empty("该源没有可播放的线路"))
        }
        val lineIndex = target.lineIndex.coerceIn(0, detail.lines.lastIndex)
        val episodes = detail.lines[lineIndex].episodes
        val episodeIndex = if (episodes.isEmpty()) 0 else target.episodeIndex.coerceIn(0, episodes.lastIndex)
        val source = withContext(dispatchers.io) {
            sourceDao.getById(detail.summary.sourceId)?.toModel()
        }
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
            // 静态解析不出来也不要直接报错：播放页里多半是 JS 动态加载的，交给播放器用 WebView 嗅探
            ?: return AppResult.Success(
                PlayPage(detail = detail, sniffUrl = episode.url, sniffHeaders = headers),
            )

        val episodes = line.episodes.toMutableList()
        episodes[episodeIndex] = episode.copy(url = mediaUrl)
        val lines = detail.lines.toMutableList()
        lines[lineIndex] = line.copy(episodes = episodes)
        return AppResult.Success(PlayPage(detail.copy(lines = lines)))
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
    fun search(keyword: String, page: Int = 1, sourceId: Long? = null): Flow<SearchGroup> = channelFlow {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return@channelFlow

        val settings = settingsRepository.current()
        val sources = withContext(dispatchers.io) {
            if (sourceId != null) {
                listOfNotNull(sourceDao.getById(sourceId))
            } else {
                sourceDao.getUsable().take(settings.maxSearchSources)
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

        /** 列表海报最多记这么多条，够覆盖最近浏览过的内容即可。 */
        const val MAX_REMEMBERED_POSTERS = 1_500
    }
}
