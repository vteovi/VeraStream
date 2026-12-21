@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.verastream.feature.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.view.ContextThemeWrapper
import android.media.AudioManager
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import com.verastream.core.common.formatPlaybackPosition
import com.verastream.core.common.originOf
import com.verastream.core.ui.component.toDisplayText
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    player: Player,
    state: PlayerUiState,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onSpeedBoostStart: () -> Unit,
    onSpeedBoostEnd: () -> Unit,
    onSeek: (Long) -> Unit,
    onNextEpisode: () -> Unit,
    onSelectEpisode: (Int) -> Unit,
    onSelectLine: (Int) -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onToggleLock: () -> Unit,
    onControlsChanged: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onToggleOrientation: () -> Unit,
    onEnterPip: () -> Unit,
    /** 网页嗅探到真实媒体地址，以及网页拉流时自带的请求头。 */
    onSniffed: (String, Map<String, String>) -> Unit,
    /** 网页嗅探超时或失败。 */
    onSniffFailed: (String) -> Unit,
    /** 系统是否支持画中画，不支持时不显示按钮。 */
    pipSupported: Boolean,
    /** 左右滑动时滑满一屏宽度对应的快进/快退时长，由设置里的「滑动调进度快慢」决定。 */
    seekSpanMs: Float = DEFAULT_SEEK_SPAN_MS,
    /** 是否在右上角显示播放信息（已播时间、电量、系统时间），由设置里的「显示播放信息」决定。 */
    showPlaybackInfo: Boolean = true,
    /** 播放时是否自动隐藏控制栏，由设置里的「控制栏自动隐藏」决定。 */
    autoHideControls: Boolean = true,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val latestState by rememberUpdatedState(state)

    var showEpisodes by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showGestureHelp by remember { mutableStateOf(false) }
    var seekPreview by remember { mutableLongStateOf(-1L) }
    // 手势反馈：亮度 / 音量百分比，双击时是否显示"暂停"图标
    var brightnessHud by remember { mutableStateOf<Float?>(null) }
    var volumeHud by remember { mutableStateOf<Float?>(null) }
    var playPauseFlash by remember { mutableStateOf<Boolean?>(null) }

    // ---------------------------------------------------------------- 画面比例
    var showAspectMenu by remember { mutableStateOf(false) }
    var aspectMode by remember { mutableStateOf(VideoAspectMode.FIT) }
    /** 自定义比例的数值（宽 / 高），为 null 表示还没设过。 */
    var customAspectRatio by remember { mutableStateOf<Float?>(null) }
    var showCustomAspectDialog by remember { mutableStateOf(false) }
    var customAspectInput by remember { mutableStateOf("") }

    // ---------------------------------------------------------------- 字幕
    var showSubtitleSheet by remember { mutableStateOf(false) }
    /** 外挂字幕（自己解析、自己叠字）；空列表表示没挂。 */
    var subtitleCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var subtitleFileName by remember { mutableStateOf<String?>(null) }
    /** 字幕字号档位：0 小 / 1 中 / 2 大。 */
    var subtitleScale by remember { mutableIntStateOf(1) }
    /** 时间轴微调：正值表示字幕整体往后推。 */
    var subtitleOffsetMs by remember { mutableLongStateOf(0L) }
    /** 高频刷新的播放位置，专门喂给字幕层（进度状态 500ms 一次，字幕跟不上）。 */
    var subtitleClockMs by remember { mutableLongStateOf(0L) }
    /** 片源自带的字幕轨（面板里可挑语言）。 */
    var textTracks by remember { mutableStateOf<List<TextTrackEntry>>(emptyList()) }
    /** 内嵌字幕是否开启；挂上外挂字幕时自动关掉，避免两层文字叠在一起。 */
    var embeddedSubtitleOn by remember { mutableStateOf(true) }
    /** 时间轴一次挪多少（0.5 / 5 / 30 秒），配合下面的直接输入覆盖几分钟的偏移。 */
    var subtitleStepMs by remember { mutableLongStateOf(SUBTITLE_OFFSET_STEP_MS) }
    /** 直接输入偏移秒数的对话框。 */
    var showOffsetInput by remember { mutableStateOf(false) }
    var offsetInputText by remember { mutableStateOf("") }
    /** 在线字幕库：搜索词、结果、搜索中、正在下载哪条。 */
    var onlineQuery by remember { mutableStateOf("") }
    var onlineResults by remember { mutableStateOf<List<OnlineSubtitle>>(emptyList()) }
    var onlineSearching by remember { mutableStateOf(false) }
    var onlineLoadingUrl by remember { mutableStateOf<String?>(null) }
    var onlineError by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { SubtitleParser.load(context, uri) } }
            result.onSuccess { cues ->
                subtitleCues = cues
                subtitleFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "外挂字幕"
                subtitleOffsetMs = 0L
                setEmbeddedSubtitle(player, enabled = false)
                embeddedSubtitleOn = false
                toast(context, "字幕已加载，共 ${cues.size} 条")
            }.onFailure { error ->
                toast(context, error.message ?: "字幕加载失败")
            }
        }
    }

    // 换集时把上一集的字幕丢掉：字幕文件和偏移都是按单集时间轴算的，
    // 套到下一集上时间点全错，看起来就像偏移没生效
    val episodeKey = listOf(
        state.title,
        state.line?.name.orEmpty(),
        state.episode?.name.orEmpty(),
        state.episodeIndex.toString(),
    ).joinToString("|")
    LaunchedEffect(episodeKey) {
        if (subtitleCues.isNotEmpty() || subtitleFileName != null) {
            subtitleCues = emptyList()
            subtitleFileName = null
            subtitleOffsetMs = 0L
            setEmbeddedSubtitle(player, enabled = true)
            embeddedSubtitleOn = true
            toast(context, "已换集，上一集的字幕和时间轴已清空")
        }
    }

    // 打开字幕面板时，先把剧名清洗成适合搜字幕的关键词填进搜索框
    LaunchedEffect(showSubtitleSheet) {
        if (showSubtitleSheet && onlineQuery.isBlank()) {
            onlineQuery = OnlineSubtitleApi.suggestQuery(state.title)
        }
    }

    val searchOnlineSubtitles: () -> Unit = {
        val keyword = onlineQuery.trim()
        if (keyword.isEmpty()) {
            onlineError = "先输入片名再搜索"
        } else if (!onlineSearching) {
            scope.launch {
                onlineSearching = true
                onlineError = null
                val result = withContext(Dispatchers.IO) {
                    runCatching { OnlineSubtitleApi.search(keyword) }
                }
                result.onSuccess { list ->
                    onlineResults = list
                    if (list.isEmpty()) onlineError = "没搜到字幕，换个关键词试试"
                }.onFailure { error -> onlineError = error.message ?: "搜索失败" }
                onlineSearching = false
            }
        }
    }

    val loadOnlineSubtitle: (OnlineSubtitle) -> Unit = { item ->
        if (onlineLoadingUrl == null) {
            scope.launch {
                onlineLoadingUrl = item.url
                onlineError = null
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = OnlineSubtitleApi.downloadText(item.url)
                        SubtitleParser.parse("${item.fileName}.${item.format}", raw)
                    }
                }
                result.onSuccess { cues ->
                    if (cues.isEmpty()) {
                        onlineError = "这条字幕解析出来是空的，换一条试试"
                    } else {
                        subtitleCues = cues
                        subtitleFileName = item.fileName
                        subtitleOffsetMs = 0L
                        setEmbeddedSubtitle(player, enabled = false)
                        embeddedSubtitleOn = false
                        toast(context, "在线字幕已加载，共 ${cues.size} 条")
                    }
                }.onFailure { error -> onlineError = error.message ?: "下载失败" }
                onlineLoadingUrl = null
            }
        }
    }

    // 字幕层要跟着播放走，100ms 刷一次位置；没挂外挂字幕就不用跑
    LaunchedEffect(player, subtitleCues.isEmpty()) {
        if (subtitleCues.isEmpty()) return@LaunchedEffect
        while (true) {
            subtitleClockMs = player.currentPosition
            delay(SUBTITLE_TICK_MS)
        }
    }

    // 内嵌字幕轨变化时刷新面板里的列表
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                textTracks = tracks.toTextTrackEntries()
            }
        }
        player.addListener(listener)
        textTracks = player.currentTracks.toTextTrackEntries()
        onDispose { player.removeListener(listener) }
    }

    // 停止操作后自动收起提示
    LaunchedEffect(brightnessHud) {
        if (brightnessHud != null) {
            delay(HUD_LINGER_MS)
            brightnessHud = null
        }
    }
    LaunchedEffect(volumeHud) {
        if (volumeHud != null) {
            delay(HUD_LINGER_MS)
            volumeHud = null
        }
    }
    LaunchedEffect(playPauseFlash) {
        if (playPauseFlash != null) {
            delay(FLASH_LINGER_MS)
            playPauseFlash = null
        }
    }

    // ------------------------------------------------------------ 控制栏自动隐藏
    // 记下最后一次触屏时间：任何触摸（点按钮、拖进度条、划手势）都会刷新它
    var lastInteractionMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(
        autoHideControls,
        state.controlsVisible,
        state.playing,
        state.locked,
        state.inPip,
        showEpisodes,
        showSpeedMenu,
        showGestureHelp,
        showAspectMenu,
        showCustomAspectDialog,
        showSubtitleSheet,
        showOffsetInput,
        seekPreview,
    ) {
        if (!autoHideControls) return@LaunchedEffect
        if (!state.controlsVisible || !state.playing) return@LaunchedEffect
        if (state.locked || state.inPip) return@LaunchedEffect
        // 面板/弹窗开着、正在拖进度条时不收，免得操作到一半控件跑掉
        if (showEpisodes || showSpeedMenu || showGestureHelp || showAspectMenu ||
            showCustomAspectDialog || showSubtitleSheet || showOffsetInput || seekPreview >= 0L
        ) {
            return@LaunchedEffect
        }
        while (true) {
            delay(CONTROLS_HIDE_TICK_MS)
            if (System.currentTimeMillis() - lastInteractionMs >= CONTROLS_HIDE_DELAY_MS) {
                onControlsChanged(false)
                break
            }
        }
    }

    BackHandler { onBack() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 只观察不消费：任何触摸都把自动隐藏的计时重新拨回去
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        lastInteractionMs = System.currentTimeMillis()
                    }
                }
            },
    ) {
        // 画面比例：前三档只改拉伸方式；固定比例（16:9 等）在 Compose 层给视频区框一个尺寸，
        // 播放器内部再按 ZOOM 填满这个框，所以竖屏下选 16:9 也能看到一条完整的横向画面。
        // 自定义档取用户填的比值，没填过就退回自适应。
        val fixedRatio = if (aspectMode == VideoAspectMode.CUSTOM) {
            customAspectRatio
        } else {
            aspectMode.fixedRatio
        }
        val playerViewContent: @Composable (Modifier) -> Unit = { modifier ->
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        this.player = player
                    }
                },
                update = { view ->
                    view.player = player
                    if (view.resizeMode != aspectMode.resizeMode) {
                        view.resizeMode = aspectMode.resizeMode
                    }
                },
                modifier = modifier,
            )
        }
        if (fixedRatio == null) {
            playerViewContent(Modifier.fillMaxSize())
        } else {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val widthByHeight = maxWidth.value / maxHeight.value <= fixedRatio
                val videoWidth = if (widthByHeight) maxWidth else maxHeight * fixedRatio
                val videoHeight = if (widthByHeight) maxWidth / fixedRatio else maxHeight
                playerViewContent(Modifier.size(videoWidth, videoHeight))
            }
        }

        if (!state.locked && !state.inPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { onControlsChanged(!latestState.controlsVisible) },
                            onDoubleTap = {
                                // 当前在播 → 双击后是暂停，反之是播放
                                playPauseFlash = latestState.playing
                                onTogglePlay()
                            },
                            // 长按临时 2 倍速，松手恢复
                            onLongPress = { onSpeedBoostStart() },
                            onPress = {
                                tryAwaitRelease()
                                onSpeedBoostEnd()
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        var mode = DRAG_NONE
                        var startX = 0f
                        var seekTarget = 0L
                        var accumulated = 0f
                        // 累计位移：手指刚开始可能斜着动，按压过一段距离再判定方向更稳
                        var totalDx = 0f
                        var totalDy = 0f

                        detectDragGestures(
                            onDragStart = { offset ->
                                startX = offset.x
                                seekTarget = latestState.positionMs
                                accumulated = 0f
                                totalDx = 0f
                                totalDy = 0f
                                mode = DRAG_NONE
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                totalDx += dragAmount.x
                                totalDy += dragAmount.y
                                if (mode == DRAG_NONE) {
                                    mode = when {
                                        abs(totalDx) > abs(totalDy) &&
                                            abs(totalDx) > size.width / 30f -> DRAG_SEEK

                                        abs(totalDy) > abs(totalDx) &&
                                            abs(totalDy) > size.height / 60f ->
                                            if (startX < size.width / 2f) DRAG_BRIGHTNESS else DRAG_VOLUME

                                        else -> DRAG_NONE
                                    }
                                }
                                when (mode) {
                                    DRAG_SEEK -> {
                                        val delta = (dragAmount.x / size.width * seekSpanMs).toLong()
                                        val max = latestState.durationMs.coerceAtLeast(0L)
                                        seekTarget = (seekTarget + delta).coerceIn(0L, max)
                                        seekPreview = seekTarget
                                    }

                                    DRAG_BRIGHTNESS, DRAG_VOLUME -> {
                                        accumulated += dragAmount.y
                                        // 音量比亮度灵敏：判定步长更细，同样距离的音量变化更多
                                        val step = if (mode == DRAG_VOLUME) {
                                            size.height / 40f
                                        } else {
                                            size.height / 24f
                                        }
                                        if (abs(accumulated) >= step) {
                                            val gain = if (mode == DRAG_VOLUME) VOLUME_DRAG_GAIN else 1f
                                            val delta = -accumulated / size.height * gain
                                            if (mode == DRAG_BRIGHTNESS) {
                                                brightnessHud = adjustBrightness(activity, delta)
                                            } else {
                                                volumeHud = adjustVolume(context, delta)
                                            }
                                            accumulated = 0f
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                if (mode == DRAG_SEEK) {
                                    onSeek(seekTarget)
                                    onControlsChanged(true)
                                }
                                mode = DRAG_NONE
                                seekPreview = -1L
                            },
                            onDragCancel = {
                                mode = DRAG_NONE
                                seekPreview = -1L
                            },
                        )
                    },
            )
        }

        if (!state.locked && !state.inPip) {
            // 进度手势提示：中间显示目标时间与调整量
            if (seekPreview >= 0L) {
                val duration = state.durationMs.coerceAtLeast(1L)
                val deltaMs = seekPreview - state.positionMs
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xCC000000), RoundedCornerShape(12.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (deltaMs >= 0) Icons.Filled.FastForward else Icons.Filled.FastRewind,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${formatPlaybackPosition(seekPreview)} / ${formatPlaybackPosition(duration)}",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                    }
                    Text(
                        text = (if (deltaMs >= 0) "+" else "-") + formatPlaybackPosition(abs(deltaMs)),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.75f),
                    )
                }
            }

            // 长按临时倍速提示
            if (state.boosting && seekPreview < 0L) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xCC000000), RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.FastForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${BOOST_SPEED_LABEL} 倍速播放中",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                    )
                }
            }

            // 亮度/音量提示统一显示在画面中央，手指遮不到；同一时刻只展示一个，避免重叠
            GestureLevelHud(
                value = volumeHud ?: brightnessHud,
                icon = if (volumeHud != null) Icons.Filled.VolumeUp else Icons.Filled.Brightness6,
                label = if (volumeHud != null) "音量" else "亮度",
                modifier = Modifier.align(Alignment.Center),
            )

            // 双击暂停/播放的反馈
            playPauseFlash?.let { willPause ->
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(88.dp)
                        .background(Color(0x99000000), RoundedCornerShape(44.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (willPause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(44.dp),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = state.controlsVisible && !state.locked && !state.inPip,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(Modifier.fillMaxSize()) {
                // 只用上下渐变遮罩压住控件区域，避免整屏变灰
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(96.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0x99000000), Color.Transparent),
                            ),
                        ),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(128.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xB3000000)),
                            ),
                        ),
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = state.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = listOfNotNull(state.line?.name, state.episode?.name).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.castAvailable) {
                        AndroidView(
                            factory = { ctx ->
                                // 用专用主题包裹：MediaRouteButton 构造时要求 colorBackground 不透明
                                val themed = ContextThemeWrapper(ctx, R.style.Theme_VeraStream_Player_Cast)
                                MediaRouteButton(themed)
                                    .also { CastButtonFactory.setUpMediaRouteButton(themed, it) }
                            },
                            modifier = Modifier.size(48.dp),
                        )
                    }
                    Box {
                        IconButton(onClick = { showAspectMenu = true }) {
                            Icon(
                                imageVector = Icons.Filled.AspectRatio,
                                contentDescription = "画面比例",
                                tint = if (aspectMode == VideoAspectMode.FIT) Color.White
                                else MaterialTheme.colorScheme.primary,
                            )
                        }
                        DropdownMenu(
                            expanded = showAspectMenu,
                            onDismissRequest = { showAspectMenu = false },
                        ) {
                            VideoAspectMode.entries.forEach { mode ->
                                val label = if (mode == VideoAspectMode.CUSTOM) {
                                    customAspectRatio?.let { "自定义比例…（当前 ${formatAspectRatio(it)}）" }
                                        ?: mode.label
                                } else {
                                    mode.label
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = label,
                                            color = if (mode == aspectMode) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    },
                                    onClick = {
                                        showAspectMenu = false
                                        if (mode == VideoAspectMode.CUSTOM) {
                                            // 自定义档不直接切，先让用户填宽高比
                                            customAspectInput = customAspectRatio
                                                ?.let { formatAspectRatio(it) }
                                                ?: "21:9"
                                            showCustomAspectDialog = true
                                        } else {
                                            aspectMode = mode
                                        }
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = { showGestureHelp = true }) {
                        Icon(Icons.Outlined.HelpOutline, contentDescription = "手势说明", tint = Color.White)
                    }
                    IconButton(onClick = onToggleLock) {
                        Icon(Icons.Outlined.LockOpen, contentDescription = "锁定", tint = Color.White)
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    val duration = state.durationMs.coerceAtLeast(1L)
                    val position = (if (seekPreview >= 0L) seekPreview else state.positionMs)
                        .coerceIn(0L, duration)
                    Text(
                        text = "${formatPlaybackPosition(position)} / ${formatPlaybackPosition(duration)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                    VeraProgressBar(
                        positionMs = position,
                        durationMs = duration,
                        bufferedMs = state.bufferedMs,
                        onSeek = onSeek,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onTogglePlay) {
                            Icon(
                                imageVector = if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = "播放/暂停",
                                tint = Color.White,
                            )
                        }
                        IconButton(onClick = onNextEpisode, enabled = state.hasNextEpisode) {
                            Icon(
                                imageVector = Icons.Filled.SkipNext,
                                contentDescription = "下一集",
                                tint = if (state.hasNextEpisode) Color.White else Color.Gray,
                            )
                        }
                        TextButton(onClick = { showEpisodes = true }) {
                            Text("选集", color = Color.White)
                        }
                        Spacer(Modifier.weight(1f))
                        Box {
                            TextButton(onClick = { showSpeedMenu = true }) {
                                Text("${state.speed}x", color = Color.White)
                            }
                            DropdownMenu(
                                expanded = showSpeedMenu,
                                onDismissRequest = { showSpeedMenu = false },
                            ) {
                                SPEEDS.forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text("${speed}x") },
                                        onClick = {
                                            onSpeedSelected(speed)
                                            showSpeedMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { showSubtitleSheet = true },
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Subtitles,
                                contentDescription = "字幕",
                                tint = if (subtitleCues.isNotEmpty() ||
                                    (embeddedSubtitleOn && textTracks.isNotEmpty())
                                ) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.White
                                },
                            )
                        }
                        IconButton(onClick = onToggleOrientation) {
                            Icon(
                                imageVector = Icons.Filled.ScreenRotation,
                                contentDescription = "旋转屏幕",
                                tint = Color.White,
                            )
                        }
                        if (pipSupported) {
                            IconButton(onClick = onEnterPip) {
                                Icon(
                                    imageVector = Icons.Filled.PictureInPictureAlt,
                                    contentDescription = "画中画",
                                    tint = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 播放信息：控制栏隐藏时右上角显示已播时间 / 总时长、电量、系统时间，画中画不显示
        if (showPlaybackInfo && !state.inPip && !state.controlsVisible) {
            PlaybackInfoOverlay(
                positionMs = if (seekPreview >= 0L) seekPreview else state.positionMs,
                durationMs = state.durationMs,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 10.dp),
            )
        }

        // 外挂字幕：自己叠一层描边白字，跟着播放进度走；控件出现时抬高一点避开进度条
        if (!state.inPip) {
            val subtitleText = cueAt(subtitleCues, subtitleClockMs + subtitleOffsetMs)
            if (subtitleText != null) {
                Text(
                    text = subtitleText,
                    color = Color.White,
                    fontSize = subtitleFontSize(subtitleScale),
                    textAlign = TextAlign.Center,
                    style = TextStyle(shadow = SUBTITLE_SHADOW),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp)
                        .padding(bottom = if (state.controlsVisible && !state.locked) 96.dp else 28.dp),
                )
            }
        }

        if (state.locked && !state.inPip) {
            IconButton(
                onClick = onToggleLock,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(8.dp)
                    .background(Color(0x66000000)),
            ) {
                Icon(Icons.Filled.Lock, contentDescription = "解锁", tint = Color.White)
            }
        }

        if (state.loading || state.buffering) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        val error = state.error
        if (error != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = error.toDisplayText(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onRetry) { Text("重试") }
                    OutlinedButton(onClick = onBack) { Text("返回") }
                }
            }
        }

        // 嗅探层压在最上层：网页只用来找真实流地址，不给用户看
        val sniffPageUrl = state.sniffPageUrl
        if (state.sniffing && sniffPageUrl != null) {
            SniffLayer(
                pageUrl = sniffPageUrl,
                headers = state.sniffHeaders,
                onSniffed = onSniffed,
                onFailed = onSniffFailed,
                onCancel = onBack,
            )
        }
    }

    if (showGestureHelp) {
        AlertDialog(
            onDismissRequest = { showGestureHelp = false },
            title = { Text("手势说明") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GestureHelpLine("单击", "显示 / 隐藏控件")
                    GestureHelpLine("双击", "暂停 / 播放")
                    GestureHelpLine("长按", "2 倍速快进，松手恢复")
                    GestureHelpLine("左右滑动", "调节播放进度（幅度可在设置里调）")
                    GestureHelpLine("左侧上下滑动", "调节亮度")
                    GestureHelpLine("右侧上下滑动", "调节音量")
                }
            },
            confirmButton = {
                TextButton(onClick = { showGestureHelp = false }) { Text("知道了") }
            },
        )
    }

    if (showEpisodes) {
        ModalBottomSheet(onDismissRequest = { showEpisodes = false }) {
            Column(Modifier.padding(16.dp)) {
                val detail = state.detail
                if (detail != null && detail.lines.size > 1) {
                    Text("播放线路", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(detail.lines.indices.toList()) { index ->
                            FilterChip(
                                selected = index == state.lineIndex,
                                onClick = { onSelectLine(index) },
                                label = { Text(detail.lines[index].name) },
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = "选集",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                val episodes = state.line?.episodes.orEmpty()
                // 列数按屏宽自适应，宽屏不会把每个按钮拉得很宽
                val episodeColumns = (LocalConfiguration.current.screenWidthDp / 130).coerceIn(4, 10)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(episodeColumns),
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(episodes, key = { it.index }) { episode ->
                        OutlinedButton(
                            onClick = {
                                onSelectEpisode(episode.index - 1)
                                showEpisodes = false
                            },
                            enabled = episode.playable,
                        ) {
                            Text(
                                text = episode.name,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }

    // 字幕面板：外挂字幕（本地文件 + 字号 + 时间轴微调）与片源自带字幕轨
    if (showSubtitleSheet) {
        ModalBottomSheet(onDismissRequest = { showSubtitleSheet = false }) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("字幕", style = MaterialTheme.typography.titleMedium)

                Text(
                    text = "在线字幕库",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = onlineQuery,
                        onValueChange = { onlineQuery = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("片名，例如 流浪地球2", style = MaterialTheme.typography.bodySmall) },
                        textStyle = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = { searchOnlineSubtitles() },
                        enabled = !onlineSearching && onlineLoadingUrl == null,
                    ) { Text(if (onlineSearching) "搜索中" else "搜索") }
                }
                onlineError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (onlineResults.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 210.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(onlineResults, key = { it.url }) { item ->
                            val loading = onlineLoadingUrl == item.url
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = onlineLoadingUrl == null) { loadOnlineSubtitle(item) }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.fileName,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = listOf(item.language, item.format.uppercase())
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (loading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                            }
                        }
                    }
                }

                Text(
                    text = "外挂字幕（本地 srt / ass / vtt）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { subtitlePicker.launch(arrayOf("*/*")) }) {
                        Text(if (subtitleCues.isEmpty()) "选择字幕文件" else "更换字幕文件")
                    }
                    if (subtitleCues.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                subtitleCues = emptyList()
                                subtitleFileName = null
                                subtitleOffsetMs = 0L
                                setEmbeddedSubtitle(player, true)
                                embeddedSubtitleOn = true
                            },
                        ) { Text("移除") }
                    }
                }
                subtitleFileName?.let { name ->
                    Text(
                        text = "已加载：$name（${subtitleCues.size} 条）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (subtitleCues.isNotEmpty()) {
                    Text(
                        text = "字幕字号",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SUBTITLE_SCALE_LABELS.forEachIndexed { index, label ->
                            FilterChip(
                                selected = subtitleScale == index,
                                onClick = { subtitleScale = index },
                                label = { Text(label) },
                            )
                        }
                    }
                    Text(
                        text = "字幕偏移：${formatSubtitleOffset(subtitleOffsetMs)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SUBTITLE_STEP_OPTIONS.forEach { step ->
                            FilterChip(
                                selected = subtitleStepMs == step,
                                onClick = { subtitleStepMs = step },
                                label = { Text(formatStepLabel(step)) },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 查询位置 = 播放位置 + 偏移，所以偏移为正时字幕会整条往前移（更早出现）
                        OutlinedButton(
                            onClick = { subtitleOffsetMs += subtitleStepMs },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) { Text("字幕提前") }
                        OutlinedButton(
                            onClick = { subtitleOffsetMs -= subtitleStepMs },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) { Text("字幕延后") }
                        TextButton(
                            onClick = {
                                offsetInputText = formatOffsetInput(subtitleOffsetMs)
                                showOffsetInput = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) { Text("输入") }
                        if (subtitleOffsetMs != 0L) {
                            TextButton(
                                onClick = { subtitleOffsetMs = 0L },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) { Text("归零") }
                        }
                    }
                    Text(
                        text = "画面已经出声、字幕还没出来 -> 点「字幕提前」；" +
                            "字幕比说话快、抢在画面之前 -> 点「字幕延后」",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Text(
                    text = "片源自带字幕",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (textTracks.isEmpty()) {
                    Text(
                        text = "这个片源没有内嵌字幕轨，可以用上面的外挂字幕",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "内嵌字幕轨由播放器渲染，时间轴偏移对它不起作用；要调时间轴请用外挂 / 在线字幕",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = !embeddedSubtitleOn,
                                onClick = {
                                    setEmbeddedSubtitle(player, false)
                                    embeddedSubtitleOn = false
                                },
                                label = { Text("关闭") },
                            )
                        }
                        items(textTracks, key = { it.label + it.group.id }) { track ->
                            FilterChip(
                                selected = embeddedSubtitleOn && track.selected,
                                onClick = {
                                    runCatching { selectTextTrack(player, track) }
                                    embeddedSubtitleOn = true
                                },
                                label = { Text(track.label) },
                            )
                        }
                    }
                }
            }
        }
    }

    // 时间轴直接输入：偏移几十分钟时，按按钮点几十次不现实
    if (showOffsetInput) {
        AlertDialog(
            onDismissRequest = { showOffsetInput = false },
            title = { Text("字幕时间轴偏移") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "单位秒。正数让字幕更早出现（字幕总是慢半拍时用），负数让字幕更晚出现",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = offsetInputText,
                        onValueChange = { offsetInputText = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        placeholder = { Text("例如 25 或 -12.5") },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val seconds = offsetInputText.trim().toFloatOrNull()
                        if (seconds != null) {
                            subtitleOffsetMs = (seconds * 1000f).toLong()
                        }
                        showOffsetInput = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showOffsetInput = false }) { Text("取消") }
            },
        )
    }

    // 自定义画面比例：按「宽:高」填，画面会被框成这个比例再裁切填满
    if (showCustomAspectDialog) {
        AlertDialog(
            onDismissRequest = { showCustomAspectDialog = false },
            title = { Text("自定义画面比例") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "填「宽:高」，例如 16:9、2.35:1、4:3；也可以直接填 2.35 这样的比值",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = customAspectInput,
                        onValueChange = { customAspectInput = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        placeholder = { Text("例如 21:9") },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ratio = parseAspectRatioInput(customAspectInput)
                        if (ratio != null) {
                            customAspectRatio = ratio
                            aspectMode = VideoAspectMode.CUSTOM
                            showCustomAspectDialog = false
                        } else {
                            toast(context, "比例填得不对，参考 16:9 或 2.35")
                        }
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomAspectDialog = false }) { Text("取消") }
            },
        )
    }
}

/**
 * 嗅探层：线路只给到网页播放页时，用一个被遮罩盖住的 WebView 加载它，
 * 从网络请求、媒体元素、注入的 JS 三处抓真实媒体地址，拿到地址就停止加载交给播放器。
 */
@SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
@Suppress("DEPRECATION")
@Composable
private fun SniffLayer(
    pageUrl: String,
    headers: Map<String, String>,
    onSniffed: (String, Map<String, String>) -> Unit,
    onFailed: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val latestOnSniffed by rememberUpdatedState(onSniffed)
    val latestOnFailed by rememberUpdatedState(onFailed)
    // shouldInterceptRequest 与 JS 接口都在子线程回调，统一走主线程
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    // 只认第一个地址：三路嗅探可能同时命中，后面的全部丢弃
    val reported = remember(pageUrl) { AtomicBoolean(false) }
    var webView by remember(pageUrl) { mutableStateOf<WebView?>(null) }
    // 校验地址要走网络，不能占主线程
    val scope = rememberCoroutineScope()
    // 嗅探默认在后台静默跑：WebView 照常铺满、加载、起播、拉流，只是被一层不透明遮罩挡住，
    // 用户看不到网页本身。只有一直抓不到地址、且用户主动点「显示网页」时才把页面露出来手动处理。
    var showPage by remember(pageUrl) { mutableStateOf(false) }
    var hintText by remember(pageUrl) { mutableStateOf("正在后台解析播放地址…") }
    // 页面自检结果，白屏时用来说明「页面到底加载成什么样」
    var pageState by remember(pageUrl) { mutableStateOf("") }
    var jsError by remember(pageUrl) { mutableStateOf("") }
    // 这条线上到底有没有媒体请求经过：0 说明页面压根没起播，非 0 说明抓到了但地址不能用
    val mediaHits = remember(pageUrl) { AtomicInteger(0) }
    var lastMedia by remember(pageUrl) { mutableStateOf("") }
    // 主文档级别的加载错误（证书被掐、404、网络中断），白屏时这一条最需要先看到
    var pageError by remember(pageUrl) { mutableStateOf("") }

    fun report(rawUrl: String?, captured: Map<String, String> = emptyMap()) {
        val media = rawUrl?.trim().orEmpty()
        // 只认网络地址：blob: / data: 这些播放器自己拉不到
        if (!media.startsWith("http://") && !media.startsWith("https://")) return
        if (!reported.compareAndSet(false, true)) return
        // 后面几步都是主线程才能做的事：停页面、把地址交给播放器。
        // ExoPlayer 一旦在子线程被调用就会抛 "Player is accessed on the wrong thread"。
        mainHandler.post {
            // 斗鱼这类站的流地址是拿 Cookie 换来的通行证：网页里请求能过，
            // 播放器裸请求直接 403，返回的 403 页面又被当成 m3u8，
            // 报 "Input does not start with the #EXTM3U header"。所以把网页的 Cookie 一起交出去。
            val cookie = runCatching { CookieManager.getInstance().getCookie(media) }.getOrNull()
            val outgoing =
                if (cookie.isNullOrBlank()) captured else captured + ("Cookie" to cookie)
            // 网页直播给的多半是 http-flv，ExoPlayer 没有 FLV 解析器，能播的只有 HLS
            val playable = media.toPlayableUrl()
            scope.launch(Dispatchers.IO) {
                // 地址还得真的能用：403 页面、已过期的广告流不能直接丢给播放器
                if (!isUsableMediaUrl(playable, outgoing)) {
                    reported.set(false)
                    return@launch
                }
                mainHandler.post {
                    webView?.let { view ->
                        runCatching {
                            view.stopLoading()
                            view.loadUrl("about:blank")
                        }
                    }
                    latestOnSniffed(playable, outgoing)
                }
            }
        }
    }

    // 播放页常常校验来源：带上分集给的 Referer，没有就用页面自己的域名
    val referer = remember(pageUrl, headers) {
        headers["Referer"] ?: headers["referer"] ?: originOf(pageUrl)
    }
    // 房间号能认出来就用标准房间页：订阅里的 id 多带一个字符，拼出来的就是个不存在的房间，
    // 服务端返回的正是「白底、只剩页脚、标题为空」的那张页面
    val targetUrl = remember(pageUrl) { normalizePageUrl(pageUrl) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    // 这几项是照着 TVBox 的嗅探 WebView 逐条对齐的：
                    // 同一台设备上 TVBox 能播、我们不能，差别就在这些开关上，少一个就是白屏或拉不到流。
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.setNeedInitialFocus(false)
                    settings.allowContentAccess = true
                    settings.allowFileAccess = true
                    // 播放器常把播放页放在 file:// / 跨源环境里跑，不放开这两个就取不到流
                    settings.allowUniversalAccessFromFileURLs = true
                    settings.allowFileAccessFromFileURLs = true
                    // 不能要求用户手势：网页自己触发播放时才会去拉流
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.userAgentString = SNIFF_USER_AGENT
                    // 播放页是 https、拉流地址却常是 http 的（斗鱼 / 各类 flv 直播）：
                    // 默认策略会直接掐掉混合内容请求，表现为「页面加载完了却一个媒体请求都没有」。
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    // 桌面版的房间页是按 1920 宽排版的，不按视口缩放会把播放器压成一条缝，
                    // 播放器测不到可视尺寸就不初始化
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = true
                    settings.setSupportZoom(false)
                    settings.setSupportMultipleWindows(false)
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    settings.defaultTextEncodingName = "utf-8"
                    // TVBox 默认就屏蔽网络图片：封面和广告图少拉一大半，播放器初始化快得多
                    settings.blockNetworkImage = true
                    settings.loadsImagesAutomatically = true
                    // 播放器常把播放页开在弹窗 / 新窗口里，不给开就永远等不到流
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    // 视频托管站的播放器多半嵌在 iframe 里，没有第三方 Cookie 就拿不到流
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    // 与播放器同底色，页面还没渲染时不会闪一片白
                    setBackgroundColor(android.graphics.Color.BLACK)
                    webViewClient = object : WebViewClient() {
                        // 斗鱼 CDN 的证书链在部分设备上校验不过，默认会直接掐掉整页加载，
                        // 表现就是白屏、只剩页脚。TVBox 是无条件放行，这里照做。
                        @SuppressLint("WebViewClientOnReceivedSslError")
                        override fun onReceivedSslError(
                            view: WebView,
                            handler: SslErrorHandler,
                            error: SslError,
                        ) {
                            handler.proceed()
                        }

                        override fun onReceivedError(
                            view: WebView,
                            request: WebResourceRequest,
                            error: WebResourceError,
                        ) {
                            super.onReceivedError(view, request, error)
                            if (!request.isForMainFrame) return
                            pageError = "主文档错误 " + error.description?.toString().orEmpty().take(24)
                        }

                        override fun onReceivedHttpError(
                            view: WebView,
                            request: WebResourceRequest,
                            errorResponse: WebResourceResponse,
                        ) {
                            super.onReceivedHttpError(view, request, errorResponse)
                            if (!request.isForMainFrame) return
                            pageError = "主文档 HTTP " + errorResponse.statusCode
                        }

                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest,
                        ): WebResourceResponse? {
                            val url = request.url.toString()
                            // 网页自己带的 Referer / UA 往往就是拉流必需的，连同地址一起交回去
                            if (url.looksLikeMediaRequest()) {
                                mediaHits.incrementAndGet()
                                mainHandler.post { lastMedia = url.shortMediaUrl() }
                                report(url, request.requestHeaders.mediaHeaders())
                            }
                            return null
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            view.injectSniffScript()
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            super.onPageFinished(view, url)
                            view.injectSniffScript()
                        }
                    }
                    addJavascriptInterface(
                        SniffBridge(::report) { pageState = it.orEmpty() },
                        SNIFF_BRIDGE_NAME,
                    )
                    // 页面自己的 JS 报错也收着：白屏时能分清是脚本崩了还是站点拒绝 WebView。
                    // 返回 false 和 TVBox 一致，别把日志吞掉影响页面自身的错误处理。
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                            val text = message.message().orEmpty()
                            if (text.contains("error", ignoreCase = true) && jsError.isBlank()) {
                                jsError = "JS: " + text.take(48)
                            }
                            return false
                        }
                    }
                    loadUrl(
                        targetUrl,
                        if (referer.isNullOrBlank()) emptyMap() else mapOf("Referer" to referer),
                    )
                    // 斗鱼这类页挂着长连接，onPageFinished 常常迟到甚至不来，
                    // 而注入脚本只挂在 onPageFinished 上，于是自检永远是空的。
                    // 这里按时间补两枪，保证「节点/视频/正文/标题」一定测得出来。
                    postDelayed({ if (url == targetUrl) injectSniffScript() }, 3_000L)
                    postDelayed({ if (url == targetUrl) injectSniffScript() }, 9_000L)
                }.also { webView = it }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (showPage) {
            // 网页露出来给用户点：顶部只留一条提示，其余区域交给 WebView 处理触摸
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color(0xCC000000))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCancel) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = Color.White,
                        )
                    }
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showPage = false }) {
                        Text("收起", color = Color.White)
                    }
                }
                // 把真正加载的地址亮出来：白屏到底是地址不对、还是站点不给渲染，一眼能分清
                Text(
                    text = "页面 " + targetUrl.take(64),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFBDBDBD),
                    modifier = Modifier.padding(start = 8.dp, bottom = 2.dp),
                )
            }
        } else {
            // 静默模式的遮罩：完全不透明，网页一点都不露出来，只留进度和「取消」，
            // 需要手动处理时才点「显示网页」把页面展开。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF000000))
                    .pointerInput(Unit) { detectTapGestures { } },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { showPage = true }) { Text("显示网页") }
                        OutlinedButton(onClick = onCancel) { Text("取消") }
                    }
                }
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White,
                    )
                }
            }
        }
    }

    // 先等页面在后台自己起播；等不到就只改提示文案，不自动把网页摊开
    LaunchedEffect(pageUrl) {
        delay(SNIFF_TIMEOUT_MS)
        if (!reported.get()) {
            hintText = if (pageState.isBlank()) {
                "还没抓到播放地址，可以点「显示网页」手动处理"
            } else {
                "还没抓到播放地址，可以点「显示网页」手动处理（$pageState）"
            }
        }
        delay(SNIFF_GIVEUP_MS)
        if (!reported.get()) {
            // 把页面自检和原生侧的观察一起带出去：能分清是页面没起播，还是抓到了地址但不可用
            val diag = buildList {
                if (pageError.isNotBlank()) add(pageError)
                add("媒体请求 " + mediaHits.get() + " 条")
                if (lastMedia.isNotBlank()) add("最近 " + lastMedia)
                add("标题 " + webView?.title.orEmpty().take(12).ifBlank { "空" })
                if (pageState.isNotBlank()) add(pageState)
                if (jsError.isNotBlank()) add(jsError)
            }
            latestOnFailed(SNIFF_TIMEOUT_MESSAGE + "（" + diag.joinToString("；") + "）")
        }
    }

    // 退出嗅探或 Activity 销毁时释放 WebView
    DisposableEffect(pageUrl) {
        onDispose {
            webView?.let { view ->
                runCatching {
                    view.stopLoading()
                    view.loadUrl("about:blank")
                    view.removeJavascriptInterface(SNIFF_BRIDGE_NAME)
                    view.webViewClient = WebViewClient()
                    view.destroy()
                }
            }
            webView = null
        }
    }
}

