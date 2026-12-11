package com.verastream.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verastream.core.model.SearchGroup
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.PosterCard
import com.verastream.core.ui.component.PosterLayout
import com.verastream.core.ui.component.PosterSizeSpec
import com.verastream.core.ui.component.WaterfallPosterCard
import com.verastream.core.ui.component.toDisplayText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onOpenDetail: (sourceId: Long, vodId: String, title: String) -> Unit,
    /** 长按海报：按片名去全站聚合搜索。 */
    onSearchVod: (String) -> Unit,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    // 每次发起新搜索都从顶部开始展示，不沿用上一次的滚动位置
    LaunchedEffect(state.searching) {
        if (state.searching) listState.scrollToItem(0)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    TextField(
                        value = state.query,
                        onValueChange = viewModel::onQueryChange,
                        placeholder = {
                            Text(
                                when (state.scope) {
                                    SearchScope.CURRENT ->
                                        "在「${state.currentSourceName ?: "当前站点"}」中搜索"

                                    SearchScope.LIBRARY -> "在收藏和历史中搜索"
                                    SearchScope.ALL -> "搜索影片"
                                },
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            viewModel.submit()
                            keyboard?.hide()
                        }),
                        trailingIcon = {
                            if (state.query.isNotEmpty()) {
                                IconButton(onClick = viewModel::clear) {
                                    Icon(Icons.Filled.Close, contentDescription = "清空")
                                }
                            }
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        ),
                    )
                },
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
            SearchScopeRow(
                scope = state.scope,
                canSearchCurrent = state.currentSourceId != null,
                onSelect = viewModel::setScope,
            )
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    state.query.isBlank() -> SearchHistory(
                        history = state.history,
                        scope = state.scope,
                        onPick = viewModel::useKeyword,
                        onClear = viewModel::clearHistory,
                    )

                    state.searching && state.groups.isEmpty() -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }

                    // 输入了但还没按回车：提示用户，不提前请求
                    !state.searched && state.groups.isEmpty() -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "输入完成后按回车开始搜索",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    state.groups.isEmpty() -> EmptyState("没有找到相关内容")

                    // 本站搜索：单站点结果沿用该源的海报展示方式，滑到底自动加载下一页
                    state.scopedToSource -> ScopedSearchResults(
                        group = state.groups.first(),
                        layout = PosterLayout.fromName(state.layout),
                        posterSize = PosterSizeSpec.fromName(state.posterSize),
                        loadingMore = state.loadingMore,
                        hasMorePages = state.page < state.pageCount,
                        onOpenDetail = onOpenDetail, onSearchVod = onSearchVod,
                        onLoadMore = viewModel::loadMore,
                    )

                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(state.groups, key = { it.sourceId }) { group ->
                            SearchGroupSection(group, onOpenDetail, onSearchVod)
                        }
                        if (state.searching) {
                            item {
                                Box(
                                    Modifier.fillMaxWidth().padding(16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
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

/** 搜索范围：全部站点 / 当前站点 / 收藏和历史。 */
@Composable
private fun SearchScopeRow(
    scope: SearchScope,
    canSearchCurrent: Boolean,
    onSelect: (SearchScope) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = scope == SearchScope.ALL,
                onClick = { onSelect(SearchScope.ALL) },
                label = { Text("全部站点") },
            )
        }
        item {
            FilterChip(
                selected = scope == SearchScope.CURRENT,
                onClick = { onSelect(SearchScope.CURRENT) },
                enabled = canSearchCurrent,
                label = { Text("当前站点") },
            )
        }
        item {
            FilterChip(
                selected = scope == SearchScope.LIBRARY,
                onClick = { onSelect(SearchScope.LIBRARY) },
                label = { Text("收藏和历史") },
            )
        }
    }
}

@Composable
private fun ScopedSearchResults(
    group: SearchGroup,
    layout: PosterLayout,
    posterSize: PosterSizeSpec,
    loadingMore: Boolean,
    hasMorePages: Boolean,
    onOpenDetail: (Long, String, String) -> Unit,
    onSearchVod: (String) -> Unit,
    onLoadMore: () -> Unit,
) {
    val error = group.error
    if (error != null && group.hits.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                text = error.toDisplayText(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    if (group.hits.isEmpty()) {
        EmptyState("没有找到相关内容")
        return
    }

    val gridState = rememberLazyGridState()
    val staggeredState = rememberLazyStaggeredGridState()
    // 瀑布流按图片地址缓存真实宽高比，避免卡片滚到眼前才开始变高
    val ratioCache = remember { mutableStateMapOf<String, Float>() }

    // 滑到接近底部时提前加载下一页（离开底部还有 6 个时开始请求，滚动不会停顿）
    LaunchedEffect(layout, group.hits.size) {
        snapshotFlow {
            when (layout) {
                PosterLayout.Waterfall ->
                    staggeredState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0

                else -> gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            }
        }.collect { lastVisible ->
            if (lastVisible >= group.hits.lastIndex - 6) onLoadMore()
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
                    gridItems(group.hits, key = { it.vodId }) { vod ->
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
                    scopedFooter(loadingMore, hasMorePages)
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
                    gridItems(group.hits, key = { it.vodId }) { vod ->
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
                    scopedFooter(loadingMore, hasMorePages)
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
                    staggeredItems(items = group.hits, key = { it.vodId }) { vod ->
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
                    if (loadingMore) {
                        item(span = StaggeredGridItemSpan.FullLine) { ScopedLoadingRow() }
                    } else if (!hasMorePages) {
                        item(span = StaggeredGridItemSpan.FullLine) { ScopedNoMoreRow() }
                    }
                }
            }
        }
    }
}

/** 网格底部：加载中 / 已到最后一页。 */
private fun LazyGridScope.scopedFooter(loadingMore: Boolean, hasMorePages: Boolean) {
    if (loadingMore) {
        item(span = { GridItemSpan(maxLineSpan) }) { ScopedLoadingRow() }
    } else if (!hasMorePages) {
        item(span = { GridItemSpan(maxLineSpan) }) { ScopedNoMoreRow() }
    }
}

@Composable
private fun ScopedLoadingRow() {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ScopedNoMoreRow() {
    Text(
        text = "没有更多了",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    )
}

@Composable
private fun SearchHistory(
    history: List<String>,
    scope: SearchScope,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "搜索历史",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            if (history.isNotEmpty()) {
                IconButton(onClick = onClear) {
                    Icon(Icons.Filled.Close, contentDescription = "清空历史")
                }
            }
        }
        if (history.isEmpty()) {
            Text(
                text = when (scope) {
                    SearchScope.CURRENT -> "输入片名在本站内搜索"
                    SearchScope.LIBRARY -> "输入片名在收藏和历史中搜索"
                    SearchScope.ALL -> "输入片名开始多源聚合搜索"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(history, key = { it }) { keyword ->
                    SuggestionChip(onClick = { onPick(keyword) }, label = { Text(keyword) })
                }
            }
        }
    }
}

@Composable
private fun SearchGroupSection(
    group: SearchGroup,
    onOpenDetail: (Long, String, String) -> Unit,
    onSearchVod: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = group.sourceName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            val error = group.error
            Text(
                text = when {
                    error != null -> error.toDisplayText()
                    group.hits.isEmpty() -> "无结果"
                    else -> "${group.hits.size} 个结果"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (error != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        if (group.hits.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(group.hits, key = { "${it.sourceId}_${it.vodId}" }) { vod ->
                    PosterCard(
                        title = vod.name,
                        posterUrl = vod.pic,
                        subtitle = vod.remarks ?: vod.year,
                        onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                        onLongClick = { onSearchVod(vod.name) },
                    )
                }
            }
        }
    }
}
