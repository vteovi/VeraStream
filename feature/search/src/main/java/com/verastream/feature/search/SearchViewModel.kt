package com.verastream.feature.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.SearchGroup
import com.verastream.core.model.SourceHealth
import com.verastream.core.model.VodSummary
import com.verastream.data.library.FavoriteRepository
import com.verastream.data.library.HistoryRepository
import com.verastream.data.library.SearchHistoryRepository
import com.verastream.data.source.SourceRepository
import com.verastream.data.source.VodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 搜索范围：全部站点 / 当前站点 / 收藏和历史。 */
enum class SearchScope {
    ALL,
    CURRENT,
    LIBRARY,
}

data class SearchUiState(
    val query: String = "",
    val searching: Boolean = false,
    /** 当前关键词是否已经发起过搜索（输入过程中为 false）。 */
    val searched: Boolean = false,
    val groups: List<SearchGroup> = emptyList(),
    val history: List<String> = emptyList(),
    /** 当前搜索范围。 */
    val scope: SearchScope = SearchScope.ALL,
    /** 「当前站点」范围实际使用的源，没有启用源时为空。 */
    val currentSourceId: Long? = null,
    val currentSourceName: String? = null,
    /** 是否只搜索指定站点（从分类页进入时为 true）。 */
    val scopedToSource: Boolean = false,
    /** 当前已加载到第几页（本站搜索分页用）。 */
    val page: Int = 1,
    /** 站点返回的总页数。 */
    val pageCount: Int = 1,
    /** 正在加载下一页。 */
    val loadingMore: Boolean = false,
    /** 本站海报展示方式，沿用该源在分类页的选择。 */
    val layout: String = "Poster",
    /** 海报尺寸档位：优先用该站点自己的设置，没有则用设置里的默认尺寸。 */
    val posterSize: String = "Small",
    /** 聚合搜索（全部站点）的展示方式：List 分组横排 / Poster / Landscape / Waterfall。 */
    val searchLayout: String = "List",
    /** 聚合搜索正在加载各站点的下一页。 */
    val loadingMoreAll: Boolean = false,
    /** 启用中的站点总数，用来告诉用户「一共搜了几个站」。 */
    val totalSources: Int = 0,
    /** 设置里的聚合搜索站点上限。 */
    val sourceCap: Int = 30,
    /** 本次聚合搜索使用的站点上限；0 表示按设置里的上限。 */
    val searchLimit: Int = 0,
) {
    val hasResult: Boolean get() = groups.any { it.hits.isNotEmpty() }

    /** 这一轮实际会搜多少个站。 */
    val activeLimit: Int get() = if (searchLimit > 0) searchLimit else sourceCap

    /** 还有站点没被搜到（超过上限的那部分）。 */
    val hasUnsearchedSources: Boolean get() = totalSources > activeLimit

    /** 还有站点的下一页没搜：聚合搜索的「继续加载」按钮据此显示。 */
    val hasMoreAllPages: Boolean
        get() = !scopedToSource && groups.any { it.error == null && it.page < it.pageCount }
}

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val searchHistoryRepository: SearchHistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val historyRepository: HistoryRepository,
    private val sourceRepository: SourceRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    /** 从分类页进入时带上站点 id，只搜这一个源；-1 表示全站聚合搜索。 */
    private val scopedSourceId: Long? =
        savedStateHandle.get<Long>("sourceId")?.takeIf { it > 0L }

    /** 详情页兜底跳转时带过来的关键词，非空则进页面直接开搜。 */
    private val initialKeyword: String = savedStateHandle.get<String>("keyword").orEmpty()

    private val _uiState = MutableStateFlow(
        SearchUiState(
            query = initialKeyword,
            // 从某个站点进来默认搜当前站点，从首页进来默认全站
            scope = if (scopedSourceId != null) SearchScope.CURRENT else SearchScope.ALL,
            scopedToSource = scopedSourceId != null,
        ),
    )
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            searchHistoryRepository.observeRecent().collect { history ->
                _uiState.update { it.copy(history = history) }
            }
        }
        // 解析「当前站点」：优先用进入搜索页时指定的源，其次用单源首页选中的源，最后取第一个启用的源
        viewModelScope.launch {
            combine(
                settingsRepository.flow,
                sourceRepository.observeSources(),
            ) { settings, sources -> settings to sources }.collect { (settings, sources) ->
                val current = scopedSourceId?.let { id -> sources.firstOrNull { it.id == id } }
                    ?: sources.firstOrNull { it.enabled && it.id == settings.singleHomeSourceId }
                    ?: sources.firstOrNull { it.enabled }
                _uiState.update {
                    it.copy(
                        currentSourceId = current?.id,
                        currentSourceName = current?.name,
                        totalSources = sources.count { source -> source.enabled },
                        sourceCap = settings.maxSearchSources,
                    )
                }
            }
        }
        // 聚合搜索的展示方式（分组横排 / 海报 / 瀑布流）单独记，不和某个源的分类页设置混用
        viewModelScope.launch {
            settingsRepository.searchLayout().collect { name ->
                if (name != null) _uiState.update { it.copy(searchLayout = name) }
            }
        }
        // 本站搜索沿用该源在分类页的展示方式与全局海报尺寸
        val sourceId = scopedSourceId
        if (sourceId != null) {
            viewModelScope.launch {
                settingsRepository.browseLayout(sourceId).collect { name ->
                    if (name != null) _uiState.update { it.copy(layout = name) }
                }
            }
            viewModelScope.launch {
                combine(
                    settingsRepository.posterSize(sourceId),
                    settingsRepository.flow,
                ) { siteSize, settings ->
                    siteSize ?: settings.defaultPosterSize
                }.collect { name ->
                    _uiState.update { it.copy(posterSize = name) }
                }
            }
        }
        // 从详情页兜底跳过来时直接开搜，不用用户再点一次
        if (initialKeyword.isNotBlank()) submit()
    }

    /** 只更新输入框内容，不发起搜索（避免打字过程频繁请求）。 */
    fun onQueryChange(value: String) {
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                query = value,
                searching = false,
                searched = false,
                groups = emptyList(),
                page = 1,
                pageCount = 1,
                loadingMore = false,
            )
        }
    }

    /** 切换搜索范围：正在看结果时按新范围自动重搜一次。 */
    fun setScope(scope: SearchScope) {
        val state = _uiState.value
        if (state.scope == scope) return
        if (scope == SearchScope.CURRENT && state.currentSourceId == null && scopedSourceId == null) return
        val resubmit = state.searched && state.query.isNotBlank()
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                scope = scope,
                scopedToSource = scope == SearchScope.CURRENT,
                groups = emptyList(),
                // 已经在看结果时切换范围会立刻重搜，直接进入加载态，避免闪一下提示语
                searching = resubmit,
                searched = false,
                page = 1,
                pageCount = 1,
                loadingMore = false,
            )
        }
        if (resubmit) submit()
    }

    /** 按回车或点历史词时才真正搜索。 */
    fun submit() {
        val value = _uiState.value.query.trim()
        if (value.isBlank()) return
        val scope = _uiState.value.scope
        val sourceId = if (scope == SearchScope.CURRENT) {
            _uiState.value.currentSourceId ?: scopedSourceId
        } else {
            null
        }
        if (scope == SearchScope.CURRENT && sourceId == null) return

        searchJob?.cancel()
        // 先把关键词记进历史：即便随后切走页面导致搜索协程被取消，这次搜索也算数
        viewModelScope.launch { searchHistoryRepository.record(value) }

        searchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    searching = true,
                    searched = false,
                    groups = emptyList(),
                    page = 1,
                    pageCount = 1,
                    loadingMore = false,
                )
            }
            if (scope == SearchScope.LIBRARY) {
                // 收藏和历史是本地数据，不需要联网，也没有分页
                val localGroups = searchLibrary(value)
                _uiState.update { it.copy(groups = localGroups) }
            } else {
                // 聚合搜索按站点上限搜：默认用设置里的上限，点过「搜索全部站点」后放开
                val limit = if (sourceId == null) {
                    _uiState.value.searchLimit.takeIf { it > 0 }
                } else {
                    null
                }
                vodRepository.search(value, sourceId = sourceId, sourceLimit = limit).collect { group ->
                    _uiState.update { state ->
                        // 按返回顺序追加，不再重排：结果边到边排，列表只向下增长，
                        // 免得新插入的源把已有内容顶下去、看起来像停在中间
                        val merged = when {
                            // 单站点搜索只有一个源，空结果也要保留，才能显示「没有找到」或错误原因
                            state.scopedToSource -> listOf(group)
                            // 聚合搜索里没有搜到内容的源（包括报错的）不占一栏，列表只留有结果的源
                            group.hits.isEmpty() -> state.groups
                            else -> state.groups.filterNot { it.sourceId == group.sourceId } + group
                        }
                        state.copy(
                            groups = merged,
                            page = 1,
                            pageCount = group.pageCount.coerceAtLeast(1),
                        )
                    }
                }
            }
            _uiState.update { it.copy(searching = false, searched = true) }
        }
    }

    /** 在收藏和观看记录里按片名过滤，各拼成一组结果。 */
    private suspend fun searchLibrary(keyword: String): List<SearchGroup> {
        val favorites = favoriteRepository.observeFavorites().first()
            .filter { it.vodName.contains(keyword, ignoreCase = true) }
            // 同一部片可能在多个源都收藏过，按片名只留最近的一条
            .distinctBy { it.vodName }
            .map { favorite ->
                VodSummary(
                    sourceId = favorite.sourceId,
                    sourceName = favorite.sourceName,
                    vodId = favorite.vodId,
                    name = favorite.vodName,
                    pic = favorite.vodPic,
                )
            }
        val history = historyRepository.observeRecent(limit = LIBRARY_HISTORY_LIMIT).first()
            .filter { it.vodName.contains(keyword, ignoreCase = true) }
            .distinctBy { it.vodName }
            .map { entry ->
                VodSummary(
                    sourceId = entry.sourceId,
                    sourceName = entry.sourceName,
                    vodId = entry.vodId,
                    name = entry.vodName,
                    pic = entry.vodPic,
                    remarks = entry.episodeName?.let { "看到 $it" },
                )
            }
        // 没匹配上的分类不展示，两个都没有就是空结果
        return buildList {
            if (favorites.isNotEmpty()) {
                add(
                    SearchGroup(
                        sourceId = LIBRARY_FAVORITE_ID,
                        sourceName = "收藏",
                        health = SourceHealth.OK,
                        hits = favorites,
                    ),
                )
            }
            if (history.isNotEmpty()) {
                add(
                    SearchGroup(
                        sourceId = LIBRARY_HISTORY_ID,
                        sourceName = "历史",
                        health = SourceHealth.OK,
                        hits = history,
                    ),
                )
            }
        }
    }

    /**
     * 本站搜索加载下一页：滑到底部时由界面调用。
     * 失败也把页码推进一页，避免同一个坏页被反复请求。
     */
    fun loadMore() {
        val state = _uiState.value
        if (!state.scopedToSource) return
        if (state.searching || state.loadingMore) return
        if (state.page >= state.pageCount) return
        val keyword = state.query.trim()
        if (keyword.isBlank()) return

        val nextPage = state.page + 1
        _uiState.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            val nextGroups = mutableListOf<SearchGroup>()
            vodRepository.search(
                keyword,
                page = nextPage,
                sourceId = state.currentSourceId ?: scopedSourceId,
            ).collect { nextGroups += it }
            _uiState.update { current ->
                val previous = current.groups.firstOrNull()
                val loaded = nextGroups.firstOrNull { it.error == null }
                val groups = if (previous == null || loaded == null) {
                    current.groups
                } else {
                    // 按 vodId 去重，分页边界上重复的影片不重复展示
                    val hits = previous.hits + loaded.hits.filterNot { hit ->
                        previous.hits.any { it.vodId == hit.vodId }
                    }
                    listOf(previous.copy(hits = hits, page = nextPage))
                }
                current.copy(
                    groups = groups,
                    page = nextPage,
                    pageCount = (loaded?.pageCount ?: current.pageCount).coerceAtLeast(1),
                    loadingMore = false,
                )
            }
        }
    }

    /** 海报尺寸：本站搜索记在该源上，聚合搜索记成全局默认。 */
    fun setPosterSize(value: String) {
        val state = _uiState.value
        _uiState.update { it.copy(posterSize = value) }
        val sourceId = if (state.scopedToSource) {
            state.currentSourceId ?: scopedSourceId
        } else {
            null
        }
        viewModelScope.launch {
            if (sourceId != null) {
                settingsRepository.setPosterSize(sourceId, value)
            } else {
                settingsRepository.setDefaultPosterSize(value)
            }
        }
    }

    /** 视图切换按钮：和单源首页 / 分类页同一套（竖版→横向→瀑布流循环）。 */
    fun setLayout(value: String) {
        if (_uiState.value.scopedToSource) {
            val sourceId = _uiState.value.currentSourceId ?: scopedSourceId ?: return
            _uiState.update { it.copy(layout = value) }
            viewModelScope.launch { settingsRepository.setBrowseLayout(sourceId, value) }
        } else {
            _uiState.update { it.copy(searchLayout = value) }
            viewModelScope.launch { settingsRepository.setSearchLayout(value) }
        }
    }

    /**
     * 聚合搜索加载更多：每个有结果的站点各翻一页。
     *
     * 站点搜索接口一次只回一页（通常 20 条），以前聚合搜索只取第一页，
     * 想看更多只能切到「当前站点」逐站找。这里对每个站点并发翻页，
     * 按 vodId 去重后接在各自分组后面。
     */
    fun loadMoreAll() {
        val state = _uiState.value
        if (state.scopedToSource || state.searching || state.loadingMoreAll) return
        val keyword = state.query.trim()
        if (keyword.isBlank()) return
        val targets = state.groups.filter { it.error == null && it.page < it.pageCount }
        if (targets.isEmpty()) return
        val nextPage = targets.associate { it.sourceId to it.page + 1 }

        _uiState.update { it.copy(loadingMoreAll = true) }
        viewModelScope.launch {
            val loaded = targets.map { group ->
                async {
                    val collected = mutableListOf<SearchGroup>()
                    vodRepository.search(
                        keyword,
                        page = nextPage.getValue(group.sourceId),
                        sourceId = group.sourceId,
                    ).collect { collected += it }
                    group.sourceId to collected.firstOrNull { it.error == null }
                }
            }.awaitAll().toMap()

            _uiState.update { current ->
                current.copy(
                    groups = current.groups.map { group ->
                        if (!loaded.containsKey(group.sourceId)) return@map group
                        val page = loaded[group.sourceId]
                        if (page == null) {
                            // 这页没拉到：页码照样前进，免得一直卡在同一个坏页上
                            group.copy(page = nextPage.getValue(group.sourceId))
                        } else {
                            group.copy(
                                hits = (group.hits + page.hits).distinctBy { it.vodId },
                                page = page.page,
                                pageCount = page.pageCount.coerceAtLeast(1),
                            )
                        }
                    },
                    loadingMoreAll = false,
                )
            }
        }
    }

    /** 把「搜索站点上限」放开到全部启用站点后重搜：默认只搜设置里的前 N 个站。 */
    fun searchAllSources() {
        val total = _uiState.value.totalSources
        if (total <= 0 || _uiState.value.searching) return
        _uiState.update { it.copy(searchLimit = total) }
        submit()
    }

    fun useKeyword(keyword: String) {
        _uiState.update { it.copy(query = keyword) }
        submit()
    }

    fun clear() {
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                query = "",
                groups = emptyList(),
                searching = false,
                searched = false,
                page = 1,
                pageCount = 1,
                loadingMore = false,
            )
        }
    }

    fun clearHistory() {
        viewModelScope.launch { searchHistoryRepository.clear() }
    }

    private companion object {
        /** 收藏、历史两组的虚拟源 id，避免和真实源冲突。 */
        const val LIBRARY_FAVORITE_ID = -1001L
        const val LIBRARY_HISTORY_ID = -1002L

        /** 本地历史最多看这么多条，足够搜最近看过的影片。 */
        const val LIBRARY_HISTORY_LIMIT = 200
    }
}
