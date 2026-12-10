package com.verastream.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.datastore.AppSettings
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.Category
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.core.model.VodSummary
import com.verastream.data.source.SourceFeed
import com.verastream.data.source.SourceRepository
import com.verastream.data.source.VodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 单源首页里单个标签的内容状态（推荐页也用这个结构）。 */
data class SinglePaneState(
    val items: List<VodSummary> = emptyList(),
    val page: Int = 1,
    val hasNext: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: DataError? = null,
    /** 数据拿到的时间；0 表示还没加载过。 */
    val updatedAt: Long = 0L,
)

data class HomeUiState(
    val loading: Boolean = true,
    val sources: List<Source> = emptyList(),
    val feed: List<SourceFeed> = emptyList(),
    val error: DataError? = null,
    /** 是否单源首页。 */
    val singleMode: Boolean = false,
    /** 单源首页当前显示的源 id。 */
    val singleSourceId: Long = 0L,
    /** 单源首页的分类标签（"推荐"固定在最前面，不在这个列表里）。 */
    val categories: List<Category> = emptyList(),
    /** 单源首页各分类的翻页内容，key 是 typeId，空串表示"最新"。 */
    val panes: Map<String, SinglePaneState> = emptyMap(),
    /** 单源首页的推荐页：该源最新影片。 */
    val recommend: SinglePaneState = SinglePaneState(),
    /** 海报展示方式（Poster / Landscape / Waterfall），与分类页共用该源的设置。 */
    val layout: String = "Poster",
    /** 海报尺寸档位：站点设置过就用站点的，否则用默认尺寸。 */
    val posterSize: String = "SMALL",
) {
    val hasSources: Boolean get() = sources.isNotEmpty()

    val enabledSources: List<Source> get() = sources.filter { it.enabled }

    /** 当前单源模式选中的源。 */
    val singleSource: Source? get() = sources.firstOrNull { it.id == singleSourceId }

    val isEmpty: Boolean
        get() = sources.isEmpty() || (feed.isNotEmpty() && feed.all { it.items.isEmpty() })

    fun pane(typeId: String?): SinglePaneState = panes[typeId.orEmpty()] ?: SinglePaneState()
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val sourceRepository: SourceRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var feedJob: Job? = null

    /** 上次拉取内容时的可用源集合指纹，用于检测源增删/启停。 */
    private var feedSourceKey: String? = null

    /** 单源首页的分类与推荐加载任务。 */
    private var singleJob: Job? = null
    private val paneJobs = mutableMapOf<String, Job>()

    init {
        // 设置变化：切换聚合/单源首页，或换了单源首页的源
        viewModelScope.launch {
            settingsRepository.flow.collect { settings ->
                val single = settings.homeMode == AppSettings.HOME_MODE_SINGLE
                val wasSingle = _uiState.value.singleMode
                _uiState.update {
                    it.copy(singleMode = single, singleSourceId = settings.singleHomeSourceId)
                }
                if (single) {
                    syncSingleSource()
                } else if (wasSingle) {
                    // 从单源切回聚合：停掉单源加载，重新拉聚合首页
                    stopSingle()
                    refresh()
                }
            }
        }
        viewModelScope.launch {
            sourceRepository.observeSources().collect { sources ->
                _uiState.update { it.copy(sources = sources) }
                if (_uiState.value.singleMode) {
                    syncSingleSource()
                } else {
                    // 源被增删、启停或改名后，首页内容要跟着换。
                    // 只比对 id+名称+地址+启用状态：拉取过程会更新健康度(latency/failCount)，
                    // 那些字段不能进指纹，否则拉一次自己触发自己，陷入循环刷新。
                    val key = sources.filter { it.enabled }
                        .joinToString("|") { "${it.id}:${it.name}:${it.apiUrl}" }
                    if (key != feedSourceKey) {
                        feedSourceKey = key
                        refresh()
                    }
                }
            }
        }
        // 单源首页的海报展示方式与尺寸按源记忆，和分类页共用同一份设置
        viewModelScope.launch {
            _uiState.map { it.singleSourceId }.distinctUntilChanged().collectLatest { sourceId ->
                if (sourceId <= 0L) return@collectLatest
                combine(
                    settingsRepository.browseLayout(sourceId),
                    settingsRepository.posterSize(sourceId),
                    settingsRepository.flow,
                ) { layout, siteSize, settings ->
                    (layout ?: "Poster") to (siteSize ?: settings.defaultPosterSize)
                }.collect { (layout, size) ->
                    _uiState.update { it.copy(layout = layout, posterSize = size) }
                }
            }
        }
    }

    /** 只重试某一个源，其他源的内容保持不动。 */
    fun retrySource(sourceId: Long) {
        viewModelScope.launch {
            val row = vodRepository.feedFor(sourceId) ?: return@launch
            _uiState.update { state ->
                state.copy(
                    feed = state.feed.map { if (it.source.id == sourceId) row else it },
                )
            }
        }
    }

    fun refresh() {
        feedJob?.cancel()
        feedJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            // 每个源返回就更新一次，快的源先显示海报，不必等慢源
            vodRepository.homeFeedFlow().collect { feed ->
                _uiState.update { it.copy(loading = false, feed = feed) }
            }
        }
    }

    /** 用户在首页标题处切换单源模式下的源。 */
    fun selectSingleSource(sourceId: Long) {
        val state = _uiState.value
        if (state.singleSourceId == sourceId && (state.recommend.updatedAt > 0L || state.recommend.loading)) {
            return
        }
        viewModelScope.launch { settingsRepository.setSingleHomeSourceId(sourceId) }
        loadSingle(sourceId)
    }

    /** 推荐页加载失败后重试。 */
    fun retryRecommend() {
        val sourceId = _uiState.value.singleSourceId
        if (sourceId <= 0L) return
        _uiState.update { it.copy(recommend = it.recommend.copy(loading = true, error = null)) }
        viewModelScope.launch { loadRecommend(sourceId) }
    }

    /** 切换当前源的海报展示方式（与分类页共用同一份设置）。 */
    fun setLayout(layoutName: String) {
        val sourceId = _uiState.value.singleSourceId
        if (sourceId <= 0L) return
        _uiState.update { it.copy(layout = layoutName) }
        viewModelScope.launch { settingsRepository.setBrowseLayout(sourceId, layoutName) }
    }

    /** 切换当前源的海报尺寸（与分类页共用同一份设置）。 */
    fun setPosterSize(sizeName: String) {
        val sourceId = _uiState.value.singleSourceId
        if (sourceId <= 0L) return
        _uiState.update { it.copy(posterSize = sizeName) }
        viewModelScope.launch { settingsRepository.setPosterSize(sourceId, sizeName) }
    }

    /**
     * 单源首页的分类标签被组合出来时调用：缓存优先，没有缓存或已过期才请求网络。
     * 与分类页一致，Pager 提前组合相邻页时顺带把相邻分类准备好。
     */
    fun ensurePaneLoaded(typeId: String?) {
        val sourceId = _uiState.value.singleSourceId
        if (sourceId <= 0L) return
        val key = typeId.orEmpty()
        val pane = _uiState.value.panes[key]
        if (pane != null && pane.updatedAt > 0L &&
            System.currentTimeMillis() - pane.updatedAt <= PANE_CACHE_TTL_MS
        ) {
            return
        }
        if (pane?.loading == true) return
        if (paneJobs[key]?.isActive == true) return
        paneJobs[key] = viewModelScope.launch { loadFirstPane(sourceId, typeId, key) }
    }

    /** 加载某个分类的下一页。 */
    fun loadMore(typeId: String?) {
        val sourceId = _uiState.value.singleSourceId
        val key = typeId.orEmpty()
        val pane = _uiState.value.panes[key] ?: return
        if (!pane.hasNext || pane.loading || pane.loadingMore) return
        if (paneJobs[key]?.isActive == true) return
        paneJobs[key] = viewModelScope.launch {
            fetchPane(sourceId, typeId, key, reset = false, nextPage = pane.page + 1)
        }
    }

    /** 某个分类加载失败后的重试。 */
    fun retryPane(typeId: String?) {
        val sourceId = _uiState.value.singleSourceId
        val key = typeId.orEmpty()
        paneJobs[key]?.cancel()
        paneJobs[key] = viewModelScope.launch {
            _uiState.update { it.copy(panes = it.panes + (key to SinglePaneState())) }
            loadFirstPane(sourceId, typeId, key)
        }
    }

    /** 保证单源首页有内容：优先用设置里记住的源，找不到就用第一个启用的源。 */
    private fun syncSingleSource() {
        val state = _uiState.value
        val enabled = state.enabledSources
        if (enabled.isEmpty()) {
            stopSingle()
            return
        }
        val target = enabled.firstOrNull { it.id == state.singleSourceId } ?: enabled.first()
        // 正在显示的就是这个源且已经加载（或正在加载），不重复请求
        if (target.id == state.singleSourceId &&
            (state.recommend.updatedAt > 0L || state.recommend.loading)
        ) {
            return
        }
        loadSingle(target.id)
    }

    private fun stopSingle() {
        singleJob?.cancel()
        paneJobs.values.forEach { it.cancel() }
        paneJobs.clear()
        _uiState.update {
            it.copy(categories = emptyList(), panes = emptyMap(), recommend = SinglePaneState())
        }
    }

    private fun loadSingle(sourceId: Long) {
        singleJob?.cancel()
        paneJobs.values.forEach { it.cancel() }
        paneJobs.clear()
        _uiState.update {
            it.copy(
                singleSourceId = sourceId,
                categories = emptyList(),
                panes = emptyMap(),
                recommend = SinglePaneState(loading = true),
            )
        }
        singleJob = viewModelScope.launch {
            // 推荐页和分类并行，快的先出
            launch { loadRecommend(sourceId) }
            val cached = vodRepository.cachedCategories(sourceId)
            if (_uiState.value.singleSourceId == sourceId && cached.isNotEmpty()) {
                _uiState.update { it.copy(categories = cached) }
            }
            when (val result = vodRepository.categories(sourceId)) {
                is AppResult.Success ->
                    if (_uiState.value.singleSourceId == sourceId) {
                        _uiState.update { it.copy(categories = result.value) }
                    }

                // 分类拉取失败不阻塞浏览，保留已有分类继续用
                is AppResult.Failure -> Unit
            }
        }
    }

    private suspend fun loadRecommend(sourceId: Long) {
        val feed = vodRepository.feedFor(sourceId)
        // 期间用户切了源，这次结果作废
        if (_uiState.value.singleSourceId != sourceId) return
        _uiState.update {
            it.copy(
                recommend = SinglePaneState(
                    items = feed?.items.orEmpty(),
                    loading = false,
                    error = feed?.error,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    private suspend fun loadFirstPane(sourceId: Long, typeId: String?, key: String) {
        val cached = vodRepository.cachedBrowsePage(sourceId, typeId)
        if (_uiState.value.singleSourceId != sourceId) return
        if (cached == null) {
            updatePane(key) { it.copy(loading = true, error = null) }
        } else {
            updatePane(key) {
                it.copy(
                    items = cached.items,
                    page = 1,
                    hasNext = cached.hasNext,
                    loading = false,
                    loadingMore = false,
                    error = null,
                    updatedAt = cached.updatedAt,
                )
            }
            // 缓存还新鲜就直接用，不再打扰接口
            if (System.currentTimeMillis() - cached.updatedAt <= PANE_CACHE_TTL_MS) return
        }
        fetchPane(sourceId, typeId, key, reset = true, nextPage = 1)
    }

    private suspend fun fetchPane(
        sourceId: Long,
        typeId: String?,
        key: String,
        reset: Boolean,
        nextPage: Int,
    ) {
        updatePane(key) {
            it.copy(
                // 已经有缓存内容时静默刷新，不在海报上盖一层转圈
                loading = reset && it.items.isEmpty(),
                loadingMore = !reset,
                error = null,
            )
        }
        val result = vodRepository.browse(sourceId = sourceId, typeId = typeId, page = nextPage)
        if (_uiState.value.singleSourceId != sourceId) return
        when (result) {
            is AppResult.Success -> {
                val page = result.value
                updatePane(key) { current ->
                    // 部分源忽略 pg 参数会重复返回同一页，按 vodId 去重
                    val existingIds = if (reset) {
                        emptySet()
                    } else {
                        current.items.mapTo(HashSet()) { it.vodId }
                    }
                    val newItems = page.items.filterNot { it.vodId in existingIds }
                    current.copy(
                        items = if (reset) page.items else current.items + newItems,
                        page = maxOf(page.page, nextPage),
                        hasNext = page.hasNextPage && newItems.isNotEmpty(),
                        loading = false,
                        loadingMore = false,
                        error = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                }
            }

            is AppResult.Failure -> updatePane(key) {
                it.copy(loading = false, loadingMore = false, error = result.error)
            }
        }
    }

    private fun updatePane(key: String, block: (SinglePaneState) -> SinglePaneState) {
        _uiState.update { state ->
            val current = state.panes[key] ?: SinglePaneState()
            state.copy(panes = state.panes + (key to block(current)))
        }
    }

    private companion object {
        /** 单源首页分类缓存的有效期：这段时间内只显示缓存，不再请求接口。 */
        const val PANE_CACHE_TTL_MS = 5 * 60 * 1000L
    }
}
