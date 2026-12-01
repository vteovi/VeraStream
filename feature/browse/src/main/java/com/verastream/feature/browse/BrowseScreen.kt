package com.verastream.feature.browse

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CropLandscape
import androidx.compose.material.icons.filled.CropPortrait
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.ErrorState
import com.verastream.core.ui.component.PosterCard
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    title: String,
    onBack: () -> Unit,
    onOpenDetail: (sourceId: Long, vodId: String) -> Unit,
    viewModel: BrowseViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    val staggeredState = rememberLazyStaggeredGridState()
    val chipState = rememberLazyListState()
    val categories = state.categories
    var layout by rememberSaveable { mutableStateOf(BrowseLayout.Poster) }

    // 手势回调里要用到最新状态，避免重启 pointerInput 打断正在进行的滑动
    val latestState by rememberUpdatedState(state)
    val latestCategories by rememberUpdatedState(categories)

    // 接近底部就续载。这里盯的是"最后可见项下标"而不是滚动事件：
    // 宽屏上一页 10 条正好铺满屏幕、列表根本滚不动时，也能自动继续加载。
    LaunchedEffect(layout) {
        snapshotFlow {
            if (layout == BrowseLayout.Waterfall) {
                staggeredState.layoutInfo.totalItemsCount to
                    (staggeredState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1)
            } else {
                gridState.layoutInfo.totalItemsCount to
                    (gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1)
            }
        }.collect { (total, lastVisible) ->
            if (total > 0 && lastVisible >= total - 6) viewModel.loadMore()
        }
    }

    // 切换分类后：选中标签居中（LazyList 在首尾会自然夹在边缘），内容回到顶部
    LaunchedEffect(state.selectedTypeId, categories.size) {
        val index = categories.indexOfFirst { it.typeId == state.selectedTypeId }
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
                    // 依次切换：竖向海报 → 横向海报(16:10) → 瀑布流
                    IconButton(onClick = {
                        layout = when (layout) {
                            BrowseLayout.Poster -> BrowseLayout.Landscape
                            BrowseLayout.Landscape -> BrowseLayout.Waterfall
                            BrowseLayout.Waterfall -> BrowseLayout.Poster
                        }
                    }) {
                        Icon(
                            imageVector = when (layout) {
                                BrowseLayout.Poster -> Icons.Filled.CropPortrait
                                BrowseLayout.Landscape -> Icons.Filled.CropLandscape
                                BrowseLayout.Waterfall -> Icons.Filled.ViewStream
                            },
                            contentDescription = when (layout) {
                                BrowseLayout.Poster -> "当前竖向海报，点按切换横向海报"
                                BrowseLayout.Landscape -> "当前横向海报，点按切换瀑布流"
                                BrowseLayout.Waterfall -> "当前瀑布流，点按切换竖向海报"
                            },
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (categories.isNotEmpty()) {
                LazyRow(
                    state = chipState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(categories, key = { it.typeId }) { category ->
                        FilterChip(
                            selected = category.typeId == state.selectedTypeId,
                            onClick = { viewModel.selectCategory(category.typeId) },
                            label = { Text(category.name) },
                        )
                    }
                }
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // 内容区左右滑动切换分类。
                    // 在 Initial 阶段先判定方向：横向由这里消费（避免被列表竖向滚动抢走导致"滑了没反应"），
                    // 竖向则不消费，交给列表正常滚动。
                    .pointerInput(categories.size) {
                        if (categories.size < 2) return@pointerInput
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
                                        val list = latestCategories
                                        val current = list.indexOfFirst { it.typeId == latestState.selectedTypeId }
                                        val target = if (totalX < 0f) current + 1 else current - 1
                                        totalX = 0f
                                        if (current >= 0 && target in list.indices) {
                                            viewModel.selectCategory(list[target].typeId)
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
                                // 按屏宽决定列数：每列目标约 110dp，手机 3 列，平板/宽屏更多
                                val columns = (maxWidth.value / CARD_MIN_WIDTH_DP).toInt().coerceIn(3, 8)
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
                                val columns = (maxWidth.value / LANDSCAPE_MIN_WIDTH_DP).toInt().coerceIn(2, 5)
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
                                val columns = (maxWidth.value / WATERFALL_MIN_WIDTH_DP).toInt().coerceIn(2, 6)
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
                                        PosterCard(
                                            title = vod.name,
                                            posterUrl = vod.pic,
                                            subtitle = vod.remarks,
                                            width = null,
                                            modifier = Modifier.fillMaxWidth(),
                                            // 用固定的几档比例制造错落感，裁剪不变形
                                            aspectRatio = waterfallRatios[abs(vod.vodId.hashCode()) % waterfallRatios.size],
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

/** 自适应列数时每列的目标宽度（dp）。 */
private const val CARD_MIN_WIDTH_DP = 110f

/** 横向海报每列的目标宽度（dp），比例固定 16:10。 */
private const val LANDSCAPE_MIN_WIDTH_DP = 210f

/** 瀑布流每列的目标宽度（dp）。 */
private const val WATERFALL_MIN_WIDTH_DP = 130f

/** 分类页的展示方式。 */
private enum class BrowseLayout { Poster, Landscape, Waterfall }

/** 瀑布流用几档不同的图片宽高比制造错落感（裁剪不变形）。 */
private val waterfallRatios = listOf(0.62f, 2f / 3f, 0.72f, 0.78f)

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
