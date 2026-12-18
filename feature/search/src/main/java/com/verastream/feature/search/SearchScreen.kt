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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropLandscape
import androidx.compose.material.icons.filled.CropPortrait
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (state.query.isNotEmpty()) {
                                    IconButton(onClick = viewModel::clear) {
                                        Icon(Icons.Filled.Close, contentDescription = "清空")
                                    }
                                }
                                // 显式搜索按钮：以前只能靠键盘回车发起搜索
                                IconButton(
                                    onClick = {
                                        viewModel.submit()
                                        keyboard?.hide()
                                    },
                                    enabled = state.query.isNotBlank(),
                                ) {
                                    Icon(Icons.Filled.Search, contentDescription = "搜索")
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
                actions = {
                    // 与单源首页 / 分类页一致的显示模式按钮：点按循环切换，长按选海报尺寸
                    SearchLayoutButton(
                        current = if (state.scopedToSource) state.layout else state.searchLayout,
                        groupedAvailable = !state.scopedToSource,
                        posterSize = PosterSizeSpec.fromName(state.posterSize),
                        onCycle = viewModel::setLayout,
                        onPickSize = viewModel::setPosterSize,
                    )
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
            // 聚合搜索的结果条：告诉用户搜了几个站、每站取到多少、还能不能再往后翻
            if (state.searched && state.groups.isNotEmpty() &&
                (state.scope == SearchScope.ALL || state.scopedToSource)
            ) {
                SearchResultBar(
                    state = state,
                    onSearchAll = viewModel::searchAllSources,
                    onLoadMore = viewModel::loadMoreAll,
                )
            }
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

                    // 输入了但还没发起搜索：提示用户，不提前请求
                    !state.searched && state.groups.isEmpty() -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "输入完成后点搜索按钮或按回车开始搜索",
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

                    // 聚合搜索切到海报 / 瀑布流时，各站结果合成一列展示
                    state.searchView != SearchView.Grouped -> AggregateSearchResults(
                        groups = state.groups,
                        view = state.searchView,
                        posterSize = PosterSizeSpec.fromName(state.posterSize),
                        loadingMore = state.loadingMoreAll,
                        hasMorePages = state.hasMoreAllPages,
                        onOpenDetail = onOpenDetail,
                        onSearchVod = onSearchVod,
                        onLoadMore = viewModel::loadMoreAll,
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

/** 搜索结果展示方式：聚合搜索多一档「分组横排」，其余三档与分类页一致。 */
private enum class SearchView(val value: String) {
    Grouped("List"),
    Poster("Poster"),
    Landscape("Landscape"),
    Waterfall("Waterfall"),
    ;

    fun next(groupedAvailable: Boolean): SearchView = when (this) {
        Grouped -> Poster
        Poster -> Landscape
        Landscape -> Waterfall
        Waterfall -> if (groupedAvailable) Grouped else Poster
    }
}

/** 当前该用哪种展示方式：本站搜索跟随该源在分类页的设置。 */
private val SearchUiState.searchView: SearchView
    get() = if (scopedToSource) {
        when (PosterLayout.fromName(layout)) {
            PosterLayout.Poster -> SearchView.Poster
            PosterLayout.Landscape -> SearchView.Landscape
            PosterLayout.Waterfall -> SearchView.Waterfall
        }
    } else {
        SearchView.entries.firstOrNull { it.value == searchLayout } ?: SearchView.Grouped
    }

/** 显示模式按钮：点按循环切换（分组 → 竖版 → 横向 → 瀑布流），长按选海报尺寸。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchLayoutButton(
    current: String,
    groupedAvailable: Boolean,
    posterSize: PosterSizeSpec,
    onCycle: (String) -> Unit,
    onPickSize: (String) -> Unit,
) {
    val view = SearchView.entries.firstOrNull { it.value == current }
        ?: if (groupedAvailable) SearchView.Grouped else SearchView.Poster
    var showSizeMenu by remember { mutableStateOf(false) }

    Box {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .combinedClickable(
                    onClick = { onCycle(view.next(groupedAvailable).value) },
                    onLongClick = { showSizeMenu = true },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when (view) {
                    SearchView.Grouped -> Icons.AutoMirrored.Filled.ViewList
                    SearchView.Poster -> Icons.Filled.CropPortrait
                    SearchView.Landscape -> Icons.Filled.CropLandscape
                    SearchView.Waterfall -> Icons.Filled.ViewStream
                },
                contentDescription = when (view) {
                    SearchView.Grouped -> "当前分组横排，点按切换竖向海报，长按设置海报尺寸"
                    SearchView.Poster -> "当前竖向海报，点按切换横向海报，长按设置海报尺寸"
                    SearchView.Landscape -> "当前横向海报，点按切换瀑布流，长按设置海报尺寸"
                    SearchView.Waterfall -> "当前瀑布流，点按切换分组横排，长按设置海报尺寸"
                },
            )
        }
        DropdownMenu(expanded = showSizeMenu, onDismissRequest = { showSizeMenu = false }) {
            PosterSizeSpec.entries.forEach { size ->
                DropdownMenuItem(
                    text = { Text("海报尺寸 ${size.label}") },
                    trailingIcon = {
                        if (size == posterSize) Icon(Icons.Filled.Check, contentDescription = "已选中")
                    },
                    onClick = {
                        onPickSize(size.name)
                        showSizeMenu = false
                    },
                )
            }
        }
    }
}

/** 结果条：搜了几个站、用了多少上限、还能不能继续翻页。 */
@Composable
private fun SearchResultBar(
    state: SearchUiState,
    onSearchAll: () -> Unit,
    onLoadMore: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (state.scopedToSource) {
                val hits = state.groups.firstOrNull()?.hits?.size ?: 0
                "已显示 $hits 条 · 第 ${state.page}/${state.pageCount} 页"
            } else {
                buildString {
                    append("已搜 ${state.groups.size} 个站点")
                    if (state.hasUnsearchedSources) {
                        append("（共 ${state.totalSources} 个，本次上限 ${state.activeLimit}）")
                    }
                    append(" · 每站一次一页")
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (!state.scopedToSource && state.hasUnsearchedSources) {
            TextButton(onClick = onSearchAll) { Text("搜全部") }
        }
        if (!state.scopedToSource && state.hasMoreAllPages) {
            TextButton(onClick = onLoadMore, enabled = !state.loadingMoreAll) {
                Text(if (state.loadingMoreAll) "加载中…" else "更多")
            }
        }
    }
}

/** 海报卡片副标题：站点名 + 备注，聚合视图里能一眼看出这条来自哪个源。 */
private fun subtitleOf(sourceName: String, remarks: String?): String =
    if (remarks.isNullOrBlank()) sourceName else "$sourceName · $remarks"

/** 聚合结果合并展示：各站的搜索结果按完成顺序拼成一列，同站同片只留一条。 */
@Composable
private fun AggregateSearchResults(
    groups: List<SearchGroup>,
    view: SearchView,
    posterSize: PosterSizeSpec,
    loadingMore: Boolean,
    hasMorePages: Boolean,
    onOpenDetail: (Long, String, String) -> Unit,
    onSearchVod: (String) -> Unit,
    onLoadMore: () -> Unit,
) {
    val entries = remember(groups) {
        groups.flatMap { group -> group.hits.map { group.sourceName to it } }
            .distinctBy { (_, vod) -> vod.sourceId to vod.vodId }
    }
    val gridState = rememberLazyGridState()
    val staggeredState = rememberLazyStaggeredGridState()
    val ratioCache = remember { mutableStateMapOf<String, Float>() }

    // 滑到接近底部时提前翻下一页，滚动不会停顿
    LaunchedEffect(view, entries.size) {
        snapshotFlow {
            when (view) {
                SearchView.Waterfall ->
                    staggeredState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0

                else -> gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            }
        }.collect { lastVisible ->
            if (hasMorePages && lastVisible >= entries.lastIndex - 6) onLoadMore()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        when (view) {
            SearchView.Poster -> {
                val columns = (maxWidth.value / posterSize.posterWidth).toInt().coerceIn(2, 8)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    gridItems(entries, key = { (_, vod) -> "${vod.sourceId}_${vod.vodId}" }) { entry ->
                        val (sourceName, vod) = entry
                        PosterCard(
                            title = vod.name,
                            posterUrl = vod.pic,
                            subtitle = subtitleOf(sourceName, vod.remarks),
                            width = null,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                            onLongClick = { onSearchVod(vod.name) },
                        )
                    }
                    aggregateFooter(loadingMore, hasMorePages, onLoadMore)
                }
            }

            SearchView.Landscape -> {
                val columns = (maxWidth.value / posterSize.landscapeWidth).toInt().coerceIn(1, 5)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    gridItems(entries, key = { (_, vod) -> "${vod.sourceId}_${vod.vodId}" }) { entry ->
                        val (sourceName, vod) = entry
                        PosterCard(
                            title = vod.name,
                            posterUrl = vod.pic,
                            subtitle = subtitleOf(sourceName, vod.remarks),
                            width = null,
                            modifier = Modifier.fillMaxWidth(),
                            aspectRatio = 16f / 10f,
                            onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                            onLongClick = { onSearchVod(vod.name) },
                        )
                    }
                    aggregateFooter(loadingMore, hasMorePages, onLoadMore)
                }
            }

            SearchView.Waterfall -> {
                val columns = (maxWidth.value / posterSize.waterfallWidth).toInt().coerceIn(1, 6)
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(columns),
                    state = staggeredState,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalItemSpacing = 14.dp,
                ) {
                    staggeredItems(
                        items = entries,
                        key = { (_, vod) -> "${vod.sourceId}_${vod.vodId}" },
                    ) { entry ->
                        val (sourceName, vod) = entry
                        WaterfallPosterCard(
                            title = vod.name,
                            posterUrl = vod.pic,
                            subtitle = subtitleOf(sourceName, vod.remarks),
                            ratio = ratioCache[vod.pic.orEmpty()],
                            onRatioResolved = { resolved ->
                                val key = vod.pic.orEmpty()
                                if (key.isNotEmpty()) ratioCache[key] = resolved
                            },
                            onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                            onLongClick = { onSearchVod(vod.name) },
                        )
                    }
                    item(span = StaggeredGridItemSpan.FullLine) {
                        AggregateFooterRow(loadingMore, hasMorePages, onLoadMore)
                    }
                }
            }

            SearchView.Grouped -> Unit
        }
    }
}

private fun LazyGridScope.aggregateFooter(
    loadingMore: Boolean,
    hasMorePages: Boolean,
    onLoadMore: () -> Unit,
) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        AggregateFooterRow(loadingMore, hasMorePages, onLoadMore)
    }
}

@Composable
private fun AggregateFooterRow(
    loadingMore: Boolean,
    hasMorePages: Boolean,
    onLoadMore: () -> Unit,
) {
    when {
        loadingMore -> ScopedLoadingRow()
        hasMorePages -> Box(
            Modifier.fillMaxWidth().padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            TextButton(onClick = onLoadMore) { Text("加载更多结果") }
        }

        else -> ScopedNoMoreRow()
    }
}