/** 注入网页的 JS 桥：脚本调用 `window.__vsSniff(url)` 把地址交回原生层。 */
private class SniffBridge(
    private val onUrl: (String?) -> Unit,
    private val onState: (String?) -> Unit,
) {
    @JavascriptInterface
    fun post(url: String?) = onUrl(url)

    /** 页面自检结果：白屏时靠它判断是脚本没跑还是播放器没初始化。 */
    @JavascriptInterface
    fun state(text: String?) = onState(text)
}

/** 注入嗅探脚本：hook 媒体元素的 play / src，再配合 MutationObserver 与轮询兜底。 */
private fun WebView.injectSniffScript() {
    runCatching { evaluateJavascript(SNIFF_SCRIPT, null) }
}

/** 请求地址看着像媒体文件（忽略 `?query` 与 `#hash`）。 */
private fun String.looksLikeMediaRequest(): Boolean {
    val path = substringBefore('#').substringBefore('?').lowercase()
    return SNIFF_MEDIA_SUFFIXES.any { path.endsWith(it) }
}

/**
 * 斗鱼房间页的地址必须是「域名 + 房间号」。
 *
 * 订阅里的 id 只要多带一个字符（`?rid=`、`$`、分组前缀、双层域名），拼出来就是个不存在的房间，
 * 服务端返回的页面白底、只剩页脚、`<title>` 为空 —— 看起来像白屏，其实地址就是错的。
 * 只要能从地址里认出房间号，就重拼成标准房间页。
 */
