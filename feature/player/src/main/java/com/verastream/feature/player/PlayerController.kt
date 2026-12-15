package com.verastream.feature.player

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.verastream.core.common.AppResult
import com.verastream.core.common.originOf
import com.verastream.core.datastore.AppSettings
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DataError
import com.verastream.core.model.Episode
import com.verastream.core.model.PlaybackTarget
import com.verastream.core.model.WatchHistoryEntry
import com.verastream.data.library.HistoryRepository
import com.verastream.data.source.SourceRepository
import com.verastream.data.source.VodRepository
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 播放器控制逻辑：解析播放地址、切换线路/分集、保存进度。
 * 由 [PlaybackEngine] 持有，跟随进程生命周期存活，不依赖任何 Activity。
 */
@OptIn(UnstableApi::class)
class PlayerController(
    private val scope: CoroutineScope,
    private val vodRepository: VodRepository,
    private val historyRepository: HistoryRepository,
    private val sourceRepository: SourceRepository,
    private val settingsRepository: SettingsRepository,
    private val headerInjector: HeaderInjector,
) {

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    /** 播放器只能在主线程操作，子线程进来的调用统一投递到这里。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    private var player: Player? = null
    private var settings: AppSettings = AppSettings()
    /** 源级别的默认请求头，分集自己带请求头时会覆盖它。 */
    private var baseHeaders: Map<String, String> = emptyMap()
    private var progressJob: Job? = null
    private var lastSavedAt = 0L
    private var lastTarget: PlaybackTarget? = null
    /** 正在解析的播放请求；新请求/退出播放时会取消它。 */
    private var loadJob: Job? = null
    /** 播放请求序号：慢请求晚到时用它判断结果是否已经过期。 */
    private var loadToken = 0
    /** 本次播放是网页嗅探类源：详情里只有网页地址，换集必须重新解析。 */
    private var needsSniffResolve = false

    /** 当前正在使用的播放内核（本机 ExoPlayer 或投屏 CastPlayer）。 */
    val currentPlayer: Player? get() = player

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(playing = isPlaying) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update {
                it.copy(
                    buffering = playbackState == Player.STATE_BUFFERING,
                    // 播放器真正就绪/播完后，首帧加载态必须一起清掉，否则中间会一直转圈
                    loading = if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                        false
                    } else {
                        it.loading
                    },
                )
            }
            if (playbackState == Player.STATE_ENDED) {
                if (settings.autoPlayNext && _state.value.hasNextEpisode) {
                    playNextEpisode()
                } else {
                    saveProgress()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // 附带实际播放的地址（域名+最后一段路径），便于区分是线路地址问题还是解析后的地址问题
            val where = _state.value.episode?.url?.let(::briefUrl).orEmpty()
            val detail = if (where.isBlank()) "" else "：$where"
            _state.update {
                it.copy(
                    loading = false,
                    buffering = false,
                    error = DataError.Parse(
                        "播放失败（${error.errorCodeName}）$detail，可尝试切换线路",
                    ),
                )
            }
        }
    }

    init {
        startProgressLoop()
    }

    fun attach(target: Player) {
        if (player === target) return
        player?.removeListener(playerListener)
        player = target
        target.addListener(playerListener)
    }

    /** 在本地播放与投屏之间切换内核，把当前分集与进度迁移到新内核。 */
    fun switchPlayer(target: Player, positionMs: Long, playWhenReady: Boolean) {
        if (player === target) return
        attach(target)
        val state = _state.value
        val episode = state.episode ?: return
        _state.update { it.copy(buffering = true) }
        target.setMediaItem(buildMediaItem(state, episode), positionMs.coerceAtLeast(0L))
        target.prepare()
        target.playWhenReady = playWhenReady
    }

    fun setCastAvailable(available: Boolean) {
        _state.update { it.copy(castAvailable = available) }
    }

    fun setCasting(casting: Boolean) {
        _state.update { it.copy(casting = casting, buffering = casting) }
    }

    fun load(target: PlaybackTarget) {
        lastTarget = target
        // 上一个目标可能还在解析（慢源要等十几秒），不取消的话它晚到会把新视频顶掉
        loadJob?.cancel()
        val token = ++loadToken
        loadJob = scope.launch {
            settings = settingsRepository.current()
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    title = target.vodName,
                    speed = settings.defaultSpeed,
                    // 换目标/重试时先清掉上一次的嗅探状态
                    sniffing = false,
                    sniffPageUrl = null,
                    sniffHeaders = emptyMap(),
                )
            }
            player?.setPlaybackSpeed(settings.defaultSpeed)

            val result = vodRepository.resolvePlayback(target)
            // 解析期间又换了目标，或者用户已经退出播放页：这次结果直接丢弃
            if (token != loadToken || !isActive) return@launch

            when (result) {
                is AppResult.Success -> {
                    val resolved = result.value
                    val sniffUrl = resolved.sniffUrl
                    needsSniffResolve = sniffUrl != null
                    _state.update {
                        it.copy(
                            loading = false,
                            detail = resolved.detail,
                            lineIndex = resolved.lineIndex,
                            episodeIndex = resolved.episodeIndex,
                            // 只给到网页地址时分集自己播不了，先交给嗅探层找真实流地址
                            sniffing = sniffUrl != null,
                            sniffPageUrl = sniffUrl,
                            sniffHeaders = resolved.sniffHeaders,
                        )
                    }
                    applyHeaders(resolved.detail.summary.sourceId)
                    if (sniffUrl == null) playCurrent(target.positionMs)
                }

                is AppResult.Failure -> _state.update {
                    it.copy(loading = false, error = result.error)
                }
            }
        }
    }

    /** 网页嗅探到真实媒体地址后开始播放；[sniffedHeaders] 是网页拉流时自带的请求头。 */
    fun startSniffed(mediaUrl: String, sniffedHeaders: Map<String, String> = emptyMap()) {
        // 嗅探回调来自 WebView 的子线程，Media3 只允许主线程碰播放器，
        // 否则抛 IllegalStateException: Player is accessed on the wrong thread
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { startSniffed(mediaUrl, sniffedHeaders) }
            return
        }
        if (mediaUrl.isBlank()) {
            sniffFailed("未嗅探到播放地址，可能需要在网页里点一下播放")
            return
        }
        val player = player ?: return
        val state = _state.value
        val episode = state.episode ?: return
        _state.update {
            it.copy(
                sniffing = false,
                sniffPageUrl = null,
                sniffHeaders = emptyMap(),
                loading = true,
                error = null,
                buffering = true,
            )
        }
        // 嗅探出来的地址同样要带 Referer / User-Agent 才拉得到流：
        // 网页自己拉流时带的头最准，优先于源/分集的默认头
        headerInjector.headers = baseHeaders + episode.headers + sniffedHeaders
        player.setMediaItem(buildMediaItem(state, episode, mediaUrl))
        player.prepare()
        player.playWhenReady = true
    }

    /** 网页嗅探失败：结束嗅探态，给出可重试的错误。 */
    fun sniffFailed(message: String) {
        _state.update {
            it.copy(
                sniffing = false,
                sniffPageUrl = null,
                sniffHeaders = emptyMap(),
                loading = false,
                buffering = false,
                error = DataError.Parse(message),
            )
        }
    }

    /** 重试上一次的播放请求。 */
    fun retry() {
        lastTarget?.let(::load)
    }

    /** 用户主动结束播放：停播、清空媒体与状态，便于下次重新进入。 */
    fun stop() {
        loadToken++
        loadJob?.cancel()
        saveProgress()
        player?.stop()
        player?.clearMediaItems()
        lastTarget = null
        needsSniffResolve = false
        _state.update { PlayerUiState(loading = false, castAvailable = it.castAvailable) }
    }

    fun togglePlay() {
        val player = player ?: return
        if (player.isPlaying) player.pause() else player.play()
    }

    /** 暂停播放：保留媒体与进度，方便从通知栏或重新进入时继续。 */
    fun pause() {
        player?.pause()
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs) }
    }

    fun setSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    /** 长按画面时临时倍速播放，松手恢复用户设定的倍速。 */
    fun startSpeedBoost() {
        if (_state.value.boosting) return
        player?.setPlaybackSpeed(BOOST_SPEED)
        _state.update { it.copy(boosting = true) }
    }

    fun stopSpeedBoost() {
        if (!_state.value.boosting) return
        player?.setPlaybackSpeed(_state.value.speed)
        _state.update { it.copy(boosting = false) }
    }

    fun selectLine(index: Int) {
        val target = _state.value.detail ?: return
        if (index !in target.lines.indices) return
        _state.update { it.copy(lineIndex = index, episodeIndex = 0) }
        if (needsSniffResolve) reloadCurrent() else playCurrent(0L)
    }

    fun selectEpisode(index: Int) {
        val state = _state.value
        val episodes = state.line?.episodes ?: return
        if (index !in episodes.indices) return
        _state.update { it.copy(episodeIndex = index) }
        if (needsSniffResolve) reloadCurrent() else playCurrent(0L)
    }

    fun playNextEpisode() {
        val state = _state.value
        if (!state.hasNextEpisode) return
        _state.update { it.copy(episodeIndex = state.episodeIndex + 1) }
        if (needsSniffResolve) reloadCurrent() else playCurrent(0L)
    }

    /**
     * 重新解析当前线路/分集。
     * 网页嗅探类源（drpy 的 `二级='*'`）详情里只给了网页地址，换集直接播会失败，必须再走一次解析。
     */
    private fun reloadCurrent() {
        val state = _state.value
        val detail = state.detail ?: return
        load(
            PlaybackTarget(
                sourceId = detail.summary.sourceId,
                vodId = detail.summary.vodId,
                vodName = detail.summary.name,
                vodPic = detail.summary.pic,
                lineIndex = state.lineIndex,
                episodeIndex = state.episodeIndex,
                positionMs = 0L,
            ),
        )
    }

    fun toggleLock() {
        _state.update { it.copy(locked = !it.locked, controlsVisible = it.locked) }
    }

    fun setControlsVisible(visible: Boolean) {
        if (_state.value.locked) return
        _state.update { it.copy(controlsVisible = visible) }
    }

    /** 进入/退出画中画：画中画下隐藏自绘控件，退出后恢复。 */
    fun setPip(inPip: Boolean) {
        _state.update { it.copy(inPip = inPip, controlsVisible = !inPip) }
        if (inPip) saveProgress()
    }

    fun saveProgress() {
        val state = _state.value
        val detail = state.detail ?: return
        val ep = player ?: return
        val position = ep.currentPosition
        if (position <= 0L) return
        val duration = ep.duration.takeIf { it > 0L } ?: 0L
        lastSavedAt = System.currentTimeMillis()
        scope.launch {
            historyRepository.save(
                WatchHistoryEntry(
                    sourceId = detail.summary.sourceId,
                    sourceName = detail.summary.sourceName,
                    vodId = detail.summary.vodId,
                    vodName = detail.summary.name,
                    vodPic = detail.summary.pic,
                    lineName = state.line?.name,
                    lineIndex = state.lineIndex,
                    episodeIndex = state.episodeIndex,
                    episodeName = state.episode?.name,
                    positionMs = position,
                    durationMs = duration,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    private fun playCurrent(startPositionMs: Long) {
        val player = player ?: return
        val state = _state.value
        val episode = state.episode ?: run {
            _state.update { it.copy(loading = false, error = DataError.Empty("该线路没有可播放的分集")) }
            return
        }
        if (!episode.playable) {
            _state.update { it.copy(loading = false, error = DataError.Unsupported("该分集地址不可直接播放")) }
            return
        }
        _state.update {
            it.copy(
                loading = true,
                error = null,
                buffering = true,
                // 切线路/切集后上一次的嗅探网页已经没用了
                sniffing = false,
                sniffPageUrl = null,
                sniffHeaders = emptyMap(),
            )
        }
        // 爬虫解析出的地址常常要求带 Referer / User-Agent，按分集覆盖默认请求头
        headerInjector.headers = baseHeaders + episode.headers
        player.setMediaItem(buildMediaItem(state, episode), startPositionMs.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = true
    }

    /** 构造 MediaItem：标题/封面用于系统通知与锁屏，MIME 类型用于投屏接收端识别格式。 */
    private fun buildMediaItem(
        state: PlayerUiState,
        episode: Episode,
        url: String = episode.url,
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(state.title.ifBlank { "正在播放" })
            .setArtist(listOfNotNull(state.line?.name, episode.name).joinToString(" · "))
            .apply { state.detail?.summary?.pic?.takeIf { it.isNotBlank() }?.let { setArtworkUri(Uri.parse(it)) } }
            .build()
        return MediaItem.Builder()
            .setUri(url)
            .setMediaId("${state.lineIndex}-${state.episodeIndex}")
            .setMediaMetadata(metadata)
            .apply { inferMimeType(url)?.let(::setMimeType) }
            .build()
    }

    private fun inferMimeType(url: String): String? = when {
        url.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
        url.contains(".mpd", ignoreCase = true) -> MimeTypes.APPLICATION_MPD
        url.contains(".mp4", ignoreCase = true) -> MimeTypes.VIDEO_MP4
        url.contains(".flv", ignoreCase = true) -> MimeTypes.VIDEO_FLV
        else -> null
    }

    /** 错误提示里用的简短地址：域名/最后一段路径，不暴露完整参数。 */
    private fun briefUrl(url: String): String = runCatching {
        val uri = Uri.parse(url)
        val host = uri.host.orEmpty()
        val tail = uri.lastPathSegment.orEmpty()
        when {
            host.isBlank() -> tail
            tail.isBlank() -> host
            else -> "$host/$tail"
        }
    }.getOrDefault("")

    private suspend fun applyHeaders(sourceId: Long) {
        val source = sourceRepository.getSource(sourceId)
        baseHeaders = buildMap {
            put("User-Agent", settings.userAgent.ifBlank { AppSettings.DEFAULT_USER_AGENT })
            val referer = settings.referer.ifBlank {
                source?.let { originOf(it.apiUrl) }.orEmpty()
            }
            if (referer.isNotBlank()) put("Referer", referer)
        }
        headerInjector.headers = baseHeaders
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val ep = player
                if (ep != null && ep.mediaItemCount > 0) {
                    val position = ep.currentPosition
                    val duration = ep.duration.takeIf { it > 0L } ?: 0L
                    _state.update {
                        it.copy(
                            positionMs = position,
                            durationMs = duration,
                            bufferedMs = ep.bufferedPosition.coerceIn(0L, duration),
                        )
                    }
                    if (System.currentTimeMillis() - lastSavedAt >= SAVE_INTERVAL_MS && ep.isPlaying) {
                        saveProgress()
                    }
                }
                delay(PROGRESS_INTERVAL_MS)
            }
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 500L
        const val SAVE_INTERVAL_MS = 5_000L
        /** 长按临时倍速。 */
        const val BOOST_SPEED = 2f
    }
}
