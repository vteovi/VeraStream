package com.verastream.feature.home

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CropLandscape
import androidx.compose.material.icons.filled.CropPortrait
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.ViewStream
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.verastream.core.model.Source
import com.verastream.core.model.VodSummary
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.ErrorState
import com.verastream.core.ui.component.PosterCard
import com.verastream.core.ui.component.PosterLayout
import com.verastream.core.ui.component.PosterSizeSpec
import com.verastream.core.ui.component.WaterfallPosterCard
import com.verastream.feature.home.live.LiveActivity
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 单源首页：设置里切到「单源首页」时整页换成这个页面。
 *
 * 结构与分类页一致——顶部是源切换下拉，下面是「最新 + 各分类」标签，
 * 标签页之间左右滑动，右上角还有和分类页一样的显示模式切换（竖向/横向/瀑布流，长按选尺寸）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SingleHomeScreen(
    state: HomeUiState,
    viewModel: HomeViewModel,
    onOpenDetail: (sourceId: Long, vodId: String, title: String) -> Unit,
    /** 长按海报：按片名去全站聚合搜索。 */
    onSearchVod: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    val layout = PosterLayout.fromName(state.layout)
    val posterSize = PosterSizeSpec.fromName(state.posterSize)
    val context = LocalContext.current
    var showSizeMenu by remember { mutableStateOf(false) }
    // 瀑布流的图片宽高比缓存，避免卡片滚到眼前才开始变高
    val ratioCache = remember { mutableStateMapOf<String, Float>() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    SourceSelector(
                        sources = state.enabledSources,
                        current = state.singleSource,
                        onSelect = viewModel::selectSingleSource,
                        onDisable = { viewModel.disableSource(it.id) },
                        onManage = onOpenSources,
                    )
                },
                actions = {
                    IconButton(onClick = { context.startActivity(Intent(context, LiveActivity::class.java)) }) {
                        Icon(Icons.Filled.LiveTv, contentDescription = "直播")
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Filled.Search, contentDescription = "搜索")
                    }
                    // 与分类页相同的显示模式按钮：点按循环切换，长按选海报尺寸
                    Box {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    onClick = {
                                        viewModel.setLayout(
                                            when (layout) {
                                                PosterLayout.Poster -> PosterLayout.Landscape
                                                PosterLayout.Landscape -> PosterLayout.Waterfall
                                                PosterLayout.Waterfall -> PosterLayout.Poster
                                            }.name,
                                        )
                                    },
                                    onLongClick = { showSizeMenu = true },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = when (layout) {
                                    PosterLayout.Poster -> Icons.Filled.CropPortrait
                                    PosterLayout.Landscape -> Icons.Filled.CropLandscape
                                    PosterLayout.Waterfall -> Icons.Filled.ViewStream
                                },
                                contentDescription = when (layout) {
                                    PosterLayout.Poster -> "当前竖向海报，点按切换横向海报，长按设置海报尺寸"
                                    PosterLayout.Landscape -> "当前横向海报，点按切换瀑布流，长按设置海报尺寸"
                                    PosterLayout.Waterfall -> "当前瀑布流，点按切换竖向海报，长按设置海报尺寸"
                                },
                            )
                        }
                        DropdownMenu(
                            expanded = showSizeMenu,
                            onDismissRequest = { showSizeMenu = false },
                        ) {
                            PosterSizeSpec.entries.forEach { size ->
                                DropdownMenuItem(
                                    text = { Text("海报尺寸 ${size.label}") },
                                    trailingIcon = {
                                        if (size == posterSize) {
                                            Icon(Icons.Filled.Check, contentDescription = "已选中")
                                        }
                                    },
                                    onClick = {
                                        viewModel.setPosterSize(size.name)
                                        showSizeMenu = false
                                    },
                                )
                            }
                        }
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
                    layout = layout,
                    posterSize = posterSize,
                    ratioCache = ratioCache,
                    onOpenDetail = onOpenDetail, onSearchVod = onSearchVod,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SingleSourceContent(
    state: HomeUiState,
    viewModel: HomeViewModel,
    layout: PosterLayout,
    posterSize: PosterSizeSpec,
    ratioCache: SnapshotStateMap<String, Float>,
    onOpenDetail: (Long, String, String) -> Unit,
    onSearchVod: (String) -> Unit,
) {
    // 第一个标签固定是最新，后面是该源的分类
    val tabs = remember(state.categories) {
        listOf<Pair<String?, String>>(null to "最新") + state.categories.map { it.typeId to it.name }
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
            items(tabs, key = { it.first ?: "latest" }) { tab ->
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
            key = { page -> tabs.getOrNull(page)?.first ?: "latest" },
        ) { page ->
            val tab = tabs.getOrNull(page) ?: return@HorizontalPager
            HomeCategoryPage(
                typeId = tab.first,
                pane = state.pane(tab.first),
                layout = layout,
                posterSize = posterSize,
                ratioCache = ratioCache,
                // 只有当前页参与续载
                isActive = pagerState.currentPage == page,
                // 第一栏是该源最新影片，空态文案与分类页区分开
                emptyText = if (page == 0) "这个源暂时没有内容" else "该分类下暂时没有内容",
                onOpenDetail = onOpenDetail, onSearchVod = onSearchVod,
                onRetry = { viewModel.retryPane(tab.first) },
                onLoadMore = { viewModel.loadMore(tab.first) },
                onEnsureLoaded = { viewModel.ensurePaneLoaded(tab.first) },
            )
        }
    }
}