private fun normalizePageUrl(url: String): String {
    val trimmed = url.trim()
    if (!trimmed.contains("douyu.com", ignoreCase = true)) return trimmed
    val rid = Regex("douyu\\.com/(\\d{3,})").find(trimmed)?.groupValues?.get(1)
        ?: Regex("\\d{5,}").find(trimmed)?.value
        ?: return trimmed
    return "https://www.douyu.com/$rid"
}

/**
 * 诊断用：只留主机名和最后一段路径，够看出是哪个 CDN、哪种流，又不会把整串 token 塞进界面。
 */
private fun String.shortMediaUrl(): String {
    val noQuery = substringBefore('?')
    val host = noQuery.substringAfter("://").substringBefore('/')
    val tail = noQuery.substringAfterLast('/').take(18)
    return host.take(24) + "/" + tail
}

/**
 * 网页直播直出的多是 http-flv（斗鱼就是 `hou3a.douyucdn2.cn/live/xxx.flv?wsAuth=...&token=...`），
 * 而 ExoPlayer 没有 FLV 解析器，原样交给它必然播不了。
 *
 * 这类 CDN 的 token 对 HLS 同样有效：只把路径后缀换成 `.m3u8`，其余参数原样保留，
 * 就能拿到标准的 `#EXTM3U` 主清单（实测不需要 Referer、也不需要 Cookie）。
 */
