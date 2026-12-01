package com.verastream.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.verastream.core.common.formatPlaybackPosition
import com.verastream.core.model.Favorite
import com.verastream.core.model.WatchHistoryEntry
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.PosterCard
import kotlin.math.abs

/** 左右滑动超过屏宽这个比例才切换"收藏 / 历史"，避免误触。 */
private const val TAB_SWIPE_THRESHOLD_FRACTION = 0.15f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onBack: () -> Unit,
    onOpenDetail: (sourceId: Long, vodId: String) -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }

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
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("收藏") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("历史") })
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
                                onClick = { onOpenDetail(favorite.sourceId, favorite.vodId) },
                                onRemove = { viewModel.removeFavorite(favorite.sourceId, favorite.vodId) },
                            )
                        }
                    }
                }
            } else {
                if (state.history.isEmpty()) {
                    EmptyState("还没有观看记录")
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(state.history, key = { "${it.sourceId}-${it.vodId}" }) { entry ->
                            HistoryRow(
                                entry = entry,
                                onClick = { onOpenDetail(entry.sourceId, entry.vodId) },
                                onRemove = { viewModel.removeHistory(entry.sourceId, entry.vodId) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteCell(
    favorite: Favorite,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Column {
        PosterCard(
            title = favorite.vodName,
            posterUrl = favorite.vodPic,
            subtitle = favorite.sourceName,
            modifier = Modifier.fillMaxWidth(),
            onClick = onClick,
        )
        Text(
            text = "移除收藏",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier
                .padding(top = 2.dp)
                .clickable(onClick = onRemove),
        )
    }
}

@Composable
private fun HistoryRow(
    entry: WatchHistoryEntry,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            model = entry.vodPic,
            contentDescription = entry.vodName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(92.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = entry.vodName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    entry.lineName,
                    entry.episodeName,
                    "${formatPlaybackPosition(entry.positionMs)} / ${formatPlaybackPosition(entry.durationMs)}",
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "来源：${entry.sourceName}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(
                progress = { entry.progress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
            )
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Filled.Delete, contentDescription = "删除记录")
        }
    }
}
