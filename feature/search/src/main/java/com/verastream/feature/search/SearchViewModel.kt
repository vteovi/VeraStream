package com.verastream.feature.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.SearchGroup
import com.verastream.data.library.SearchHistoryRepository
import com.verastream.data.source.VodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val searching: Boolean = false,
    /** 当前关键词是否已经发起过搜索（输入过程中为 false）。 */
    val searched: Boolean = false,
    val groups: List<SearchGroup> = emptyList(),
    val history: List<String> = emptyList(),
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
) {
    val hasResult: Boolean get() = groups.any { it.hits.isNotEmpty() }
}

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val searchHistoryRepository: SearchHistoryRepository,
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

    /** 按回车或点历史词时才真正搜索。 */
    fun submit() {
        val value = _uiState.value.query.trim()
        if (value.isBlank()) return
        searchJob?.cancel()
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
            vodRepository.search(value, sourceId = scopedSourceId).collect { group ->
                _uiState.update { state ->
                    // 按返回顺序追加，不再重排：结果边到边排，列表只向下增长，
                    // 免得新插入的源把已有内容顶下去、看起来像停在中间
                    val merged = when {
                        // 本站搜索只有一个源，空结果也要保留，才能显示「没有找到」或错误原因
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
            _uiState.update { it.copy(searching = false, searched = true) }
            searchHistoryRepository.record(value)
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
            vodRepository.search(keyword, page = nextPage, sourceId = scopedSourceId)
                .collect { nextGroups += it }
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
}