private fun String.toPlayableUrl(): String {
    val queryStart = indexOf('?').let { if (it < 0) length else it }
    val path = substring(0, queryStart)
    if (!path.endsWith(".flv", ignoreCase = true)) return this
    return path.dropLast(4) + ".m3u8" + substring(queryStart)
}

/**
 * 嗅探到的地址到底能不能播。
 *
 * 网页里能拉、播放器一拉就 403（缺 Cookie）的情况很常见，此时返回的是一坨 HTML，
 * ExoPlayer 按 .m3u8 去解析就会报 `Input does not start with the #EXTM3U header`。
 * 这里拉前几百字节验文件头：验不过就丢掉，继续等下一个地址。
 */
private fun isUsableMediaUrl(url: String, headers: Map<String, String>): Boolean = runCatching {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 8_000
        readTimeout = 8_000
        instanceFollowRedirects = true
        headers.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) setRequestProperty(key, value)
        }
    }
    try {
        if (connection.responseCode !in 200..299) return false
        val head = ByteArray(512)
        val read = connection.inputStream.use { it.read(head) }
        if (read <= 0) return false
        val text = String(head, 0, read, Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        when {
            path.endsWith(".m3u8") -> text.startsWith("#EXTM3U")
            path.endsWith(".flv") -> text.startsWith("FLV")
            else -> true
        }
    } finally {
        runCatching { connection.disconnect() }
    }
}.getOrDefault(false)

