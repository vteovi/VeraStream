package com.verastream.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.model.SearchGroup
import com.verastream.data.library.SearchHistoryRepository
import com.verastream.data.source.VodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val searching: Boolean = false,
    /** 当前关键词是否已经发起过搜索（输入过程中为 false）。 */
    val searched: Boolean = false,
    val groups: List<SearchGroup> = emptyList(),
    val history: List<String> = emptyList(),
) {
    val hasResult: Boolean get() = groups.any { it.hits.isNotEmpty() }
}

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val searchHistoryRepository: SearchHistoryRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            searchHistoryRepository.observeRecent().collect { history ->
                _uiState.update { it.copy(history = history) }
            }
        }
    }

    /** 只更新输入框内容，不发起搜索（避免打字过程频繁请求）。 */
    fun onQueryChange(value: String) {
        searchJob?.cancel()
        _uiState.update {
            it.copy(query = value, searching = false, searched = false, groups = emptyList())
        }
    }

    /** 按回车或点历史词时才真正搜索。 */
    fun submit() {
        val value = _uiState.value.query.trim()
        if (value.isBlank()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(searching = true, searched = false, groups = emptyList()) }
            vodRepository.search(value).collect { group ->
                _uiState.update { state ->
                    // 按返回顺序追加，不再重排：结果边到边排，列表只向下增长，
                    // 免得新插入的源把已有内容顶下去、看起来像停在中间
                    val merged = state.groups.filterNot { it.sourceId == group.sourceId } + group
                    state.copy(groups = merged)
                }
            }
            _uiState.update { it.copy(searching = false, searched = true) }
            searchHistoryRepository.record(value)
        }
    }

    fun useKeyword(keyword: String) {
        _uiState.update { it.copy(query = keyword) }
        submit()
    }

    fun clear() {
        searchJob?.cancel()
        _uiState.update {
            it.copy(query = "", groups = emptyList(), searching = false, searched = false)
        }
    }

    fun clearHistory() {
        viewModelScope.launch { searchHistoryRepository.clear() }
    }
}