/** 单源首页里的标签页（含第一栏「最新」）：缓存优先 + 触底续载，一屏没铺满也自动接着加载。 */
@Composable
private fun HomeCategoryPage(
    typeId: String?,
    pane: SinglePaneState,
    layout: PosterLayout,
    posterSize: PosterSizeSpec,
    ratioCache: SnapshotStateMap<String, Float>,
    isActive: Boolean,
    emptyText: String,
    onOpenDetail: (Long, String, String) -> Unit,
    onSearchVod: (String) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onEnsureLoaded: () -> Unit,
) {
    LaunchedEffect(typeId) { onEnsureLoaded() }
    val gridState = rememberLazyGridState()
    val staggeredState = rememberLazyStaggeredGridState()

    LaunchedEffect(isActive, layout) {
        if (!isActive) return@LaunchedEffect
        snapshotFlow {
            // 瀑布流用的是另一套滚动状态，两种模式都要能触发续载
            val waterfall = layout == PosterLayout.Waterfall
            GridLoadSignal(
                total = if (waterfall) {
                    staggeredState.layoutInfo.totalItemsCount
                } else {
                    gridState.layoutInfo.totalItemsCount
                },
                lastVisible = if (waterfall) {
                    staggeredState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                } else {
                    gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                },
                canScroll = if (waterfall) staggeredState.canScrollForward else gridState.canScrollForward,
                scrolling = if (waterfall) {
                    staggeredState.isScrollInProgress
                } else {
                    gridState.isScrollInProgress
                },
            )
        }.collect { signal ->
            val nearEnd = signal.total > 0 && signal.lastVisible >= signal.total - 6
            // 滚到接近底部就续载；整页铺不满一屏（不能滚动）时也接着加载下一页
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

        pane.items.isEmpty() -> EmptyState(emptyText)

        else -> VodGrid(
            items = pane.items,
            pane = pane,
            layout = layout,
            posterSize = posterSize,
            ratioCache = ratioCache,
            gridState = gridState,
            staggeredState = staggeredState,
            showFooter = true,
            onLoadMore = onLoadMore,
            onOpenDetail = onOpenDetail, onSearchVod = onSearchVod,
        )
    }
}

/** 按显示模式渲染影片网格；三种模式的列数都跟随海报尺寸档位。 */
@Composable
private fun VodGrid(
    items: List<VodSummary>,
    pane: SinglePaneState,
    layout: PosterLayout,
    posterSize: PosterSizeSpec,
    ratioCache: SnapshotStateMap<String, Float>,
    gridState: LazyGridState,
    staggeredState: LazyStaggeredGridState,
    showFooter: Boolean,
    onLoadMore: () -> Unit,
    onOpenDetail: (Long, String, String) -> Unit,
    onSearchVod: (String) -> Unit,
) {
    val platformContext = LocalPlatformContext.current

    // 预取海报尺寸：瀑布流一开始就按最终高度排版，避免滚动时卡片不断变高
    LaunchedEffect(items, layout) {
        if (layout != PosterLayout.Waterfall) return@LaunchedEffect
        val pending = items.mapNotNull { it.pic }
            .filter { it.isNotBlank() && it !in ratioCache }
        if (pending.isEmpty()) return@LaunchedEffect
        val loader = SingletonImageLoader.get(platformContext)
        pending.chunked(4).forEach { chunk ->
            coroutineScope {
                chunk.forEach { url ->
                    launch {
                        val request = ImageRequest.Builder(platformContext)
                            .data(url)
                            .size(240)
                            .build()
                        val result = runCatching { loader.execute(request) }.getOrNull()
                        if (result is SuccessResult) {
                            val width = result.image.width
                            val height = result.image.height
                            if (width > 0 && height > 0) {
                                ratioCache[url] = width.toFloat() / height
                            }
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        when (layout) {
            PosterLayout.Poster -> {
                val columns = (maxWidth.value / posterSize.posterWidth).toInt().coerceIn(2, 8)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(items, key = { "${it.sourceId}-${it.vodId}" }) { vod ->
                        PosterCard(
                            title = vod.name,
                            posterUrl = vod.pic,
                            subtitle = vod.remarks,
                            width = null,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                            onLongClick = { onSearchVod(vod.name) },
                        )
                    }
                    if (showFooter) paneFooter(pane, onLoadMore)
                }
            }

            PosterLayout.Landscape -> {
                val columns = (maxWidth.value / posterSize.landscapeWidth).toInt().coerceIn(1, 5)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(items, key = { "${it.sourceId}-${it.vodId}" }) { vod ->
                        PosterCard(
                            title = vod.name,
                            posterUrl = vod.pic,
                            subtitle = vod.remarks,
                            width = null,
                            modifier = Modifier.fillMaxWidth(),
                            aspectRatio = 16f / 10f,
                            onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                            onLongClick = { onSearchVod(vod.name) },
                        )
                    }
                    if (showFooter) paneFooter(pane, onLoadMore)
                }
            }

            PosterLayout.Waterfall -> {
                val columns = (maxWidth.value / posterSize.waterfallWidth).toInt().coerceIn(1, 6)
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(columns),
                    state = staggeredState,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalItemSpacing = 14.dp,
                ) {
                    staggeredItems(items = items, key = { "${it.sourceId}-${it.vodId}" }) { vod ->
                        WaterfallPosterCard(
                            title = vod.name,
                            posterUrl = vod.pic,
                            subtitle = vod.remarks,
                            ratio = ratioCache[vod.pic.orEmpty()],
                            onRatioResolved = { resolved ->
                                val key = vod.pic.orEmpty()
                                if (key.isNotEmpty()) ratioCache[key] = resolved
                            },
                            onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                            onLongClick = { onSearchVod(vod.name) },
                        )
                    }
                    if (showFooter) {
                        if (pane.loadingMore) {
                            item(span = StaggeredGridItemSpan.FullLine) {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        if (pane.error != null && pane.items.isNotEmpty() && !pane.loadingMore) {
                            item(span = StaggeredGridItemSpan.FullLine) {
                                LoadMoreRetry(onLoadMore)
                            }
                        }
                    }
                }
            }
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
            LoadMoreRetry(onLoadMore)
        }
    }
}

@Composable
private fun LoadMoreRetry(onLoadMore: () -> Unit) {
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

/** 顶栏的源切换下拉：显示当前源名，展开列出所有启用的源；长按某一项直接关闭该源。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceSelector(
    sources: List<Source>,
    current: Source?,
    onSelect: (Long) -> Unit,
    onDisable: (Source) -> Unit,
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
                // DropdownMenuItem 只支持点按，这里自己排一行以支持长按关闭
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                expanded = false
                                onSelect(source.id)
                            },
                            onLongClick = {
                                expanded = false
                                onDisable(source)
                            },
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = source.name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (source.id == current?.id) {
                        Icon(Icons.Filled.Check, contentDescription = "当前源")
                    }
                }
            }
            HorizontalDivider()
            Text(
                text = "长按列表里的源可关闭",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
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
