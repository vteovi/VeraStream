package com.verastream.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.verastream.core.model.Source
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.ErrorState
import com.verastream.core.ui.component.PosterCard
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * 单源首页：设置里切到「单源首页」时整页换成这个页面。
 *
 * 结构与分类页一致——顶部是源切换下拉，下面是「推荐 + 各分类」标签，
 * 标签页之间左右滑动，推荐页显示该源最新影片，分类页支持触底续载。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SingleHomeScreen(
    state: HomeUiState,
    viewModel: HomeViewModel,
    onOpenDetail: (sourceId: Long, vodId: String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    SourceSelector(
                        sources = state.enabledSources,
                        current = state.singleSource,
                        onSelect = viewModel::selectSingleSource,
                        onManage = onOpenSources,
                    )
                },
                actions = {
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Filled.Search, contentDescription = "搜索")
                    }
                    IconButton(onClick = onOpenLibrary) {
                        Icon(Icons.Filled.Bookmark, contentDescription = "收藏与历史")
                    }
                    IconButton(onClick = onOpenSources) {
                        Icon(Icons.Filled.Storage, contentDescription = "源管理")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "设置")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onOpenSearch) {
                Icon(Icons.Filled.Search, contentDescription = "搜索")
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (state.enabledSources.isEmpty()) {
                EmptySources(onOpenSources)
            } else {
                SingleSourceContent(
                    state = state,
                    viewModel = viewModel,
                    onOpenDetail = onOpenDetail,
                )
            }
        }
    }
}

@Composable
private fun SingleSourceContent(
    state: HomeUiState,
    viewModel: HomeViewModel,
    onOpenDetail: (Long, String) -> Unit,
) {
    // 第一个标签固定是推荐，后面是该源的分类
    val tabs = remember(state.categories) {
        listOf<Pair<String?, String>>(null to "推荐") + state.categories.map { it.typeId to it.name }
    }
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val chipState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // 选中标签始终留在可视区域内
    LaunchedEffect(pagerState.currentPage, tabs) {
        val index = pagerState.currentPage
        val info = chipState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            ?: return@LaunchedEffect
        val viewportCenter =
            (chipState.layoutInfo.viewportStartOffset + chipState.layoutInfo.viewportEndOffset) / 2f
        val delta = info.offset + info.size / 2f - viewportCenter
        if (abs(delta) > 1f) chipState.animateScrollBy(delta)
    }

    Column(Modifier.fillMaxSize()) {
        LazyRow(
            state = chipState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(tabs, key = { it.first ?: "recommend" }) { tab ->
                val index = tabs.indexOfFirst { it.first == tab.first }
                FilterChip(
                    selected = pagerState.currentPage == index,
                    onClick = {
                        if (index >= 0) scope.launch { pagerState.animateScrollToPage(index) }
                    },
                    label = { Text(tab.second) },
                )
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            key = { page -> tabs.getOrNull(page)?.first ?: "recommend" },
        ) { page ->
            val tab = tabs.getOrNull(page) ?: return@HorizontalPager
            if (page == 0) {
                RecommendPage(
                    pane = state.recommend,
                    onOpenDetail = onOpenDetail,
                    onRetry = viewModel::retryRecommend,
                )
            } else {
                HomeCategoryPage(
                    typeId = tab.first,
                    pane = state.pane(tab.first),
                    // 只有当前页参与续载
                    isActive = pagerState.currentPage == page,
                    onOpenDetail = onOpenDetail,
                    onRetry = { viewModel.retryPane(tab.first) },
                    onLoadMore = { viewModel.loadMore(tab.first) },
                    onEnsureLoaded = { viewModel.ensurePaneLoaded(tab.first) },
                )
            }
        }
    }
}

/** 推荐页：该源最新一批影片，用网格铺满一屏。 */
@Composable
private fun RecommendPage(
    pane: SinglePaneState,
    onOpenDetail: (Long, String) -> Unit,
    onRetry: () -> Unit,
) {
    when {
        pane.error != null && pane.items.isEmpty() ->
            ErrorState(pane.error, onRetry, Modifier.fillMaxSize())

        pane.items.isEmpty() && (pane.loading || pane.updatedAt == 0L) ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }

        pane.items.isEmpty() -> EmptyState("这个源暂时没有内容")

        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(pane.items, key = { "${it.sourceId}-${it.vodId}" }) { vod ->
                PosterCard(
                    title = vod.name,
                    posterUrl = vod.pic,
                    subtitle = vod.remarks,
                    width = null,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onOpenDetail(vod.sourceId, vod.vodId) },
                )
            }
        }
    }
}

/** 单源首页里的分类页：缓存优先 + 触底续载，和分类页逻辑一致。 */
@Composable
private fun HomeCategoryPage(
    typeId: String?,
    pane: SinglePaneState,
    isActive: Boolean,
    onOpenDetail: (Long, String) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onEnsureLoaded: () -> Unit,
) {
    LaunchedEffect(typeId) { onEnsureLoaded() }
    val gridState = rememberLazyGridState()

    LaunchedEffect(isActive) {
        if (!isActive) return@LaunchedEffect
        snapshotFlow {
            GridLoadSignal(
                total = gridState.layoutInfo.totalItemsCount,
                lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                canScroll = gridState.canScrollForward,
                scrolling = gridState.isScrollInProgress,
            )
        }.collect { signal ->
            val nearEnd = signal.total > 0 && signal.lastVisible >= signal.total - 6
            if (nearEnd && (signal.scrolling || !signal.canScroll)) onLoadMore()
        }
    }

    when {
        pane.error != null && pane.items.isEmpty() ->
            ErrorState(pane.error, onRetry, Modifier.fillMaxSize())

        pane.items.isEmpty() && (pane.loading || pane.updatedAt == 0L) ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }

        pane.items.isEmpty() -> EmptyState("该分类下暂时没有内容")

        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            state = gridState,
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(pane.items, key = { "${it.sourceId}-${it.vodId}" }) { vod ->
                PosterCard(
                    title = vod.name,
                    posterUrl = vod.pic,
                    subtitle = vod.remarks,
                    width = null,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onOpenDetail(vod.sourceId, vod.vodId) },
                )
            }
            paneFooter(pane, onLoadMore)
        }
    }
}

private data class GridLoadSignal(
    val total: Int,
    val lastVisible: Int,
    val canScroll: Boolean,
    val scrolling: Boolean,
)

private fun LazyGridScope.paneFooter(pane: SinglePaneState, onLoadMore: () -> Unit) {
    if (pane.loadingMore) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
    }
    if (pane.error != null && pane.items.isNotEmpty() && !pane.loadingMore) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                text = "加载更多失败，点按重试",
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onLoadMore)
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 顶栏的源切换下拉：显示当前源名，展开列出所有启用的源。 */
@Composable
private fun SourceSelector(
    sources: List<Source>,
    current: Source?,
    onSelect: (Long) -> Unit,
    onManage: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = true }
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = current?.name ?: "选择源",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 230.dp),
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = "切换源")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            sources.forEach { source ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = source.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = {
                        if (source.id == current?.id) {
                            Icon(Icons.Filled.Check, contentDescription = "当前源")
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(source.id)
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("管理源…") },
                onClick = {
                    expanded = false
                    onManage()
                },
            )
        }
    }
}
