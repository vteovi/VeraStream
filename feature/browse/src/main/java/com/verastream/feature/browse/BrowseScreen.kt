package com.verastream.feature.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CropLandscape
import androidx.compose.material.icons.filled.CropPortrait
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.ErrorState
import com.verastream.core.ui.component.PosterCard
import com.verastream.core.ui.component.PosterLayout
import com.verastream.core.ui.component.PosterSizeSpec
import com.verastream.core.ui.component.WaterfallPosterCard
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowseScreen(
    title: String,
    onBack: () -> Unit,
    onOpenDetail: (sourceId: Long, vodId: String, title: String) -> Unit,
    /** 长按海报：按片名去全站聚合搜索。 */
    onSearchVod: (String) -> Unit,
    onOpenSearch: () -> Unit,
    viewModel: BrowseViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val chipState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val categories = state.categories
    // 显示模式按源记忆，从设置里读回来
    val layout = PosterLayout.fromName(state.layout)
    var showSizeMenu by remember { mutableStateOf(false) }
    // 海报尺寸持久化在设置里，换分类/重进应用都沿用
    val posterSize = PosterSizeSpec.fromName(state.posterSize)
    // 瀑布流用的图片宽高比缓存（按图片地址），避免卡片滚到眼前时才开始变高
    val ratioCache = remember { mutableStateMapOf<String, Float>() }

    // 标签栏最前面固定有"最新"（不带分类参数），后面才是源返回的分类
    val tabs = remember(categories) {
        listOf<Pair<String?, String>>(null to "最新") + categories.map { it.typeId to it.name }
    }

    // 每个分类一页：左右滑动直接跟手，滑到一半松手会自然回弹或翻页，
    // 不再像之前那样"过了阈值就硬切"，切换过程有连续的位移动画。
    val pagerState = rememberPagerState(pageCount = { tabs.size })

    // 标签加载完成后对齐到当前选中分类（深链进入或从详情页返回时）
    LaunchedEffect(tabs) {
        val index = tabs.indexOfFirst { it.first == state.selectedTypeId }
        if (index >= 0 && index != pagerState.currentPage) pagerState.scrollToPage(index)
    }

    // 滑到哪一页就把哪一页记为选中分类；各页内容由页面自己按缓存/网络加载
    LaunchedEffect(pagerState, tabs) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            tabs.getOrNull(page)?.let { viewModel.selectCategory(it.first) }
        }
    }

    // 选中标签尽量居中显示，切到后面的分类时标签不会被挤出屏幕
    LaunchedEffect(state.selectedTypeId, tabs) {
        val index = tabs.indexOfFirst { it.first == state.selectedTypeId }
        if (index < 0) return@LaunchedEffect
        val info = chipState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        if (info != null) {
            val viewportCenter =
                (chipState.layoutInfo.viewportStartOffset + chipState.layoutInfo.viewportEndOffset) / 2f
            val delta = info.offset + info.size / 2f - viewportCenter
            if (abs(delta) > 1f) chipState.animateScrollBy(delta)
        } else {
            chipState.animateScrollToItem(index)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title.ifBlank { "分类" }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                actions = {
                    // 本站搜索：只在这个源里搜，不跑全站聚合
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Filled.Search, contentDescription = "在本站搜索")
                    }
                    // 点按依次切换：竖向海报 → 横向海报(16:10) → 瀑布流；
                    // 长按弹出菜单，选择海报图片尺寸（小 / 中 / 大）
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
                },
            )
        },
        floatingActionButton = {
            // 与首页一致：右下角悬浮搜索按钮（同样只搜当前站点）
            FloatingActionButton(onClick = onOpenSearch) {
                Icon(Icons.Filled.Search, contentDescription = "在本站搜索")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyRow(
                state = chipState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(tabs, key = { it.first ?: "latest" }) { tab ->
                    FilterChip(
                        selected = tab.first == state.selectedTypeId,
                        onClick = {
                            val index = tabs.indexOfFirst { it.first == tab.first }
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
                CategoryPage(
                    typeId = tab.first,
                    pane = state.pane(tab.first),
                    layout = layout,
                    posterSize = posterSize,
                    ratioCache = ratioCache,
                    // 只有当前页参与续载，相邻页被 Pager 提前组合时不会乱翻页
                    isActive = pagerState.currentPage == page,
                    onOpenDetail = onOpenDetail, onSearchVod = onSearchVod,
                    onRetry = { viewModel.retry(tab.first) },
                    onLoadMore = { viewModel.loadMore(tab.first) },
                    onEnsureLoaded = { viewModel.ensurePaneLoaded(tab.first) },
                )
            }
        }
    }
}

/** 单个分类页：独立列表状态，缓存优先，滑到哪页加载哪页。 */
@Composable
private fun CategoryPage(
    typeId: String?,
    pane: CategoryPaneState,
    layout: PosterLayout,
    posterSize: PosterSizeSpec,
    ratioCache: SnapshotStateMap<String, Float>,
    isActive: Boolean,
    onOpenDetail: (Long, String, String) -> Unit,
    onSearchVod: (String) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onEnsureLoaded: () -> Unit,
) {
    // 页面被组合出来（含滑动过程中的相邻页）就准备数据：先缓存，过期再联网
    LaunchedEffect(typeId) { onEnsureLoaded() }

    val gridState = rememberLazyGridState()
    val staggeredState = rememberLazyStaggeredGridState()
    val platformContext = LocalPlatformContext.current

    // 预取本页海报尺寸：瀑布流一开始就按最终高度排版，
    // 否则往上滑时旧卡片陆续变高，内容被不断推下去，看着就像永远滑不到顶
    LaunchedEffect(pane.items, layout) {
        if (layout != PosterLayout.Waterfall) return@LaunchedEffect
        val pending = pane.items.mapNotNull { it.pic }
            .filter { it.isNotBlank() && it !in ratioCache }
        if (pending.isEmpty()) return@LaunchedEffect
        val loader = SingletonImageLoader.get(platformContext)
        // 每批 4 个并发，避免一次发起几十个请求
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

    // 接近底部就续载。只有"用户正在滑动"或"内容还撑不满屏幕（滚不动）"时才触发：
    // 前者是正常的滚到底翻页，后者解决宽屏上一页正好铺满、列表无法滚动导致永远不加载的问题。
    // 如果只要接近底部就加载，列表会在用户停在底部时连续追加许多页，回顶就要滑很久。
    LaunchedEffect(layout, isActive) {
        if (!isActive) return@LaunchedEffect
        snapshotFlow {
            if (layout == PosterLayout.Waterfall) {
                LoadMoreSignal(
                    total = staggeredState.layoutInfo.totalItemsCount,
                    lastVisible = staggeredState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                    canScroll = staggeredState.canScrollForward,
                    scrolling = staggeredState.isScrollInProgress,
                )
            } else {
                LoadMoreSignal(
                    total = gridState.layoutInfo.totalItemsCount,
                    lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                    canScroll = gridState.canScrollForward,
                    scrolling = gridState.isScrollInProgress,
                )
            }
        }.collect { signal ->
            val nearEnd = signal.total > 0 && signal.lastVisible >= signal.total - 6
            if (nearEnd && (signal.scrolling || !signal.canScroll)) onLoadMore()
        }
    }

    when {
        pane.error != null && pane.items.isEmpty() -> ErrorState(pane.error!!, onRetry)

        // 还没有任何数据（缓存和网络都没回来）时显示转圈
        pane.items.isEmpty() && (pane.loading || pane.updatedAt == 0L) ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }

        pane.items.isEmpty() -> EmptyState("该分类下暂时没有内容")

        else -> BoxWithConstraints(Modifier.fillMaxSize()) {
            when (layout) {
                PosterLayout.Poster -> {
                    // 按屏宽决定列数：每列目标宽度由海报尺寸档位决定
                    val columns = (maxWidth.value / posterSize.posterWidth).toInt().coerceIn(2, 8)
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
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
                                onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                                onLongClick = { onSearchVod(vod.name) },
                            )
                        }
                        gridFooter(pane, onLoadMore)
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
                        items(pane.items, key = { "${it.sourceId}-${it.vodId}" }) { vod ->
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
                        gridFooter(pane, onLoadMore)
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
                        staggeredItems(
                            items = pane.items,
                            key = { "${it.sourceId}-${it.vodId}" },
                        ) { vod ->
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
                        if (pane.loadingMore) {
                            item(span = StaggeredGridItemSpan.FullLine) {
                                LoadingMoreIndicator()
                            }
                        }
                        if (pane.error != null && pane.items.isNotEmpty() && !pane.loadingMore) {
                            item(span = StaggeredGridItemSpan.FullLine) {
                                LoadMoreRetry(onLoadMore = onLoadMore)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 续载判断用的布局快照。 */
private data class LoadMoreSignal(
    val total: Int,
    val lastVisible: Int,
    val canScroll: Boolean,
    val scrolling: Boolean,
)

/** 网格底部：加载中 / 加载失败可点重试。 */
private fun LazyGridScope.gridFooter(pane: CategoryPaneState, onLoadMore: () -> Unit) {
    if (pane.loadingMore) {
        item(span = { GridItemSpan(maxLineSpan) }) { LoadingMoreIndicator() }
    }
    // 加载更多失败时给可点击的重试入口，否则滚到底会永远卡住
    if (pane.error != null && pane.items.isNotEmpty() && !pane.loadingMore) {
        item(span = { GridItemSpan(maxLineSpan) }) { LoadMoreRetry(onLoadMore) }
    }
}

@Composable
private fun LoadingMoreIndicator() {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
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