/**
 * 只挑出拉流必需的头（Referer / Origin / User-Agent）。
 * 网页请求里的 Range、Accept-Encoding 之类照搬给播放器会让拖流失败。
 */
private fun Map<String, String>.mediaHeaders(): Map<String, String> = buildMap {
    this@mediaHeaders.forEach { (key, value) ->
        SNIFF_PASS_HEADERS[key.lowercase()]?.let { put(it, value) }
    }
}

private val SNIFF_PASS_HEADERS = mapOf(
    "referer" to "Referer",
    "origin" to "Origin",
    "user-agent" to "User-Agent",
)

/** 先给页面这么多时间自动起播；还没动静就把网页露出来让用户点。 */
private const val SNIFF_TIMEOUT_MS = 15_000L

/** 之后还能再等这么久，留给用户手动点播放按钮。 */
private const val SNIFF_GIVEUP_MS = 105_000L

private const val SNIFF_TIMEOUT_MESSAGE = "没有抓到播放地址，可以重试或换一个源"

/**
 * 嗅探用的 UA 必须是桌面 Chrome，与 TVBox 的 `Utils.UaWinChrome` 保持一致。
 *
 * 移动 UA 会被斗鱼这类站识别成「手机访问」，直接跳到下载 App 的移动站，房间页根本不起播，
 * 嗅探只能空等到超时（TVBox 的逻辑也是：UA 里没有 Mozilla 就强制换成桌面 Chrome）。
 */
