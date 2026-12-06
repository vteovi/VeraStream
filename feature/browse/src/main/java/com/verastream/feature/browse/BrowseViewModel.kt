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
        /** 这份数据拿到的时间，用来判断要不要再去服务器比对。 */
        val updatedAt: Long,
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
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val typeId = _uiState.value.selectedTypeId
            // 第一步：先把上次的缓存铺出来，进页面不转圈
            val cachedCategories = vodRepository.cachedCategories(sourceId)
            if (cachedCategories.isNotEmpty()) {
                _uiState.update { it.copy(categories = cachedCategories) }
            }
            val cachedPage = vodRepository.cachedBrowsePage(sourceId, typeId)
            if (cachedPage != null) {
                pageCache[cacheKey(typeId)] = CachedPage(
                    items = cachedPage.items,
                    page = 1,
                    // 缓存只存第一页，翻页状态以服务端结果为准
                    hasNext = cachedPage.hasNext,
                    updatedAt = cachedPage.updatedAt,
                )
                _uiState.update {
                    it.copy(
                        items = cachedPage.items,
                        page = 1,
                        hasNext = cachedPage.hasNext,
                        loading = false,
                        loadingMore = false,
                        error = null,
                    )
                }
            } else {
                _uiState.update { it.copy(loading = true, error = null) }
            }

            // 第二步：分类本地库 24 小时内直接命中，只有过期才会真正请求接口
            when (val result = vodRepository.categories(sourceId)) {
                is AppResult.Success -> _uiState.update { it.copy(categories = result.value) }
                // 分类接口失败不阻塞浏览，"最新"列表照常加载
                is AppResult.Failure -> Unit
            }

            // 缓存还新鲜就直接用；过期（或没有缓存）才在后台和服务器比对更新
            val age = cachedPage?.let { System.currentTimeMillis() - it.updatedAt }
            if (age == null || age > BROWSE_CACHE_TTL_MS) {
                performLoad(reset = true, nextPage = 1)
            }
        }
    }

    /** 页面重建（例如从详情页返回）时返回 false，避免把列表滚回顶部。 */
    fun consumeScrollReset(): Boolean {
        if (consumedScrollToken == scrollResetToken) return false
        consumedScrollToken = scrollResetToken
        return true
    }

    /** 支持 null（"最新"标签）；优先用内存/磁盘缓存渲染，过期才和服务器比对。 */
    fun selectCategory(typeId: String?) {
        if (_uiState.value.selectedTypeId == typeId) return
        scrollResetToken++
        loadJob?.cancel()
        val key = cacheKey(typeId)
        val cached = pageCache[key]
        if (cached != null) {
            // 内存里已经有这个标签的数据：直接显示，不再转圈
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
            // 只有过期才在后台静默比对，新鲜就一直用缓存
            if (System.currentTimeMillis() - cached.updatedAt > BROWSE_CACHE_TTL_MS) {
                loadJob = viewModelScope.launch { performLoad(reset = true, nextPage = 1) }
            }
            return
        }

        _uiState.update {
            it.copy(selectedTypeId = typeId, items = emptyList(), loading = true, loadingMore = false, error = null)
        }
        loadJob = viewModelScope.launch {
            // 先看磁盘缓存：这个标签上次看过的内容立刻铺出来
            val disk = vodRepository.cachedBrowsePage(sourceId, typeId)
            if (_uiState.value.selectedTypeId != typeId) return@launch
            if (disk != null) {
                pageCache[key] = CachedPage(
                    items = disk.items,
                    page = 1,
                    hasNext = disk.hasNext,
                    updatedAt = disk.updatedAt,
                )
                _uiState.update {
                    it.copy(
                        items = disk.items,
                        page = 1,
                        hasNext = disk.hasNext,
                        loading = false,
                        error = null,
                    )
                }
                if (System.currentTimeMillis() - disk.updatedAt <= BROWSE_CACHE_TTL_MS) return@launch
            }
            performLoad(reset = true, nextPage = 1)
        }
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
        val nextPage = if (reset) 1 else _uiState.value.page + 1
        loadJob = viewModelScope.launch { performLoad(reset, nextPage) }
    }

    private suspend fun performLoad(reset: Boolean, nextPage: Int) {
        _uiState.update {
            it.copy(
                // 已经有内容时静默刷新，不在海报上盖一层转圈
                loading = reset && it.items.isEmpty(),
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
                        updatedAt = System.currentTimeMillis(),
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

    private companion object {
        /** 分类页缓存的有效期：这段时间内只显示缓存，不再请求接口。 */
        const val BROWSE_CACHE_TTL_MS = 5 * 60 * 1000L
    }
}
