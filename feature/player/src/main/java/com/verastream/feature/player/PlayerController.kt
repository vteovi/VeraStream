package com.verastream.feature.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.verastream.core.common.AppResult
import com.verastream.core.common.originOf
import com.verastream.core.datastore.AppSettings
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DataError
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
 * 不持有 Activity，只有 ExoPlayer 与仓库依赖，便于单测时替换。
 */
@OptIn(UnstableApi::class)
class PlayerController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val vodRepository: VodRepository,
    private val historyRepository: HistoryRepository,
    private val sourceRepository: SourceRepository,
    private val settingsRepository: SettingsRepository,
    private val headerInjector: HeaderInjector,
) {

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var player: ExoPlayer? = null
    private var settings: AppSettings = AppSettings()
    private var progressJob: Job? = null
    private var lastSavedAt = 0L

    fun attach(exoPlayer: ExoPlayer) {
        player = exoPlayer
        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(playing = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update { it.copy(buffering = playbackState == Player.STATE_BUFFERING) }
                if (playbackState == Player.STATE_ENDED) {
                    if (settings.autoPlayNext && _state.value.hasNextEpisode) {
                        playNextEpisode()
                    } else {
                        saveProgress()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update {
                    it.copy(
                        loading = false,
                        buffering = false,
                        error = DataError.Parse("播放失败（${error.errorCodeName}），可尝试切换线路"),
                    )
                }
            }
        })
        startProgressLoop()
    }

    fun load(target: PlaybackTarget) {
        scope.launch {
            settings = settingsRepository.current()
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    title = target.vodName,
                    speed = settings.defaultSpeed,
                )
            }
            player?.setPlaybackSpeed(settings.defaultSpeed)

            when (val result = vodRepository.resolvePlayback(target)) {
                is AppResult.Success -> {
                    val resolved = result.value
                    _state.update {
                        it.copy(
                            loading = false,
                            detail = resolved.detail,
                            lineIndex = resolved.lineIndex,
                            episodeIndex = resolved.episodeIndex,
                        )
                    }
                    applyHeaders(resolved.detail.summary.sourceId)
                    playCurrent(target.positionMs)
                }

                is AppResult.Failure -> _state.update {
                    it.copy(loading = false, error = result.error)
                }
            }
        }
    }

    fun togglePlay() {
        val player = player ?: return
        if (player.isPlaying) player.pause() else player.play()
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs) }
    }

    fun setSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    fun selectLine(index: Int) {
        val target = _state.value.detail ?: return
        if (index !in target.lines.indices) return
        _state.update { it.copy(lineIndex = index, episodeIndex = 0) }
        playCurrent(0L)
    }

    fun selectEpisode(index: Int) {
        val state = _state.value
        val episodes = state.line?.episodes ?: return
        if (index !in episodes.indices) return
        _state.update { it.copy(episodeIndex = index) }
        playCurrent(0L)
    }

    fun playNextEpisode() {
        val state = _state.value
        if (!state.hasNextEpisode) return
        _state.update { it.copy(episodeIndex = state.episodeIndex + 1) }
        playCurrent(0L)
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

    fun release() {
        saveProgress()
        progressJob?.cancel()
        player = null
    }

    private fun playCurrent(startPositionMs: Long) {
        val player = player ?: return
        val episode = _state.value.episode ?: run {
            _state.update { it.copy(loading = false, error = DataError.Empty("该线路没有可播放的分集")) }
            return
        }
        if (!episode.playable) {
            _state.update { it.copy(loading = false, error = DataError.Unsupported("该分集地址不可直接播放")) }
            return
        }
        _state.update { it.copy(loading = true, error = null, buffering = true) }
        val mediaItem = MediaItem.Builder()
            .setUri(episode.url)
            .setMediaId("${_state.value.lineIndex}-${_state.value.episodeIndex}")
            .build()
        player.setMediaItem(mediaItem, startPositionMs.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = true
    }

    private fun applyHeaders(sourceId: Long) {
        scope.launch {
            val source = sourceRepository.getSource(sourceId)
            headerInjector.headers = buildMap {
                put("User-Agent", settings.userAgent.ifBlank { AppSettings.DEFAULT_USER_AGENT })
                val referer = settings.referer.ifBlank {
                    source?.let { originOf(it.apiUrl) }.orEmpty()
                }
                if (referer.isNotBlank()) put("Referer", referer)
            }
        }
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val ep = player
                if (ep != null) {
                    val position = ep.currentPosition
                    val duration = ep.duration.takeIf { it > 0L } ?: 0L
                    _state.update { it.copy(positionMs = position, durationMs = duration) }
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
    }
}
