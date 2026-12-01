package com.verastream.feature.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DataError
import com.verastream.core.model.PlaybackTarget
import com.verastream.core.model.VodDetail
import com.verastream.core.model.WatchHistoryEntry
import com.verastream.data.library.FavoriteRepository
import com.verastream.data.library.HistoryRepository
import com.verastream.data.source.VodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DetailUiState(
    val loading: Boolean = true,
    val detail: VodDetail? = null,
    val error: DataError? = null,
    val isFavorite: Boolean = false,
    val resume: WatchHistoryEntry? = null,
    val selectedLine: Int = 0,
    /** 是否改用外部播放器：开启后"开始播放"与选集都走外部播放。 */
    val useExternalPlayer: Boolean = false,
) {
    val hasResume: Boolean get() = resume != null && (resume.positionMs > 0L || resume.episodeIndex > 0)
}

/** 外部播放所需的最终地址与目标播放器（空包名=系统默认选择器）。 */
data class ExternalPlay(val url: String, val packageName: String)

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val favoriteRepository: FavoriteRepository,
    private val historyRepository: HistoryRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val sourceId: Long = savedStateHandle.get<Long>("sourceId") ?: 0L
    private val vodId: String = savedStateHandle.get<String>("vodId").orEmpty()

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    init {
        load()
        // 内/外部播放开关是全局设置，进入详情页时沿用上次的选择
        viewModelScope.launch {
            val settings = settingsRepository.current()
            _uiState.update { it.copy(useExternalPlayer = settings.useExternalPlayer) }
        }
        viewModelScope.launch {
            favoriteRepository.observeIsFavorite(sourceId, vodId).collect { isFavorite ->
                _uiState.update { it.copy(isFavorite = isFavorite) }
            }
        }
        viewModelScope.launch {
            val resume = historyRepository.get(sourceId, vodId)
            _uiState.update { state ->
                state.copy(
                    resume = resume,
                    selectedLine = when (val detail = state.detail) {
                        null -> resume?.lineIndex ?: state.selectedLine
                        else -> selectPlayableLine(detail, resume?.lineIndex ?: state.selectedLine)
                    },
                )
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            when (val result = vodRepository.detail(sourceId, vodId)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        loading = false,
                        detail = result.value,
                        selectedLine = selectPlayableLine(result.value, it.selectedLine),
                    )
                }

                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = result.error)
                }
            }
        }
    }

    fun selectLine(index: Int) {
        _uiState.update { it.copy(selectedLine = index) }
    }

    /** 切换内/外部播放：开启后开始播放与选集都交给外部播放器，并记住这次选择。 */
    fun setUseExternalPlayer(enabled: Boolean) {
        _uiState.update { it.copy(useExternalPlayer = enabled) }
        viewModelScope.launch { settingsRepository.setUseExternalPlayer(enabled) }
    }

    /**
     * 选出默认线路：m3u8 线路兼容性最好，优先选中；
     * 没有 m3u8 时沿用指定线路（如上次观看的），它不可播再回退到第一条可播放的，
     * 避免默认选中空线路导致点"开始播放"没反应。
     */
    private fun selectPlayableLine(detail: VodDetail, preferred: Int): Int {
        val lines = detail.lines
        if (lines.isEmpty()) return 0
        lines.indexOfFirst { it.hasPlayableM3u8 }.takeIf { it >= 0 }?.let { return it }
        if (preferred in lines.indices && lines[preferred].episodes.any { it.playable }) return preferred
        return lines.indexOfFirst { it.episodes.any { it.playable } }.takeIf { it >= 0 } ?: 0
    }

    fun toggleFavorite() {
        val detail = _uiState.value.detail ?: return
        viewModelScope.launch {
            val current = _uiState.value.isFavorite
            if (current) {
                favoriteRepository.remove(detail.summary.sourceId, detail.summary.vodId)
            } else {
                favoriteRepository.add(detail.summary)
            }
        }
    }

    /** 从第一集开始播放，或从上次位置继续。 */
    fun buildTarget(episodeIndex: Int?, fromResume: Boolean): PlaybackTarget? {
        val state = _uiState.value
        val detail = state.detail ?: return null
        val resume = state.resume
        // 兜底：手动选中的线路没有可播放分集时，自动改用第一条能播的
        val lineIndex = selectPlayableLine(detail, state.selectedLine)
        val targetEpisode = when {
            episodeIndex != null -> episodeIndex
            fromResume && resume != null -> resume.episodeIndex
            else -> 0
        }
        val position = if (fromResume && resume != null && resume.episodeIndex == targetEpisode) {
            resume.positionMs
        } else {
            0L
        }
        return PlaybackTarget(
            sourceId = detail.summary.sourceId,
            vodId = detail.summary.vodId,
            vodName = detail.summary.name,
            vodPic = detail.summary.pic,
            lineIndex = lineIndex,
            episodeIndex = targetEpisode,
            positionMs = position,
        )
    }

    /**
     * 解析外部播放地址：与内部播放走同一条解析链路，
     * 成功后附带设置里选的外部播放器包名，由界面直接拉起。
     * [episodeIndex] 为空表示播放/继续当前集。
     */
    suspend fun resolveExternal(episodeIndex: Int?, fromResume: Boolean): AppResult<ExternalPlay> {
        val target = buildTarget(episodeIndex, fromResume = fromResume)
            ?: return AppResult.Failure(DataError.Empty("详情尚未加载完成"))
        return when (val result = vodRepository.resolvePlayback(target)) {
            is AppResult.Failure -> result

            is AppResult.Success -> {
                val url = result.value.episode?.url
                    ?: return AppResult.Failure(DataError.Empty("该分集没有可播放地址"))
                val packageName = settingsRepository.current().externalPlayerPackage
                AppResult.Success(ExternalPlay(url = url, packageName = packageName))
            }
        }
    }
}
