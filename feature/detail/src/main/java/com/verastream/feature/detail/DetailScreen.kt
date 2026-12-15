package com.verastream.feature.detail

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.rememberAsyncImagePainter
import com.verastream.core.common.AppResult
import com.verastream.core.model.PlaybackTarget
import com.verastream.core.model.VodDetail
import com.verastream.core.ui.component.ErrorState
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 详情页左右滑动切换播放线路：横向位移超过屏宽这个比例才切换，避免误触。 */
private const val LINE_SWIPE_THRESHOLD_FRACTION = 0.18f

/** 详情页海报的目标高度：竖版按这个高度、横版按比例加宽，两者视觉体量一致。 */
private val POSTER_HEIGHT = 300.dp

/** 把选集列表写到缓存目录，返回可共享给外部播放器的 content:// 地址；失败返回 null。 */
private fun writePlaylistFile(context: Context, title: String, content: String): Uri? = runCatching {
    val dir = File(context.cacheDir, "playlists").apply { mkdirs() }
    // 只保留最新一份，避免缓存目录越攒越多
    dir.listFiles()?.forEach { it.delete() }
    val name = title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(40).ifBlank { "playlist" }
    val file = File(dir, "$name.m3u")
    file.writeText(content)
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}.getOrNull()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    title: String,
    onBack: () -> Unit,
    onPlay: (PlaybackTarget) -> Unit,
    onOpenSearch: (String) -> Unit,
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
                    // 有选集列表时传一个 .m3u 文件，播放器自己解析选集；否则直接传当前集地址
                    val playlistUri = play.playlistM3u?.let { content ->
                        // 写文件放到 IO 线程，别让磁盘操作占住界面线程
                        withContext(Dispatchers.IO) { writePlaylistFile(context, play.title, content) }
                    }
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        if (playlistUri != null) {
                            setDataAndType(playlistUri, "audio/x-mpegurl")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        } else {
                            setDataAndType(Uri.parse(play.url), "video/*")
                        }
                        if (play.packageName.isNotBlank()) setPackage(play.packageName)
                        // 各家播放器读的键不一致：系统约定的 EXTRA_TITLE 和常见的 "title" 都带上
                        putExtra(Intent.EXTRA_TITLE, play.title)
                        putExtra("title", play.title)
                    }
                    runCatching { context.startActivity(intent) }
                        .onFailure {
                            Toast.makeText(context, "无法打开外部播放器", Toast.LENGTH_SHORT).show()
                        }
                }

                is AppResult.Failure -> {
                    val message = result.error.message ?: "解析播放地址失败"
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    // 外部播放器拿不到直链的线路（网页类爬虫源、解析超时），直接转内置播放接着处理，
                    // 别让用户点了"播放"却什么都没发生
                    if (message == NEED_INNER_PLAYER_MESSAGE || message == EXTERNAL_SLOW_MESSAGE) {
                        viewModel.buildTarget(episodeIndex, fromResume = fromResume)?.let(onPlay)
                    }
                }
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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val detail = state.detail
            when {
                // 内容层面的失败（源里没有这部片、爬虫返回无法解析）：留在本页提示，
                // 需要换源时由用户自己点按钮去聚合搜索，不再自动跳走
                state.error != null && detail == null -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.weight(1f)) { ErrorState(state.error!!, viewModel::load) }
                    state.fallbackKeyword?.takeIf { it.isNotBlank() }?.let { keyword ->
                        OutlinedButton(
                            onClick = { onOpenSearch(keyword) },
                            modifier = Modifier.padding(bottom = 32.dp),
                        ) {
                            Text("在其它源搜索「$keyword」")
                        }
                    }
                }
                state.loading && detail == null -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }

                detail != null -> DetailContent(
                    detail = detail,
                    state = state,
                    fallbackKeyword = state.fallbackKeyword,
                    onOpenSearch = onOpenSearch,
                    onSelectLine = viewModel::selectLine,
                    onToggleExternal = viewModel::setUseExternalPlayer,
                    onTogglePlaylist = viewModel::setExternalPlaylist,
                    onToggleFavorite = viewModel::toggleFavorite,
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun DetailContent(
    detail: VodDetail,
    state: DetailUiState,
    fallbackKeyword: String?,
    onOpenSearch: (String) -> Unit,
    onSelectLine: (Int) -> Unit,
    onToggleExternal: (Boolean) -> Unit,
    onTogglePlaylist: (Boolean) -> Unit,
    onToggleFavorite: () -> Unit,
    onPlayEpisode: (Int) -> Unit,
    onPlayMain: () -> Unit,
) {
    val lineCount = detail.lines.size
    val lineChipState = rememberLazyListState()
    val latestLine by rememberUpdatedState(state.selectedLine)

    // 选中的线路标签保证在可视区内，不被挤出屏幕
    LaunchedEffect(state.selectedLine, lineCount) {
        if (lineCount <= 1) return@LaunchedEffect
        if (lineChipState.layoutInfo.visibleItemsInfo.none { it.index == state.selectedLine }) {
            lineChipState.animateScrollToItem(state.selectedLine)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            // 左右滑动切换播放线路。用 Main 阶段并在子组件已消费时退出：
            // 竖向滚动、线路/选集横向列表的拖动仍由子组件处理，不会被这里抢走。
            .pointerInput(lineCount) {
                if (lineCount <= 1) return@pointerInput
                val slop = viewConfiguration.touchSlop * 1.5f
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Main,
                    )
                    var totalX = 0f
                    var totalY = 0f
                    var horizontal = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (!horizontal && change.isConsumed) break
                        totalX += change.positionChange().x
                        totalY += change.positionChange().y
                        if (!horizontal) {
                            if (abs(totalX) > slop && abs(totalX) >= abs(totalY) * 0.8f) {
                                horizontal = true
                            } else if (abs(totalY) > slop * 2f && abs(totalY) > abs(totalX)) {
                                break
                            }
                        }
                        if (horizontal) {
                            change.consume()
                            if (abs(totalX) >= size.width * LINE_SWIPE_THRESHOLD_FRACTION) {
                                val target = if (totalX < 0f) latestLine + 1 else latestLine - 1
                                totalX = 0f
                                if (target in 0 until lineCount) onSelectLine(target)
                            }
                        }
                    }
                }
            },
    ) {
        // 选集列数按屏宽自适应：手机约 3 列保证日期类长标题放得下，
        // 平板/宽屏自动加列，避免每个按钮被拉得过宽
        val columns = (LocalConfiguration.current.screenWidthDp / 112).coerceIn(3, 8)
        val episodes = detail.lines.getOrNull(state.selectedLine)?.episodes.orEmpty()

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
            val shape = RoundedCornerShape(14.dp)
            Box(Modifier.fillMaxWidth()) {
                // 氛围背景：把海报放大虚化铺满整块头部，再压一层渐变遮罩，
                // 文字和海报本身都清晰可读（低版本系统不支持模糊时会退化成压暗的背景）
                Image(
                    painter = posterPainter,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        .alpha(0.5f)
                        .blur(28.dp),
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                0f to MaterialTheme.colorScheme.background.copy(alpha = 0.5f),
                                0.55f to MaterialTheme.colorScheme.background.copy(alpha = 0.9f),
                                1f to MaterialTheme.colorScheme.background,
                            ),
                        ),
                )
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        // 以高度为准缩放：竖版高 300dp，横版按比例加宽（最多占满屏宽减去边距），
                        // 这样横版不再显得比竖版小一圈
                        val rawWidth = POSTER_HEIGHT * posterRatio
                        val limit = maxWidth - 48.dp
                        val posterWidth = if (rawWidth > limit) limit else rawWidth
                        Image(
                            painter = posterPainter,
                            contentDescription = detail.summary.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .width(posterWidth)
                                .height(posterWidth / posterRatio)
                                .shadow(20.dp, shape)
                                .clip(shape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, Color.White.copy(alpha = 0.15f), shape),
                        )
                    }
                    Text(
                        text = detail.summary.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp),
                    )
                    // 信息合并成一排：年份/地区/类型 + 更新备注 + 来源，
                    // 窄屏放不下时自动折到第二排，大屏正好一行
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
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
                                modifier = Modifier
                                    .background(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                        RoundedCornerShape(50),
                                    )
                                    .padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                        Text(
                            text = "来源：${detail.summary.sourceName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // 内/外部播放切换：高亮表示启用外部播放器，长按显示用途提示
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                        tooltip = {
                            PlainTooltip {
                                Text(
                                    text = if (state.useExternalPlayer) {
                                        "当前使用外部播放器，点击切回内置播放"
                                    } else {
                                        "切换外部播放：开启后改用系统或其他播放器打开"
                                    },
                                )
                            }
                        },
                        state = rememberTooltipState(),
                    ) {
                        FilledTonalIconButton(
                            onClick = { onToggleExternal(!state.useExternalPlayer) },
                            colors = if (state.useExternalPlayer) {
                                IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                IconButtonDefaults.filledTonalIconButtonColors()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Filled.OpenInNew,
                                contentDescription = if (state.useExternalPlayer) {
                                    "当前使用外部播放器，点击切换回内置播放"
                                } else {
                                    "当前使用内置播放器，点击切换到外部播放器"
                                },
                            )
                        }
                    }
                    Button(
                        onClick = onPlayMain,
                        enabled = detail.lines.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Text(
                            text = if (state.hasResume) "继续观看" else "开始播放",
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                    // 收藏按钮放在播放按钮右侧，与左侧的外部播放按钮对称
                    FilledTonalIconButton(
                        onClick = onToggleFavorite,
                        colors = if (state.isFavorite) {
                            IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            IconButtonDefaults.filledTonalIconButtonColors()
                        },
                    ) {
                        Icon(
                            imageVector = if (state.isFavorite) {
                                Icons.Filled.Favorite
                            } else {
                                Icons.Outlined.FavoriteBorder
                            },
                            contentDescription = if (state.isFavorite) "取消收藏" else "收藏",
                        )
                    }
                }
                // 仅外部播放时出现：是否把手头这条线路的所有分集生成 .m3u 交给播放器
                if (state.useExternalPlayer) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "外部播放传选集列表",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = "生成 .m3u 播放列表，仅支持播放列表的播放器能看到选集",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.externalPlaylist,
                            onCheckedChange = onTogglePlaylist,
                        )
                    }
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
                    LazyRow(
                        state = lineChipState,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(detail.lines.size) { index ->
                            FilterChip(
                                selected = index == state.selectedLine,
                                onClick = { onSelectLine(index) },
                                label = { Text(detail.lines[index].name) },
                            )
                        }
                    }
                }
            }
        }

        // 这个源一条线路都没给出来：留在详情页说明情况，想换源时再点按钮，
        // 不再进入详情就自动跳到搜索页
        if (detail.lines.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .background(
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "该源没有返回可播放的线路",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    fallbackKeyword?.takeIf { it.isNotBlank() }?.let { keyword ->
                        OutlinedButton(onClick = { onOpenSearch(keyword) }) {
                            Text("在其它源搜索「$keyword」")
                        }
                    }
                }
            }
        }

        if (detail.lines.isNotEmpty()) {
            item {
                Text(
                    text = "选集",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        items(episodes.chunked(columns)) { row ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { episode ->
                    OutlinedButton(
                        onClick = { onPlayEpisode(episode.index - 1) },
                        enabled = episode.playable,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = episode.name,
                            // 名称较长时折成两行显示，尽量显示完整
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                repeat(columns - row.size) {
                    Box(Modifier.weight(1f).height(1.dp))
                }
            }
        }

        // 线路存在但当前这条没有分集时才提示，线路本身为空的情况上面已经说明过
        if (episodes.isEmpty() && detail.lines.isNotEmpty()) {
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
}
