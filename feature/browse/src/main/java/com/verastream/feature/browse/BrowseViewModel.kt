package com.verastream.feature.browse

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.model.Category
import com.verastream.core.model.DataError
import com.verastream.core.model.VodSummary
import com.verastream.data.source.VodRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BrowseUiState(
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val categories: List<Category> = emptyList(),
    val selectedTypeId: String? = null,
    val items: List<VodSummary> = emptyList(),
    val page: Int = 1,
    val hasNext: Boolean = false,
    val error: DataError? = null,
)

@HiltViewModel
class BrowseViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val sourceId: Long = savedStateHandle.get<Long>("sourceId") ?: 0L
    private val initialTypeId: String? = savedStateHandle.get<String>("typeId")

    private val _uiState = MutableStateFlow(BrowseUiState(selectedTypeId = initialTypeId))
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        loadCategories()
    }

    private fun loadCategories() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            when (val result = vodRepository.categories(sourceId)) {
                is AppResult.Success -> {
                    val categories = result.value
                    val selected = _uiState.value.selectedTypeId
                        ?: categories.firstOrNull()?.typeId
                    _uiState.update { it.copy(categories = categories, selectedTypeId = selected) }
                    loadPage(reset = true)
                }

                is AppResult.Failure -> _uiState.update { it.copy(loading = false, error = result.error) }
            }
        }
    }

    fun selectCategory(typeId: String) {
        if (_uiState.value.selectedTypeId == typeId) return
        _uiState.update { it.copy(selectedTypeId = typeId) }
        loadPage(reset = true)
    }

    fun retry() {
        if (_uiState.value.categories.isEmpty()) {
            loadCategories()
        } else {
            loadPage(reset = true)
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (!state.hasNext || state.loading || state.loadingMore) return
        loadPage(reset = false)
    }

    private fun loadPage(reset: Boolean) {
        loadJob?.cancel()
        val state = _uiState.value
        val nextPage = if (reset) 1 else state.page + 1
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    loading = reset,
                    loadingMore = !reset,
                    error = null,
                )
            }
            val result = vodRepository.browse(
                sourceId = sourceId,
                typeId = _uiState.value.selectedTypeId,
                page = nextPage,
            )
            when (result) {
                is AppResult.Success -> {
                    val page = result.value
                    _uiState.update { current ->
                        current.copy(
                            loading = false,
                            loadingMore = false,
                            items = if (reset) page.items else current.items + page.items,
                            page = page.page,
                            hasNext = page.hasNextPage,
                        )
                    }
                }

                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, loadingMore = false, error = result.error)
                }
            }
        }
    }
}
