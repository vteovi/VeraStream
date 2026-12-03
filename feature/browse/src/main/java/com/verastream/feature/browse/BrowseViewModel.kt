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

data class BrowseUiState(
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val categories: List<Category> = emptyList(),
    val selectedTypeId: String? = null,
    val items: List<VodSummary> = emptyList(),
    val page: Int = 1,
    val hasNext: Boolean = false,
    val error: DataError? = null,
    /** 海报尺寸档位（PosterSize 的 name）：站点自己设置过就用站点的，否则用默认尺寸。 */
    val posterSize: String = "SMALL",
    /** 该源上次用的显示模式（BrowseLayout 的 name），按源持久化。 */
    val layout: String = "Poster",
)

@HiltViewModel
class BrowseViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val sourceId: Long = savedStateHandle.get<Long>("sourceId") ?: 0L
    private val initialTypeId: String? = savedStateHandle.get<String>("typeId")

    private val _uiState = MutableStateFlow(BrowseUiState(selectedTypeId = initialTypeId))
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    // 分类切换才需要把列表回到顶部；从详情页返回时不能重复归零，否则会丢掉原来的浏览位置
    private var scrollResetToken = 0
    private var consumedScrollToken = -1

    /**
     * 分类结果缓存：切回已经浏览过的标签时直接用内存里的数据渲染，
     * 不再请求网络，避免每次切标签都重新加载。
     */
    private val pageCache = mutableMapOf<String, CachedPage>()

    private data class CachedPage(
        val items: List<VodSummary>,
        val page: Int,
        val hasNext: Boolean,
    )

    private fun cacheKey(typeId: String?): String = "$sourceId:${typeId.orEmpty()}"

    init {
        loadCategories()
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

    private fun loadCategories() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            when (val result = vodRepository.categories(sourceId)) {
                is AppResult.Success -> {
                    // 默认停在"最新"（不带分类参数），而不是第一个分类
                    _uiState.update { it.copy(categories = result.value) }
                    loadPage(reset = true)
                }

                // 分类接口失败不阻塞浏览，"最新"列表照常加载
                is AppResult.Failure -> {
                    _uiState.update { it.copy(categories = emptyList()) }
                    loadPage(reset = true)
                }
            }
        }
    }

    /** 页面重建（例如从详情页返回）时返回 false，避免把列表滚回顶部。 */
    fun consumeScrollReset(): Boolean {
        if (consumedScrollToken == scrollResetToken) return false
        consumedScrollToken = scrollResetToken
        return true
    }

    /** 支持 null（"最新"标签）；乐观更新选中项并带上分类缓存。 */
    fun selectCategory(typeId: String?) {
        if (_uiState.value.selectedTypeId == typeId) return
        scrollResetToken++
        val cached = pageCache[cacheKey(typeId)]
        if (cached != null) {
            loadJob?.cancel()
            _uiState.update {
                it.copy(
                    selectedTypeId = typeId,
                    items = cached.items,
                    page = cached.page,
                    hasNext = cached.hasNext,
                    loading = false,
                    loadingMore = false,
                    error = null,
                )
            }
            return
        }
        _uiState.update { it.copy(selectedTypeId = typeId, items = emptyList(), loading = true) }
        loadPage(reset = true)
    }

    fun retry() {
        if (_uiState.value.categories.isEmpty()) {
            loadCategories()
        } else {
            loadPage(reset = true)
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (!state.hasNext || state.loading || state.loadingMore) return
        loadPage(reset = false)
    }

    private fun loadPage(reset: Boolean) {
        loadJob?.cancel()
        val state = _uiState.value
        val nextPage = if (reset) 1 else state.page + 1
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    loading = reset,
                    loadingMore = !reset,
                    error = null,
                )
            }
            val result = vodRepository.browse(
                sourceId = sourceId,
                typeId = _uiState.value.selectedTypeId,
                page = nextPage,
            )
            when (result) {
                is AppResult.Success -> {
                    val page = result.value
                    _uiState.update { current ->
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
                        pageCache[cacheKey(current.selectedTypeId)] = CachedPage(
                            items = items,
                            page = resolvedPage,
                            hasNext = hasNext,
                        )
                        current.copy(
                            loading = false,
                            loadingMore = false,
                            items = items,
                            page = resolvedPage,
                            hasNext = hasNext,
                        )
                    }
                }

                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, loadingMore = false, error = result.error)
                }
            }
        }
    }
}
