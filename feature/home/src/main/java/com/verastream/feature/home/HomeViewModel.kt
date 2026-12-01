package com.verastream.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.data.source.SourceFeed
import com.verastream.data.source.SourceRepository
import com.verastream.data.source.VodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val loading: Boolean = true,
    val sources: List<Source> = emptyList(),
    val feed: List<SourceFeed> = emptyList(),
    val error: DataError? = null,
) {
    val hasSources: Boolean get() = sources.isNotEmpty()

    val isEmpty: Boolean
        get() = sources.isEmpty() || (feed.isNotEmpty() && feed.all { it.items.isEmpty() })
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val sourceRepository: SourceRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var feedJob: Job? = null

    /** 上次拉取内容时的可用源集合指纹，用于检测源增删/启停。 */
    private var feedSourceKey: String? = null

    init {
        viewModelScope.launch {
            sourceRepository.observeSources().collect { sources ->
                _uiState.update { it.copy(sources = sources) }
                // 源被增删、启停或改名后，首页内容要跟着换。
                // 只比对 id+名称+地址+启用状态：拉取过程会更新健康度(latency/failCount)，
                // 那些字段不能进指纹，否则拉一次自己触发自己，陷入循环刷新。
                val key = sources.filter { it.enabled }
                    .joinToString("|") { "${it.id}:${it.name}:${it.apiUrl}" }
                if (key != feedSourceKey) {
                    feedSourceKey = key
                    refresh()
                }
            }
        }
    }

    /** 只重试某一个源，其他源的内容保持不动。 */
    fun retrySource(sourceId: Long) {
        viewModelScope.launch {
            val row = vodRepository.feedFor(sourceId) ?: return@launch
            _uiState.update { state ->
                state.copy(
                    feed = state.feed.map { if (it.source.id == sourceId) row else it },
                )
            }
        }
    }

    fun refresh() {
        feedJob?.cancel()
        feedJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            // 每个源返回就更新一次，快的源先显示海报，不必等慢源
            vodRepository.homeFeedFlow().collect { feed ->
                _uiState.update { it.copy(loading = false, feed = feed) }
            }
        }
    }
}