private const val SNIFF_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/94.0.4606.54 Safari/537.36"

private const val SNIFF_BRIDGE_NAME = "__vsSniff"

private val SNIFF_MEDIA_SUFFIXES = listOf(".m3u8", ".flv", ".mp4", ".m4v", ".mpd", ".m4a")

/**
 * 注入脚本只做两件极轻的事：试播一次、把自检结果报回来。
 *
 * 拉流请求（m3u8 / flv / ts）全都会经过原生的 `shouldInterceptRequest`，
 * 不需要靠扫 `<video>.src` 来抓，所以这里既不 hook `HTMLMediaElement`，也不观察 DOM。
 * 之前那套 prototype hook + MutationObserver + 定时全量扫描，在斗鱼这种上万节点的页面上
 * 会把渲染线程占死，播放器初始化不出来，页面直接白屏。
 */
private val SNIFF_SCRIPT = """
(function() {
    if (window.__vsReady) { return; }
    window.__vsReady = true;
    function tryPlay() {
        try {
            var videos = document.querySelectorAll('video');
            for (var i = 0; i < videos.length && i < 3; i++) {
                videos[i].muted = true;
                if (videos[i].paused) { videos[i].play(); }
            }
        } catch (e) {}
    }
    // 第二重保险：原生 shouldInterceptRequest 抓不到时，播放器往往已经把地址挂在 video 上了。
    // 只读、不点、不改页面，扫到的地址一律交给原生层校验，验不过不会播。
    function collect() {
        var out = [];
        function push(u) {
            if (u && typeof u === 'string' && u.indexOf('blob:') !== 0
                && u.indexOf('data:') !== 0 && out.indexOf(u) < 0) out.push(u);
        }
        function scan(doc, depth) {
            if (!doc || depth > 2) return;
            try {
                var vs = doc.querySelectorAll('video');
                for (var i = 0; i < vs.length; i++) { push(vs[i].currentSrc); push(vs[i].src); }
            } catch (e) {}
            try {
                var fs = doc.querySelectorAll('iframe');
                for (var i = 0; i < fs.length && i < 2; i++) {
                    try { var d = fs[i].contentDocument; if (d) scan(d, depth + 1); } catch (e) {}
                }
            } catch (e) {}
        }
        scan(document, 0);
        for (var k = 0; k < out.length && k < 6; k++) {
            try { window.__vsSniff.post(out[k]); } catch (e) {}
        }
        return out.length;
    }
    setTimeout(tryPlay, 2500);
    setTimeout(tryPlay, 5000);
    setTimeout(collect, 3000);
    setTimeout(collect, 6500);
    setTimeout(collect, 11000);
    setTimeout(function() {
        try {
            window.__vsSniffState(
                '节点 ' + document.querySelectorAll('*').length
                + ' 视频 ' + document.querySelectorAll('video').length
                + ' 正文 ' + (document.body ? document.body.innerText.length : -1)
                + ' 标题 ' + (document.title || '').slice(0, 12)
            );
        } catch (e) {}
    }, 6000);
})();
""".trimIndent()

