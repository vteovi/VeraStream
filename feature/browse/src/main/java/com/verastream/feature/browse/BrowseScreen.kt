package com.verastream.feature.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.ErrorState
import com.verastream.core.ui.component.PosterCard
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowseScreen(
    title: String,
    onBack: () -> Unit,
    onOpenDetail: (sourceId: Long, vodId: String) -> Unit,
    onOpenSearch: () -> Unit,
    viewModel: BrowseViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    val staggeredState = rememberLazyStaggeredGridState()
    val chipState = rememberLazyListState()
    val categories = state.categories
    // 显示模式按源记忆，从设置里读回来
    val layout = BrowseLayout.entries.firstOrNull { it.name == state.layout } ?: BrowseLayout.Poster
    var showSizeMenu by remember { mutableStateOf(false) }
    // 海报尺寸持久化在设置里，换分类/重进应用都沿用
    val posterSize = PosterSize.entries.firstOrNull { it.name == state.posterSize } ?: PosterSize.Small
    // 瀑布流用的图片宽高比缓存（按图片地址），避免卡片滚到眼前时才开始变高
    val ratioCache = remember { mutableStateMapOf<String, Float>() }
    val platformContext = LocalPlatformContext.current

    // 预取本页海报尺寸：瀑布流一开始就按最终高度排版，
    // 否则往上滑时旧卡片陆续变高，内容被不断推下去，看着就像永远滑不到顶
    LaunchedEffect(state.items, layout) {
        if (layout != BrowseLayout.Waterfall) return@LaunchedEffect
        val pending = state.items.mapNotNull { it.pic }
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
    // 标签栏最前面固定有"最新"（不带分类参数），后面才是源返回的分类
    val tabs = remember(categories) {
        listOf<Pair<String?, String>>(null to "最新") + categories.map { it.typeId to it.name }
    }

    // 手势回调里要用到最新状态，避免重启 pointerInput 打断正在进行的滑动
    val latestState by rememberUpdatedState(state)
    val latestTabs by rememberUpdatedState(tabs)

    // 接近底部就续载。只有"用户正在滑动"或"内容还撑不满屏幕（滚不动）"时才触发：
    // 前者是正常的滚到底翻页，后者解决宽屏上一页正好铺满、列表无法滚动导致永远不加载的问题。
    // 如果只要接近底部就加载，列表会在用户停在底部时连续追加许多页，回顶就要滑很久。
    LaunchedEffect(layout) {
        snapshotFlow {
            if (layout == BrowseLayout.Waterfall) {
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
            if (nearEnd && (signal.scrolling || !signal.canScroll)) viewModel.loadMore()
        }
    }

    // 切换分类后：选中标签居中（LazyList 在首尾会自然夹在边缘），内容回到顶部。
    // 从详情页返回时不会触发（token 已消费），列表位置由 rememberSaveable 自动恢复。
    LaunchedEffect(state.selectedTypeId) {
        if (!viewModel.consumeScrollReset()) return@LaunchedEffect
        val index = tabs.indexOfFirst { it.first == state.selectedTypeId }
        if (index < 0) return@LaunchedEffect
        if (chipState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            chipState.animateScrollToItem(index)
        }
        val layout = chipState.layoutInfo
        val info = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (info != null) {
            val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
            val delta = info.offset + info.size / 2f - viewportCenter
            if (abs(delta) > 1f) chipState.animateScrollBy(delta)
        }
        gridState.scrollToItem(0)
        staggeredState.scrollToItem(0)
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
                                                BrowseLayout.Poster -> BrowseLayout.Landscape
                                                BrowseLayout.Landscape -> BrowseLayout.Waterfall
                                                BrowseLayout.Waterfall -> BrowseLayout.Poster
                                            }.name,
                                        )
                                    },
                                    onLongClick = { showSizeMenu = true },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = when (layout) {
                                    BrowseLayout.Poster -> Icons.Filled.CropPortrait
                                    BrowseLayout.Landscape -> Icons.Filled.CropLandscape
                                    BrowseLayout.Waterfall -> Icons.Filled.ViewStream
                                },
                                contentDescription = when (layout) {
                                    BrowseLayout.Poster -> "当前竖向海报，点按切换横向海报，长按设置海报尺寸"
                                    BrowseLayout.Landscape -> "当前横向海报，点按切换瀑布流，长按设置海报尺寸"
                                    BrowseLayout.Waterfall -> "当前瀑布流，点按切换竖向海报，长按设置海报尺寸"
                                },
                            )
                        }
                        DropdownMenu(
                            expanded = showSizeMenu,
                            onDismissRequest = { showSizeMenu = false },
                        ) {
                            PosterSize.entries.forEach { size ->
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
                        onClick = { viewModel.selectCategory(tab.first) },
                        label = { Text(tab.second) },
                    )
                }
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // 内容区左右滑动切换分类。
                    // 在 Initial 阶段先判定方向：横向由这里消费（避免被列表竖向滚动抢走导致"滑了没反应"），
                    // 竖向则不消费，交给列表正常滚动。
                    .pointerInput(tabs.size) {
                        if (tabs.size < 2) return@pointerInput
                        val slop = viewConfiguration.touchSlop * 1.5f
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial,
                            )
                            var totalX = 0f
                            var totalY = 0f
                            var horizontal = false
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                totalX += change.positionChange().x
                                totalY += change.positionChange().y
                                if (!horizontal) {
                                    // 横向只要不明显弱于竖向就接管：起手抖动、斜着滑都能正常切
                                    if (abs(totalX) > slop && abs(totalX) >= abs(totalY) * 0.8f) {
                                        horizontal = true
                                    } else if (abs(totalY) > slop * 2f && abs(totalY) > abs(totalX)) {
                                        // 竖向非常明确才让给列表，避免误杀横向手势
                                        break
                                    }
                                }
                                if (horizontal) {
                                    change.consume()
                                    if (abs(totalX) >= size.width * SWIPE_THRESHOLD_FRACTION) {
                                        val list = latestTabs
                                        val current = list.indexOfFirst { it.first == latestState.selectedTypeId }
                                        val target = if (totalX < 0f) current + 1 else current - 1
                                        totalX = 0f
                                        if (current >= 0 && target in list.indices) {
                                            viewModel.selectCategory(list[target].first)
                                        }
                                    }
                                }
                            }
                        }
                    },
            ) {
                when {
                    state.error != null && state.items.isEmpty() ->
                        ErrorState(state.error!!, viewModel::retry)

                    state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }

                    state.items.isEmpty() -> EmptyState("该分类下暂时没有内容")

                    else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                        when (layout) {
                            BrowseLayout.Poster -> {
                                // 按屏宽决定列数：每列目标宽度由海报尺寸档位决定
                                val columns = (maxWidth.value / posterSize.posterWidth).toInt().coerceIn(2, 8)
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(columns),
                                    state = gridState,
                                    contentPadding = PaddingValues(16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    items(state.items, key = { "${it.sourceId}-${it.vodId}" }) { vod ->
                                        PosterCard(
                                            title = vod.name,
                                            posterUrl = vod.pic,
                                            subtitle = vod.remarks,
                                            width = null,
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = { onOpenDetail(vod.sourceId, vod.vodId) },
                                        )
                                    }
                                    gridFooter(state, viewModel::loadMore)
                                }
                            }

                            BrowseLayout.Landscape -> {
                                val columns = (maxWidth.value / posterSize.landscapeWidth).toInt().coerceIn(1, 5)
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(columns),
                                    state = gridState,
                                    contentPadding = PaddingValues(16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    items(state.items, key = { "${it.sourceId}-${it.vodId}" }) { vod ->
                                        PosterCard(
                                            title = vod.name,
                                            posterUrl = vod.pic,
                                            subtitle = vod.remarks,
                                            width = null,
                                            modifier = Modifier.fillMaxWidth(),
                                            aspectRatio = 16f / 10f,
                                            onClick = { onOpenDetail(vod.sourceId, vod.vodId) },
                                        )
                                    }
                                    gridFooter(state, viewModel::loadMore)
                                }
                            }

                            BrowseLayout.Waterfall -> {
                                val columns = (maxWidth.value / posterSize.waterfallWidth).toInt().coerceIn(1, 6)
                                LazyVerticalStaggeredGrid(
                                    columns = StaggeredGridCells.Fixed(columns),
                                    state = staggeredState,
                                    contentPadding = PaddingValues(16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalItemSpacing = 14.dp,
                                ) {
                                    staggeredItems(
                                        items = state.items,
                                        key = { "${it.sourceId}-${it.vodId}" },
                                    ) { vod ->
                                        WaterfallCard(
                                            title = vod.name,
                                            posterUrl = vod.pic,
                                            subtitle = vod.remarks,
                                            ratio = ratioCache[vod.pic.orEmpty()],
                                            onRatioResolved = { resolved ->
                                                val key = vod.pic.orEmpty()
                                                if (key.isNotEmpty()) ratioCache[key] = resolved
                                            },
                                            onClick = { onOpenDetail(vod.sourceId, vod.vodId) },
                                        )
                                    }
                                    if (state.loadingMore) {
                                        item(span = StaggeredGridItemSpan.FullLine) {
                                            LoadingMoreIndicator()
                                        }
                                    }
                                    if (state.error != null && state.items.isNotEmpty() && !state.loadingMore) {
                                        item(span = StaggeredGridItemSpan.FullLine) {
                                            LoadMoreRetry(onLoadMore = viewModel::loadMore)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 左右滑动超过屏幕宽度的这个比例才切换分类，避免误触；0.15 约为一节拇指的自然滑动距离。 */
private const val SWIPE_THRESHOLD_FRACTION = 0.15f

/** 分类页的展示方式。 */
private enum class BrowseLayout { Poster, Landscape, Waterfall }

/** 续载判断用的布局快照。 */
private data class LoadMoreSignal(
    val total: Int,
    val lastVisible: Int,
    val canScroll: Boolean,
    val scrolling: Boolean,
)

/** 海报尺寸档位：每列目标宽度随之变化，列数按屏宽自动换算。 */
private enum class PosterSize(
    val label: String,
    val posterWidth: Float,
    val landscapeWidth: Float,
    val waterfallWidth: Float,
) {
    Small("小", 110f, 210f, 130f),
    Medium("中", 150f, 280f, 175f),
    Large("大", 200f, 360f, 230f),
}

/**
 * 瀑布流卡片：图片按真实比例展示、不裁剪，图片高度自然不同形成错落。
 * [ratio] 是提前取好的宽高比：尽量一开始就按最终高度排版，
 * 否则卡片滚到眼前才变高，会把上面的内容不断往下推，出现"怎么滑都到不了顶"。
 */
@Composable
private fun WaterfallCard(
    title: String,
    posterUrl: String?,
    subtitle: String?,
    ratio: Float?,
    onRatioResolved: (Float) -> Unit,
    onClick: () -> Unit,
) {
    val painter = rememberAsyncImagePainter(model = posterUrl)
    val intrinsic = painter.intrinsicSize
    val measured = if (intrinsic.isSpecified && intrinsic.width > 0f && intrinsic.height > 0f) {
        intrinsic.width / intrinsic.height
    } else {
        null
    }
    // 预取没命中时，用真实加载到的尺寸兜底并记进缓存，下次不再变
    LaunchedEffect(measured) {
        if (ratio == null && measured != null) onRatioResolved(measured)
    }
    val effective = ratio ?: measured ?: (2f / 3f)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(effective)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Image(
                painter = painter,
                contentDescription = title,
                // 容器比例与图片一致，Crop 实际等同于完整展示
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 网格底部：加载中 / 加载失败可点重试。 */
private fun LazyGridScope.gridFooter(state: BrowseUiState, onLoadMore: () -> Unit) {
    if (state.loadingMore) {
        item(span = { GridItemSpan(maxLineSpan) }) { LoadingMoreIndicator() }
    }
    // 加载更多失败时给可点击的重试入口，否则滚到底会永远卡住
    if (state.error != null && state.items.isNotEmpty() && !state.loadingMore) {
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
