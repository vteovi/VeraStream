package com.verastream.feature.browse

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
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
    val chipState = rememberLazyListState()
    val categories = state.categories

    // 手势回调里要用到最新状态，避免重启 pointerInput 打断正在进行的滑动
    val latestState by rememberUpdatedState(state)
    val latestCategories by rememberUpdatedState(categories)

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = gridState.layoutInfo.totalItemsCount
            total > 0 && lastVisible >= total - 6
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadMore()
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
                    // 内容区左右滑动切换分类（每越过阈值切一个）
                    .pointerInput(categories.size) {
                        if (categories.size < 2) return@pointerInput
                        var accumulated = 0f
                        val threshold = size.width * SWIPE_THRESHOLD_FRACTION
                        detectHorizontalDragGestures(
                            onDragEnd = { accumulated = 0f },
                            onDragCancel = { accumulated = 0f },
                        ) { change, dragAmount ->
                            change.consume()
                            accumulated += dragAmount
                            if (abs(accumulated) >= threshold) {
                                val list = latestCategories
                                val current = list.indexOfFirst { it.typeId == latestState.selectedTypeId }
                                val target = if (accumulated < 0) current + 1 else current - 1
                                accumulated = 0f
                                if (current >= 0 && target in list.indices) {
                                    viewModel.selectCategory(list[target].typeId)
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

                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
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
                                width = 100.dp,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { onOpenDetail(vod.sourceId, vod.vodId) },
                            )
                        }

                        if (state.loadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 左右滑动超过屏幕宽度的这个比例才切换分类，避免误触。 */
private const val SWIPE_THRESHOLD_FRACTION = 0.25f
