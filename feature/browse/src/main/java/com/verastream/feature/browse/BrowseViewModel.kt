package com.verastream.feature.browse

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.Category
import com.verastream.core.model.DataError
import com.verastream.core.model.VodSummary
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

/** 单个分类标签的内容：每个标签各自维护列表与翻页，左右滑动时互不影响。 */
data class CategoryPaneState(
    val items: List<VodSummary> = emptyList(),
    val page: Int = 1,
    val hasNext: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: DataError? = null,
    /** 数据拿到的时间；0 表示还没加载过（缓存和网络都没有）。 */
    val updatedAt: Long = 0L,
)

data class BrowseUiState(
    val categories: List<Category> = emptyList(),
    val selectedTypeId: String? = null,
    /** key 是 typeId，空串表示"最新"标签。 */
    val panes: Map<String, CategoryPaneState> = emptyMap(),
    /** 海报尺寸档位（PosterSize 的 name）：站点自己设置过就用站点的，否则用默认尺寸。 */
    val posterSize: String = "SMALL",
    /** 该源上次用的显示模式（BrowseLayout 的 name），按源持久化。 */
    val layout: String = "Poster",
) {
    /** 取某个标签的内容状态；没有加载过时返回空状态。 */
    fun pane(typeId: String?): CategoryPaneState = panes[typeId.orEmpty()] ?: CategoryPaneState()
}

@HiltViewModel
class BrowseViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val sourceId: Long = savedStateHandle.get<Long>("sourceId") ?: 0L
    private val initialTypeId: String? = savedStateHandle.get<String>("typeId")

    private val _uiState = MutableStateFlow(
        BrowseUiState(selectedTypeId = initialTypeId),
    )
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    /** 每个标签独立的加载任务：滑动预览相邻标签时不会互相取消。 */
    private val paneJobs = mutableMapOf<String, Job>()

    init {
        loadCategories()
        ensurePaneLoaded(initialTypeId)
        // 海报尺寸按源记忆：本站点设置过就用本站点的，没设置过回落到设置里的默认尺寸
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
        // 显示模式按源记忆：每个源可以是竖版/横版/瀑布流
        viewModelScope.launch {
            settingsRepository.browseLayout(sourceId).collect { name ->
                if (name != null) _uiState.update { it.copy(layout = name) }
            }
        }
    }

    /** 切换该源的显示模式并持久化。 */
    fun setLayout(layoutName: String) {
        _uiState.update { it.copy(layout = layoutName) }
        viewModelScope.launch { settingsRepository.setBrowseLayout(sourceId, layoutName) }
    }

    /** 切换本站点的海报尺寸并持久化（只影响当前站点）。 */
    fun setPosterSize(sizeName: String) {
        _uiState.update { it.copy(posterSize = sizeName) }
        viewModelScope.launch { settingsRepository.setPosterSize(sourceId, sizeName) }
    }

    /** 左右滑动停在哪一页，就把哪一页记为选中分类（只更新选中项，不重复加载）。 */
    fun selectCategory(typeId: String?) {
        if (_uiState.value.selectedTypeId == typeId) return
        _uiState.update { it.copy(selectedTypeId = typeId) }
    }

    /**
     * 标签页被组合出来时调用：缓存优先，没有缓存或已过期才请求网络。
     * Pager 在滑动过程中会提前组合相邻页，所以相邻标签的数据会顺带准备好。
     */
    fun ensurePaneLoaded(typeId: String?) {
        val key = typeId.orEmpty()
        val pane = _uiState.value.panes[key]
        if (pane != null && pane.updatedAt > 0L &&
            System.currentTimeMillis() - pane.updatedAt <= PANE_CACHE_TTL_MS
        ) {
            return
        }
        if (pane?.loading == true) return
        if (paneJobs[key]?.isActive == true) return
        paneJobs[key] = viewModelScope.launch { loadFirstPage(typeId, key) }
    }

    private suspend fun loadFirstPage(typeId: String?, key: String) {
        // 先读上次的磁盘缓存，立刻铺出海报
        val cached = vodRepository.cachedBrowsePage(sourceId, typeId)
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
        fetchPage(typeId, key, reset = true, nextPage = 1)
    }

    private suspend fun fetchPage(typeId: String?, key: String, reset: Boolean, nextPage: Int) {
        updatePane(key) {
            it.copy(
                // 已经有缓存内容时静默刷新，不在海报上盖一层转圈
                loading = reset && it.items.isEmpty(),
                loadingMore = !reset,
                error = null,
            )
        }
        val result = vodRepository.browse(sourceId = sourceId, typeId = typeId, page = nextPage)
        when (result) {
            is AppResult.Success -> {
                val page = result.value
                updatePane(key) { current ->
                    // 部分源忽略 pg 参数会重复返回同一页，按 vodId 去重，避免无限追加重复数据
                    val existingIds = if (reset) {
                        emptySet()
                    } else {
                        current.items.mapTo(HashSet()) { it.vodId }
                    }
                    val newItems = page.items.filterNot { it.vodId in existingIds }
                    val items = if (reset) page.items else current.items + newItems
                    // 部分源回传的 page 恒为 1，用请求页兜底，否则翻页会原地打转
                    val resolvedPage = maxOf(page.page, nextPage)
                    // 空页或整页都是旧内容视为没有下一页，避免反复请求
                    val hasNext = page.hasNextPage && newItems.isNotEmpty()
                    current.copy(
                        items = items,
                        page = resolvedPage,
                        hasNext = hasNext,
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

    /** 加载当前标签的下一页；每个标签独立翻页。 */
    fun loadMore(typeId: String?) {
        val key = typeId.orEmpty()
        val pane = _uiState.value.panes[key] ?: return
        if (!pane.hasNext || pane.loading || pane.loadingMore) return
        if (paneJobs[key]?.isActive == true) return
        paneJobs[key] = viewModelScope.launch {
            fetchPage(typeId, key, reset = false, nextPage = pane.page + 1)
        }
    }

    /** 某个标签加载失败后的重试：清空该标签状态后重新走一遍缓存 + 网络。 */
    fun retry(typeId: String?) {
        val key = typeId.orEmpty()
        paneJobs[key]?.cancel()
        paneJobs[key] = viewModelScope.launch {
            _uiState.update { it.copy(panes = it.panes + (key to CategoryPaneState())) }
            loadFirstPage(typeId, key)
        }
    }

    private fun loadCategories() {
        viewModelScope.launch {
            // 先铺本地库里的分类，进页面标签栏立刻出现
            val cached = vodRepository.cachedCategories(sourceId)
            if (cached.isNotEmpty()) _uiState.update { it.copy(categories = cached) }
            // 分类本地库 24 小时内直接命中，只有过期才会真正请求接口
            when (val result = vodRepository.categories(sourceId)) {
                is AppResult.Success -> _uiState.update { it.copy(categories = result.value) }
                // 分类接口失败不阻塞浏览，保留已有分类继续用
                is AppResult.Failure -> Unit
            }
        }
    }

    private fun updatePane(key: String, block: (CategoryPaneState) -> CategoryPaneState) {
        _uiState.update { state ->
            val current = state.panes[key] ?: CategoryPaneState()
            state.copy(panes = state.panes + (key to block(current)))
        }
    }

    private companion object {
        /** 分类页缓存的有效期：这段时间内只显示缓存，不再请求接口。 */
        const val PANE_CACHE_TTL_MS = 5 * 60 * 1000L
    }
}
