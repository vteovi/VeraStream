package com.verastream.feature.home.live

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.LiveGroup
import com.verastream.core.model.LiveSourceProblem
import com.verastream.data.source.live.LiveRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LiveUiState(
    val loading: Boolean = true,
    val error: DataError? = null,
    val groups: List<LiveGroup> = emptyList(),
    /** 没加载出来的直播源及原因，直接显示在频道列表上方。 */
    val problems: List<LiveSourceProblem> = emptyList(),
    val selectedGroup: Int = 0,
) {
    val currentGroup: LiveGroup? get() = groups.getOrNull(selectedGroup)

    val channelCount: Int get() = groups.sumOf { it.channels.size }
}

@HiltViewModel
class LiveViewModel @Inject constructor(
    private val repository: LiveRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LiveUiState())
    val uiState: StateFlow<LiveUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load(force: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            when (val result = repository.load(force)) {
                is AppResult.Success -> _uiState.update { state ->
                    state.copy(
                        loading = false,
                        error = null,
                        groups = result.value.groups,
                        problems = result.value.problems,
                        selectedGroup = state.selectedGroup.coerceIn(
                            0,
                            (result.value.groups.size - 1).coerceAtLeast(0),
                        ),
                    )
                }

                is AppResult.Failure -> _uiState.update {
                    it.copy(loading = false, error = result.error)
                }
            }
        }
    }

    fun selectGroup(index: Int) {
        _uiState.update { it.copy(selectedGroup = index) }
    }
}
