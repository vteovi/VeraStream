package com.verastream.feature.library

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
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
                    LazyVerticalGrid(
                        // 卡片宽度与首页海报接近（约 110dp），宽屏自动增加列数
                        columns = GridCells.Adaptive(104.dp),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(state.favorites, key = { "${it.sourceId}-${it.vodId}" }) { favorite ->
                            FavoriteCell(
                                favorite = favorite,
                                onClick = { onOpenDetail(favorite.sourceId, favorite.vodId, favorite.vodName) },
                                onLongClick = {
                                    pendingRemoval = PendingRemoval.Favorite(
                                        sourceId = favorite.sourceId,
                                        vodId = favorite.vodId,
                                        name = favorite.vodName,
                                    )
                                },
                            )
                        }
                    }
                }
            } else {
                if (state.history.isEmpty()) {
                    EmptyState("还没有观看记录")
                } else {
                    // 与收藏页同一套卡片网格，海报优先，比列表更省纵向空间
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(104.dp),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(state.history, key = { "${it.sourceId}-${it.vodId}" }) { entry ->
                            HistoryCell(
                                entry = entry,
                                onClick = { onOpenDetail(entry.sourceId, entry.vodId, entry.vodName) },
                                onLongClick = {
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
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    PosterCard(
        title = favorite.vodName,
        posterUrl = favorite.vodPic,
        subtitle = favorite.sourceName,
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

/** 历史卡片：和收藏一样的版式，封面底部带观看进度条，副标题显示进度时间。 */
@Composable
private fun HistoryCell(
    entry: WatchHistoryEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    // 位置放在最前面，卡片窄也不会被截断；总时长未知时只显示已看位置
    val progressText = if (entry.durationMs > 0L) {
        "${formatPlaybackPosition(entry.positionMs)}/${formatPlaybackPosition(entry.durationMs)}"
    } else {
        "已看 ${formatPlaybackPosition(entry.positionMs)}"
    }
    PosterCard(
        title = entry.vodName,
        posterUrl = entry.vodPic,
        subtitle = progressText,
        cornerText = listOfNotNull(
            entry.episodeName?.takeIf { it.isNotBlank() },
            entry.sourceName.takeIf { it.isNotBlank() },
        ).joinToString(" · "),
        progress = entry.progress,
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        onLongClick = onLongClick,
    )
}
