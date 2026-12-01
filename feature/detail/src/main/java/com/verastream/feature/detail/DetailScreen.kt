package com.verastream.feature.detail

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.rememberAsyncImagePainter
import com.verastream.core.common.AppResult
import com.verastream.core.model.PlaybackTarget
import com.verastream.core.model.VodDetail
import com.verastream.core.ui.component.ErrorState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    title: String,
    onBack: () -> Unit,
    onPlay: (PlaybackTarget) -> Unit,
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    /** 解析出最终地址后拉起外部播放器：设置里选了就直达，没选弹系统选择器。 */
    fun launchExternalPlay(episodeIndex: Int?, fromResume: Boolean) {
        scope.launch {
            when (val result = viewModel.resolveExternal(episodeIndex, fromResume)) {
                is AppResult.Success -> {
                    val play = result.value
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(Uri.parse(play.url), "video/*")
                        if (play.packageName.isNotBlank()) setPackage(play.packageName)
                    }
                    runCatching { context.startActivity(intent) }
                        .onFailure {
                            Toast.makeText(context, "无法打开外部播放器", Toast.LENGTH_SHORT).show()
                        }
                }

                is AppResult.Failure -> Toast.makeText(
                    context,
                    result.error.message ?: "解析播放地址失败",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.detail?.summary?.name ?: title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (state.detail != null) {
                        IconButton(onClick = viewModel::toggleFavorite) {
                            Icon(
                                imageVector = if (state.isFavorite) {
                                    Icons.Filled.Favorite
                                } else {
                                    Icons.Outlined.FavoriteBorder
                                },
                                contentDescription = "收藏",
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val detail = state.detail
            when {
                state.error != null && detail == null -> ErrorState(state.error!!, viewModel::load)
                state.loading && detail == null -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }

                detail != null -> DetailContent(
                    detail = detail,
                    state = state,
                    onSelectLine = viewModel::selectLine,
                    onToggleExternal = viewModel::setUseExternalPlayer,
                    onPlayEpisode = { index ->
                        if (state.useExternalPlayer) {
                            launchExternalPlay(index, fromResume = false)
                        } else {
                            viewModel.buildTarget(index, fromResume = false)?.let(onPlay)
                        }
                    },
                    onPlayMain = {
                        if (state.useExternalPlayer) {
                            launchExternalPlay(null, fromResume = state.hasResume)
                        } else {
                            viewModel.buildTarget(null, fromResume = state.hasResume)?.let(onPlay)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DetailContent(
    detail: VodDetail,
    state: DetailUiState,
    onSelectLine: (Int) -> Unit,
    onToggleExternal: (Boolean) -> Unit,
    onPlayEpisode: (Int) -> Unit,
    onPlayMain: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            // 海报按图片真实比例展示，不做 2:3 固定裁切；加载完成前先用 2:3 占位
            val posterPainter = rememberAsyncImagePainter(model = detail.summary.pic)
            val posterSize = posterPainter.intrinsicSize
            val posterRatio = if (
                posterSize.isSpecified && posterSize.width > 0f && posterSize.height > 0f
            ) {
                posterSize.width / posterSize.height
            } else {
                2f / 3f
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Image(
                    painter = posterPainter,
                    contentDescription = detail.summary.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .width(112.dp)
                        .aspectRatio(posterRatio)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = detail.summary.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = listOfNotNull(
                            detail.summary.year,
                            detail.summary.area,
                            detail.summary.typeName,
                        ).joinToString(" · ").ifBlank { "未知" },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    detail.summary.remarks?.let { remarks ->
                        Text(
                            text = remarks,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = "来源：${detail.summary.sourceName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "外部播放",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = if (state.useExternalPlayer) {
                                "开始播放与选集都使用外部播放器"
                            } else {
                                "使用内置播放器"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.useExternalPlayer,
                        onCheckedChange = onToggleExternal,
                    )
                }
                Button(
                    onClick = onPlayMain,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Text(
                        text = if (state.hasResume) "继续观看" else "开始播放",
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }

        val content = detail.content
        if (!content.isNullOrBlank()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        text = "简介",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = content,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }

        if (detail.lines.size > 1) {
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        text = "播放线路",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        detail.lines.forEachIndexed { index, line ->
                            FilterChip(
                                selected = index == state.selectedLine,
                                onClick = { onSelectLine(index) },
                                label = { Text(line.name) },
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "选集",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        val episodes = detail.lines.getOrNull(state.selectedLine)?.episodes.orEmpty()
        items(episodes.chunked(4)) { row ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { episode ->
                    OutlinedButton(
                        onClick = { onPlayEpisode(episode.index - 1) },
                        enabled = episode.playable,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = episode.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                repeat(4 - row.size) {
                    Box(Modifier.weight(1f).height(1.dp))
                }
            }
        }

        if (episodes.isEmpty()) {
            item {
                Text(
                    text = "该线路没有可播放的分集",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}
