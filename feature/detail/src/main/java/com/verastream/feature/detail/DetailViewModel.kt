package com.verastream.feature.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.database.dao.SourceDao
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DataError
import com.verastream.core.model.PlaybackTarget
import com.verastream.core.model.SourceType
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
    /** 用户在本页手动点过线路：此时播放必须用这条线路，不能被默认逻辑改回第一条。 */
    val linePickedByUser: Boolean = false,
    /** 是否改用外部播放器：开启后"开始播放"与选集都走外部播放。 */
    val useExternalPlayer: Boolean = false,
    /** 外部播放时是否附带 .m3u 选集列表：只在本页有效，默认关闭，不持久化。 */
    val externalPlaylist: Boolean = false,
    /**
     * 当前源给不出内容时，用片名去聚合搜索的关键词；null 表示不需要兜底。
     * 界面拿到它就直接跳搜索页，不再让用户停在一片空白上。
     */
    val fallbackKeyword: String? = null,
) {
    val hasResume: Boolean get() = resume != null && (resume.positionMs > 0L || resume.episodeIndex > 0)
}

/** 外部播放所需的最终地址、目标播放器（空包名=系统默认选择器）和显示名称。 */
data class ExternalPlay(
    val url: String,
    val packageName: String,
    val title: String,
    /** 选集列表（m3u 内容）；为空表示只传当前这一集。 */
    val playlistM3u: String? = null,
)

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val favoriteRepository: FavoriteRepository,
    private val historyRepository: HistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val sourceDao: SourceDao,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val sourceId: Long = savedStateHandle.get<Long>("sourceId") ?: 0L
    private val vodId: String = com.verastream.core.common.decodeRouteArg(
        savedStateHandle.get<String>("vodId").orEmpty(),
    )

    /** 列表页点海报时带过来的片名，详情取不到时用它去聚合搜索。 */
    private val vodTitle: String = savedStateHandle.get<String>("title").orEmpty()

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
                        else -> resolveLineIndex(detail, resume?.lineIndex ?: state.selectedLine, state.linePickedByUser)
                    },
                )
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            // 第一步：有缓存就先渲染，看过/刚看过的影片进页面不转圈
            val cached = vodRepository.cachedDetail(sourceId, vodId)
            if (cached != null) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        detail = cached.detail,
                        error = null,
                        selectedLine = resolveLineIndex(
                            cached.detail,
                            it.selectedLine,
                            it.linePickedByUser,
                        ),
                    )
                }
                // 缓存还新鲜就直接用，不再请求接口；但「一条线路都没有」的缓存不算数：
                // 那正是上一次源没给出内容的状态，一直用会把修好的源永远钉在空页面上
                if (System.currentTimeMillis() - cached.updatedAt <= DETAIL_CACHE_TTL_MS &&
                    cached.detail.lines.isNotEmpty()
                ) {
                    return@launch
                }
            } else {
                _uiState.update { it.copy(loading = true, error = null) }
            }

            // 第二步：后台刷新；已经有内容时静默替换，失败也继续显示旧内容
            // 只有采集源才用聚合搜索兜底：爬虫 / JS 规则源失败多数是规则要网页嗅探或临时抽风，留在本页重试更合适
            val cmsFallback = sourceDao.getById(sourceId)?.type == SourceType.CMS.name
            when (val result = vodRepository.detail(sourceId, vodId)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        loading = false,
                        detail = result.value,
                        selectedLine = resolveLineIndex(
                            result.value,
                            it.selectedLine,
                            it.linePickedByUser,
                        ),
                        // 一条线路都没有，说明这个源给不出能播的内容，同样引导去其它源
                        fallbackKeyword = vodTitle.takeIf { name ->
                            cmsFallback && name.isNotBlank() && result.value.lines.isEmpty()
                        },
                    )
                }

                is AppResult.Failure -> _uiState.update {
                    if (it.detail != null) {
                        it.copy(loading = false)
                    } else {
                        it.copy(
                            loading = false,
                            error = result.error,
                            // 网络/超时是临时故障，留在本页重试；内容层面的失败才转去聚合搜索
                            fallbackKeyword = vodTitle.takeIf { name ->
                                cmsFallback && name.isNotBlank() && result.error.isMissingContent()
                            },
                        )
                    }
                }
            }
        }
    }

    /** 内容层面的失败（源里没有这部片、爬虫返回无法解析），适合改用聚合搜索兜底。 */
    private fun DataError.isMissingContent(): Boolean =
        this is DataError.Empty || this is DataError.Parse

    fun selectLine(index: Int) {
        _uiState.update { it.copy(selectedLine = index, linePickedByUser = true) }
    }

    /** 切换内/外部播放：开启后开始播放与选集都交给外部播放器，并记住这次选择。 */
    fun setUseExternalPlayer(enabled: Boolean) {
        _uiState.update { it.copy(useExternalPlayer = enabled) }
        viewModelScope.launch { settingsRepository.setUseExternalPlayer(enabled) }
    }

    /** 外部播放是否附带选集列表：只在本次详情页有效，退出即恢复默认关闭。 */
    fun setExternalPlaylist(enabled: Boolean) {
        _uiState.update { it.copy(externalPlaylist = enabled) }
    }

    /**
     * 选出实际使用的线路。
     * [honorPreferred] 为 true（用户手动点过线路）时优先用这条，只有它完全不可播才回退；
     * 为 false 时走默认策略：m3u8 线路排在最前，所以优先选第一条能播的 m3u8 线路。
     */
    private fun resolveLineIndex(detail: VodDetail, preferred: Int, honorPreferred: Boolean): Int {
        val lines = detail.lines
        if (lines.isEmpty()) return 0
        if (honorPreferred && preferred in lines.indices) {
            val line = lines[preferred]
            if (line.hasPlayableM3u8 || line.episodes.any { it.playable }) return preferred
        }
        lines.indexOfFirst { it.hasPlayableM3u8 }.takeIf { it >= 0 }?.let { return it }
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
        // 用户手动选过线路就用它（不可播时自动回退），否则按默认策略选
        val lineIndex = resolveLineIndex(detail, state.selectedLine, state.linePickedByUser)
        // 续播只在"还没有换过线路"时生效：换了线路后分集序号对不上，从第一集重新开始
        val resumeUsable = resume != null && resume.lineIndex == lineIndex
        val targetEpisode = when {
            episodeIndex != null -> episodeIndex
            fromResume && resumeUsable -> resume.episodeIndex
            else -> 0
        }
        val position = if (fromResume && resumeUsable && resume.episodeIndex == targetEpisode) {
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
        // 详情页已经加载过详情，直接用内存里的数据解析，避免每次外部播放都重新请求一次详情接口
        val loaded = _uiState.value.detail
        val resolved = if (loaded != null) {
            vodRepository.resolvePlayback(loaded, target)
        } else {
            vodRepository.resolvePlayback(target)
        }
        return when (val result = resolved) {
            is AppResult.Failure -> result

            is AppResult.Success -> {
                val url = result.value.episode?.url
                    ?: return AppResult.Failure(DataError.Empty("该分集没有可播放地址"))
                val settings = settingsRepository.current()
                // 外部播放器一般用标题显示在通知/界面标题栏，这里带上"剧名 + 集名"
                val vodName = result.value.detail.summary.name
                val episodeName = result.value.episode?.name.orEmpty()
                val title = when {
                    episodeName.isBlank() -> vodName
                    vodName.isBlank() -> episodeName
                    else -> "$vodName $episodeName"
                }
                val playlist = if (_uiState.value.externalPlaylist) {
                    buildPlaylistM3u(result.value.detail, result.value.lineIndex, result.value.episodeIndex)
                } else {
                    null
                }
                AppResult.Success(
                    ExternalPlay(
                        url = url,
                        packageName = settings.externalPlayerPackage,
                        title = title,
                        playlistM3u = playlist,
                    ),
                )
            }
        }
    }

    /**
     * 生成 .m3u 选集列表：从当前集开始排，只写入看起来是媒体文件的地址
     * （网页播放页这类地址外部播放器也放不了，直接跳过）。可用分集不足两集时返回 null。
     */
    private fun buildPlaylistM3u(detail: VodDetail, lineIndex: Int, episodeIndex: Int): String? {
        val episodes = detail.lines.getOrNull(lineIndex)?.episodes.orEmpty()
            .filter { it.playable && it.url.looksLikeMediaUrl() }
        if (episodes.size <= 1) return null
        val start = episodes.indexOfFirst { it.index == episodeIndex + 1 }.takeIf { it >= 0 } ?: 0
        val ordered = episodes.drop(start) + episodes.take(start)
        return buildString {
            appendLine("#EXTM3U")
            ordered.forEach { episode ->
                appendLine("#EXTINF:-1,${detail.summary.name} ${episode.name}".trim())
                appendLine(episode.url)
            }
        }
    }

    /** 粗略判断地址是不是媒体文件，避免把网页播放页写进播放列表。 */
    private fun String.looksLikeMediaUrl(): Boolean {
        val lower = lowercase()
        return MEDIA_EXTENSIONS.any { lower.contains(it) }
    }

    private companion object {
        val MEDIA_EXTENSIONS = listOf(".m3u8", ".mp4", ".flv", ".mkv", ".ts", ".mpd")

        /** 详情缓存的有效期：这段时间内进同一部影片只读缓存，不再请求接口。 */
        const val DETAIL_CACHE_TTL_MS = 30 * 60 * 1000L
    }
}