/**
 * 播放进度条：半透明轨道 + 缓冲段 + 主题色渐变已播段 + 白边圆点。
 * 支持点击跳转与按住拖动（拖动时圆点放大）。
 */
@Composable
private fun VeraProgressBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    onSeek: (Long) -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val playedColor = lerp(primary, Color.White, 0.3f)
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    if (durationMs > 0L) {
                        val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                        onSeek((fraction * durationMs).toLong())
                    }
                }
            }
            .pointerInput(durationMs) {
                detectDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragFraction = if (durationMs > 0L) {
                            (offset.x / size.width).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragFraction = (dragFraction + dragAmount.x / size.width).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        if (durationMs > 0L) {
                            onSeek((dragFraction * durationMs).toLong())
                        }
                        dragging = false
                    },
                    onDragCancel = { dragging = false },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val trackHeight = 4.dp.toPx()
            val centerY = size.height / 2f
            val currentFraction = (if (dragging) {
                dragFraction
            } else if (durationMs > 0L) {
                positionMs.toFloat() / durationMs
            } else {
                0f
            }).coerceIn(0f, 1f)
            val bufferedFraction = (if (durationMs > 0L) {
                bufferedMs.toFloat() / durationMs
            } else {
                0f
            }).coerceIn(0f, 1f)
            val trackTop = centerY - trackHeight / 2f

            fun drawTrack(fraction: Float, color: Color) {
                if (fraction <= 0f) return
                drawRoundRect(
                    color = color,
                    topLeft = Offset(0f, trackTop),
                    size = Size(size.width * fraction, trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f),
                )
            }

            // 轨道 → 缓冲 → 已播（渐变），三层叠加
            drawTrack(1f, Color.White.copy(alpha = 0.22f))
            drawTrack(bufferedFraction, Color.White.copy(alpha = 0.4f))
            if (currentFraction > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(primary, playedColor)),
                    topLeft = Offset(0f, trackTop),
                    size = Size(size.width * currentFraction, trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f),
                )
            }

            // 圆点：普通 11dp，拖动放大到 15dp，白色描边
            val thumbRadius = (if (dragging) 7.5.dp else 5.5.dp).toPx()
            val thumbCenter = Offset(size.width * currentFraction, centerY)
            drawCircle(color = primary, radius = thumbRadius, center = thumbCenter)
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = thumbCenter,
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}

/** 滑满一屏的默认快进时长，实际值由设置里的「滑动调进度快慢」覆盖。 */
private const val DEFAULT_SEEK_SPAN_MS = 90_000f

/** 长按临时倍速的显示文案。 */
private const val BOOST_SPEED_LABEL = "2.0x"

/** 亮度/音量提示在停止操作后保留多久。 */
private const val HUD_LINGER_MS = 700L

/** 双击播放/暂停图标停留时长。 */
private const val FLASH_LINGER_MS = 500L

/** 控制栏（进度条/播放按钮/标题栏）多久没操作就自动收起。 */
private const val CONTROLS_HIDE_DELAY_MS = 4_000L

/** 自动隐藏的检查间隔，越小越跟手，越大越省电。 */
private const val CONTROLS_HIDE_TICK_MS = 250L

private const val DRAG_NONE = 0
private const val DRAG_SEEK = 1
private const val DRAG_BRIGHTNESS = 2
private const val DRAG_VOLUME = 3

/** 音量手势增益：为 1 时滑满一屏变化 100%，2 表示半屏即可到满音量。 */
private const val VOLUME_DRAG_GAIN = 2f

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** 字幕层刷新间隔：进度状态 500ms 一次太糊，字幕要自己按 100ms 取一次播放位置。 */
private const val SUBTITLE_TICK_MS = 100L

/** 字幕时间轴每次微调的步长（最小档）。 */
private const val SUBTITLE_OFFSET_STEP_MS = 500L

/** 时间轴步长档位：细调用 0.5 秒，整段错位直接 5 秒、30 秒。 */
private val SUBTITLE_STEP_OPTIONS = listOf(500L, 5_000L, 30_000L)

private val SUBTITLE_SCALE_LABELS = listOf("小", "中", "大")

/** 外挂字幕的字号档位。 */
private fun subtitleFontSize(scale: Int): TextUnit = when (scale.coerceIn(0, 2)) {
    0 -> 15.sp
    1 -> 19.sp
    else -> 24.sp
}

/** 字幕用黑描边阴影压住画面：亮场景下纯白字会糊成一片。 */
private val SUBTITLE_SHADOW = Shadow(color = Color.Black, blurRadius = 8f)

