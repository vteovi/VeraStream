package com.verastream.feature.library

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.CropLandscape
import androidx.compose.material.icons.filled.CropPortrait
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verastream.core.common.formatPlaybackPosition
import com.verastream.core.model.Favorite
import com.verastream.core.model.WatchHistoryEntry
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.PosterCard
import kotlin.math.abs

/** 左右滑动超过屏宽这个比例才切换"收藏 / 历史"，避免误触。 */
private const val TAB_SWIPE_THRESHOLD_FRACTION = 0.15f

/**
 * 收藏与历史的展示方式：竖版海报网格、横版海报网格、紧凑列表。
 * 与单源首页 / 分类页 / 搜索页的切换按钮同一套交互，点按循环。
 */
private enum class LibraryView(val label: String) {
    Poster("竖版海报"),
    Landscape("横版海报"),
    List("列表"),
    ;

    fun next(): LibraryView = entries[(ordinal + 1) % entries.size]

    companion object {
        /** rememberSaveable 只认可序列化的值，存枚举名。 */
        fun fromName(name: String?): LibraryView =
            entries.firstOrNull { it.name == name } ?: Poster
    }
}

/** 等待二次确认的移除目标。 */
private sealed interface PendingRemoval {
    val sourceId: Long
    val vodId: String
    val name: String

    data class Favorite(
        override val sourceId: Long,
        override val vodId: String,
        override val name: String,
    ) : PendingRemoval

    data class History(
        override val sourceId: Long,
        override val vodId: String,
        override val name: String,
    ) : PendingRemoval
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onBack: () -> Unit,
    onOpenDetail: (sourceId: Long, vodId: String, title: String) -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    // 展示方式：竖版海报 / 横版海报 / 列表，切 tab 与转屏都保留
    var libraryViewName by rememberSaveable { mutableStateOf(LibraryView.Poster.name) }
    val libraryView = LibraryView.fromName(libraryViewName)
    // 长按后先弹确认框，确认了才真正删除，避免误触丢数据
    var pendingRemoval by remember { mutableStateOf<PendingRemoval?>(null) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("收藏与历史") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        LibraryViewButton(
                            current = libraryView,
                            onCycle = { libraryViewName = it.next().name },
                        )
                        if (tab == 1 && state.history.isNotEmpty()) {
                            IconButton(onClick = viewModel::clearHistory) {
                                Icon(Icons.Filled.Delete, contentDescription = "清空历史")
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
                TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                    Tab(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        text = { Text("收藏 (${state.favorites.size})") },
                    )
                    Tab(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        text = { Text("历史 (${state.history.size})") },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                // 左右滑动在"收藏 / 历史"之间切换；竖向滚动仍交给列表
                .pointerInput(Unit) {
                    var dragX = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dragX = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragX += dragAmount
                        },
                        onDragEnd = {
                            if (abs(dragX) >= size.width * TAB_SWIPE_THRESHOLD_FRACTION) {
                                tab = if (dragX < 0f) 1 else 0
                            }
                        },
                    )
                },
        ) {
            if (tab == 0) {
                if (state.favorites.isEmpty()) {
                    EmptyState("还没有收藏任何影片")
                } else {
                    FavoriteCollection(
                        view = libraryView,
                        favorites = state.favorites,
                        onClick = { onOpenDetail(it.sourceId, it.vodId, it.vodName) },
                        onLongClick = { favorite ->
                            pendingRemoval = PendingRemoval.Favorite(
                                sourceId = favorite.sourceId,
                                vodId = favorite.vodId,
                                name = favorite.vodName,
                            )
                        },
                    )
                }
            } else {
                if (state.history.isEmpty()) {
                    EmptyState("还没有观看记录")
                } else {
                    HistoryCollection(
                        view = libraryView,
                        history = state.history,
                        onClick = { onOpenDetail(it.sourceId, it.vodId, it.vodName) },
                        onLongClick = { entry ->
                            pendingRemoval = PendingRemoval.History(
                                sourceId = entry.sourceId,
                                vodId = entry.vodId,
                                name = entry.vodName,
                            )
                        },
                    )
                }
            }
        }
    }

