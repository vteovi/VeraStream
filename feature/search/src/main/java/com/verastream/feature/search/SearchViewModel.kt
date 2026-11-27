package com.verastream.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.model.SearchGroup
import com.verastream.data.library.SearchHistoryRepository
import com.verastream.data.source.VodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val searching: Boolean = false,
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

    fun onQueryChange(value: String) {
        _uiState.update { it.copy(query = value) }
        searchJob?.cancel()

        if (value.isBlank()) {
            _uiState.update { it.copy(groups = emptyList(), searching = false) }
            return
        }

        searchJob = viewModelScope.launch {
            delay(DEBOUNCE_MS)
            _uiState.update { it.copy(searching = true, groups = emptyList()) }
            vodRepository.search(value).collect { group ->
                _uiState.update { state ->
                    val merged = state.groups.filterNot { it.sourceId == group.sourceId } + group
                    state.copy(groups = merged.sortedBy { it.sourceName })
                }
            }
            _uiState.update { it.copy(searching = false) }
            searchHistoryRepository.record(value)
        }
    }

    fun useKeyword(keyword: String) {
        onQueryChange(keyword)
    }

    fun clear() {
        searchJob?.cancel()
        _uiState.update { it.copy(query = "", groups = emptyList(), searching = false) }
    }

    fun clearHistory() {
        viewModelScope.launch { searchHistoryRepository.clear() }
    }

    private companion object {
        const val DEBOUNCE_MS = 300L
    }
}