private fun formatSubtitleOffset(offsetMs: Long): String = when {
    offsetMs == 0L -> "0 秒"
    offsetMs > 0L -> "+" + "%.1f".format(offsetMs / 1000f) + " 秒"
    else -> "-" + "%.1f".format(-offsetMs / 1000f) + " 秒"
}

/**
 * 播放信息叠加层：控制栏隐藏时在右上角显示「已播 / 总时长 · 电量 · 系统时间」。
 * 电量走系统广播即时刷新（插拔电源立刻跟上），另有 30 秒兜底轮询；
 * 时钟 10 秒对一次，够准又不费电。
 */
@Composable
private fun PlaybackInfoOverlay(
    positionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var clock by remember { mutableStateOf("") }
    var battery by remember { mutableIntStateOf(-1) }
    var charging by remember { mutableStateOf(false) }

    // 插拔电源由系统广播即时通知，收到后立刻重读电量与充电状态
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
                    battery = batteryPercent(it)
                    charging = isCharging(it)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    // 兜底轮询：个别机型不派发电源广播，每 30 秒对一次
    LaunchedEffect(Unit) {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        while (true) {
            context.registerReceiver(null, filter)?.let {
                battery = batteryPercent(it)
                charging = isCharging(it)
            }
            delay(30_000L)
        }
    }

    LaunchedEffect(Unit) {
        val format = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clock = format.format(Date())
            delay(10_000L)
        }
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x66000000))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = formatPlaybackPosition(positionMs.coerceAtLeast(0L)),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
        )
        if (durationMs > 0L) {
            Text(
                text = "/ ${formatPlaybackPosition(durationMs)}",
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (battery >= 0) {
            // 充电中才显示闪电图标
            if (charging) {
                Icon(
                    imageVector = Icons.Rounded.BatteryChargingFull,
                    contentDescription = "充电中",
                    tint = Color(0xFF7ED37E),
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = "$battery%",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (clock.isNotEmpty()) {
            Text(
                text = clock,
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/** 从电量广播里读剩余百分比，读不到返回 -1。 */
private fun batteryPercent(intent: Intent): Int {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (level >= 0 && scale > 0) level * 100 / scale else -1
}

/** 是否在充电：插上电源就算，个别设备再看充电状态字段。 */
private fun isCharging(intent: Intent): Boolean {
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    if (plugged != 0) return true
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
    return status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
}

/** 步长标签：0.5 秒 / 5 秒 / 30 秒。 */
private fun formatStepLabel(stepMs: Long): String =
    if (stepMs % 1000L == 0L) "${stepMs / 1000L} 秒" else "%.1f 秒".format(stepMs / 1000f)

/** 把当前偏移回填到输入框，省得用户自己算已经调了多少。 */
private fun formatOffsetInput(offsetMs: Long): String = "%.1f".format(offsetMs / 1000f)

/** 找出当前时间点该显示的字幕，二分查找，几千条素材也不会掉帧。 */
private fun cueAt(cues: List<SubtitleCue>, positionMs: Long): String? {
    if (cues.isEmpty()) return null
    var low = 0
    var high = cues.size - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val cue = cues[mid]
        when {
            cue.endMs < positionMs -> low = mid + 1
            cue.startMs > positionMs -> high = mid - 1
            else -> return cue.text
        }
    }
    return null
}

/**
 * 画面比例档位。
 * 前三档改的是拉伸方式（原始比例、裁剪去黑边、拉伸变形），
 * 后面的固定比例把视频区框成这个宽高比，再用 ZOOM 把画面填进框里。
 */
private enum class VideoAspectMode(val label: String, val resizeMode: Int, val fixedRatio: Float?) {
    FIT("自适应（按片源比例）", AspectRatioFrameLayout.RESIZE_MODE_FIT, null),
    ZOOM("裁剪铺满（去黑边）", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, null),
    STRETCH("拉伸铺满（会变形）", AspectRatioFrameLayout.RESIZE_MODE_FILL, null),
    R16_9("16 : 9", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, 16f / 9f),
    R4_3("4 : 3", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, 4f / 3f),
    R21_9("21 : 9", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, 21f / 9f),
    R1_1("1 : 1", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, 1f),
    R9_16("9 : 16（竖屏）", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, 9f / 16f),
    CUSTOM("自定义比例…", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, null),
}

/** 自定义比例的显示名：常见比值用「宽:高」，其余用「x.xx:1」。 */
private fun formatAspectRatio(ratio: Float): String {
    val known = listOf(
        16f / 9f to "16:9",
        16f / 10f to "16:10",
        4f / 3f to "4:3",
        21f / 9f to "21:9",
        2.35f to "2.35:1",
        2.39f to "2.39:1",
        1f to "1:1",
        9f / 16f to "9:16",
        3f / 4f to "3:4",
    )
    known.firstOrNull { abs(it.first - ratio) < 0.02f }?.let { return it.second }
    return "%.2f:1".format(ratio)
}

/** 解析「16:9」「2.35」「2.35:1」三种写法；比值限制在 0.2~5，防极端值把画面压成一条线。 */
private fun parseAspectRatioInput(text: String): Float? {
    val raw = text.trim().replace('：', ':').replace('/', ':').replace(" ", "")
    if (raw.isEmpty()) return null
    val parts = raw.split(':').filter { it.isNotEmpty() }
    val ratio = if (parts.size == 2) {
        val w = parts[0].toFloatOrNull()
        val h = parts[1].toFloatOrNull()
        if (w != null && h != null && w > 0f && h > 0f) w / h else null
    } else {
        raw.toFloatOrNull()
    }
    return ratio?.takeIf { it in 0.2f..5f }
}

/** 把当前轨道表里的文本轨整理成面板可用的条目。 */
private fun Tracks.toTextTrackEntries(): List<TextTrackEntry> =
    groups.filter { it.type == C.TRACK_TYPE_TEXT }.mapIndexed { index, group ->
        val format = group.getTrackFormat(0)
        val label = format.label?.takeIf { it.isNotBlank() }
            ?: format.language?.takeIf { it.isNotBlank() }
            ?: "字幕 ${index + 1}"
        TextTrackEntry(group.mediaTrackGroup, label, group.isSelected)
    }

/** 开 / 关片源自带字幕：关掉是靠禁用文本轨，不清轨道表。 */
private fun setEmbeddedSubtitle(player: Player, enabled: Boolean) {
    runCatching {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .build()
    }
}

/** 手动指定一条内嵌字幕轨。 */
private fun selectTextTrack(player: Player, entry: TextTrackEntry) {
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .setOverrideForType(TrackSelectionOverride(entry.group, 0))
        .build()
}

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

private fun adjustBrightness(activity: Activity?, delta: Float): Float? {
    val window = activity?.window ?: return null
    val attributes = window.attributes
    val current = if (attributes.screenBrightness < 0f) 0.5f else attributes.screenBrightness
    val target = (current + delta).coerceIn(0.02f, 1f)
    attributes.screenBrightness = target
    window.attributes = attributes
    return target
}

private fun adjustVolume(context: Context, delta: Float): Float? {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    if (max <= 0) return null
    val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
    val target = (current + delta * max).roundToInt().coerceIn(0, max)
    if (target != current) {
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }
    return target.toFloat() / max
}

/** 亮度/音量手势的浮层：图标 + 百分比 + 进度条。 */
@Composable
private fun BoxScope.GestureLevelHud(
    value: Float?,
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
) {
    if (value == null) return
    val percent = value.coerceIn(0f, 1f)
    Column(
        modifier = modifier
            .width(88.dp)
            .background(Color(0xCC000000), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Text(
            text = "${(percent * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(Color(0x4DFFFFFF), RoundedCornerShape(2.dp)),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(percent)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.7f),
        )
    }
}

@Composable
private fun GestureHelpLine(gesture: String, description: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = gesture,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(110.dp),
        )
        Text(text = description, style = MaterialTheme.typography.bodyMedium)
    }
}