    val removal = pendingRemoval
    if (removal != null) {
        val isFavorite = removal is PendingRemoval.Favorite
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(if (isFavorite) "移除收藏" else "删除观看记录") },
            text = {
                Text(
                    if (isFavorite) {
                        "确定要移除《${removal.name}》吗？"
                    } else {
                        "确定要删除《${removal.name}》的观看记录吗？删除后无法恢复。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (removal) {
                            is PendingRemoval.Favorite ->
                                viewModel.removeFavorite(removal.sourceId, removal.vodId)

                            is PendingRemoval.History ->
                                viewModel.removeHistory(removal.sourceId, removal.vodId)
                        }
                        pendingRemoval = null
                    },
                ) {
                    Text(
                        text = if (isFavorite) "移除" else "删除",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun FavoriteCell(
    favorite: Favorite,
    view: LibraryView,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    if (view == LibraryView.List) {
        // 列表模式：封面缩成小横图，标题和来源放到右侧，一屏能看到更多条
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PosterCard(
                title = favorite.vodName,
                posterUrl = favorite.vodPic,
                width = 108.dp,
                aspectRatio = 16f / 10f,
                showTitle = false,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = favorite.vodName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (favorite.sourceName.isNotBlank()) {
                    Text(
                        text = favorite.sourceName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        return
    }
    PosterCard(
        title = favorite.vodName,
        posterUrl = favorite.vodPic,
        subtitle = favorite.sourceName,
        aspectRatio = if (view == LibraryView.Landscape) 16f / 10f else 2f / 3f,
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

/** 历史卡片：和收藏一样的版式，封面底部带观看进度条，副标题显示进度时间。 */
@Composable
private fun HistoryCell(
    entry: WatchHistoryEntry,
    view: LibraryView,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    // 位置放在最前面，卡片窄也不会被截断；总时长未知时只显示已看位置
    val progressText = if (entry.durationMs > 0L) {
        "${formatPlaybackPosition(entry.positionMs)}/${formatPlaybackPosition(entry.durationMs)}"
    } else {
        "已看 ${formatPlaybackPosition(entry.positionMs)}"
    }
    val cornerLabel = listOfNotNull(
        entry.episodeName?.takeIf { it.isNotBlank() },
        entry.sourceName.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    if (view == LibraryView.List) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PosterCard(
                title = entry.vodName,
                posterUrl = entry.vodPic,
                width = 108.dp,
                aspectRatio = 16f / 10f,
                progress = entry.progress,
                showTitle = false,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = entry.vodName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = progressText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (cornerLabel.isNotBlank()) {
                    Text(
                        text = cornerLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        return
    }
    PosterCard(
        title = entry.vodName,
        posterUrl = entry.vodPic,
        subtitle = progressText,
        cornerText = cornerLabel,
        progress = entry.progress,
        aspectRatio = if (view == LibraryView.Landscape) 16f / 10f else 2f / 3f,
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

/** 收藏页内容：按当前视图渲染成网格或列表。 */
@Composable
private fun FavoriteCollection(
    view: LibraryView,
    favorites: List<Favorite>,
    onClick: (Favorite) -> Unit,
    onLongClick: (Favorite) -> Unit,
) {
    if (view == LibraryView.List) {
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(favorites, key = { "${it.sourceId}-${it.vodId}" }) { favorite ->
                FavoriteCell(
                    favorite = favorite,
                    view = view,
                    onClick = { onClick(favorite) },
                    onLongClick = { onLongClick(favorite) },
                )
            }
        }
        return
    }
    LazyVerticalGrid(
        // 竖版卡片与首页海报宽度接近（约 104dp），横版更宽，宽屏自动增加列数
        columns = GridCells.Adaptive(if (view == LibraryView.Landscape) 210.dp else 104.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(favorites, key = { "${it.sourceId}-${it.vodId}" }) { favorite ->
            FavoriteCell(
                favorite = favorite,
                view = view,
                onClick = { onClick(favorite) },
                onLongClick = { onLongClick(favorite) },
            )
        }
    }
}

/** 历史页内容：与收藏页同一套视图，只是卡片多一条进度。 */
@Composable
private fun HistoryCollection(
    view: LibraryView,
    history: List<WatchHistoryEntry>,
    onClick: (WatchHistoryEntry) -> Unit,
    onLongClick: (WatchHistoryEntry) -> Unit,
) {
    if (view == LibraryView.List) {
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(history, key = { "${it.sourceId}-${it.vodId}" }) { entry ->
                HistoryCell(
                    entry = entry,
                    view = view,
                    onClick = { onClick(entry) },
                    onLongClick = { onLongClick(entry) },
                )
            }
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (view == LibraryView.Landscape) 210.dp else 104.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(history, key = { "${it.sourceId}-${it.vodId}" }) { entry ->
            HistoryCell(
                entry = entry,
                view = view,
                onClick = { onClick(entry) },
                onLongClick = { onLongClick(entry) },
            )
        }
    }
}

/** 视图切换按钮：点按循环（竖版海报 → 横版海报 → 列表），图标跟着当前模式走。 */
@Composable
private fun LibraryViewButton(current: LibraryView, onCycle: (LibraryView) -> Unit) {
    IconButton(onClick = { onCycle(current) }) {
        Icon(
            imageVector = when (current) {
                LibraryView.Poster -> Icons.Filled.CropPortrait
                LibraryView.Landscape -> Icons.Filled.CropLandscape
                LibraryView.List -> Icons.AutoMirrored.Filled.ViewList
            },
            contentDescription = "当前${current.label}，点按切换下一种显示方式",
        )
    }
}
