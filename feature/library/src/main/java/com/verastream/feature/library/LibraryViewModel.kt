package com.verastream.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.model.Favorite
import com.verastream.core.model.WatchHistoryEntry
import com.verastream.data.library.FavoriteRepository
import com.verastream.data.library.HistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(
    val favorites: List<Favorite> = emptyList(),
    val history: List<WatchHistoryEntry> = emptyList(),
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val favoriteRepository: FavoriteRepository,
    private val historyRepository: HistoryRepository,
) : ViewModel() {

    val uiState: StateFlow<LibraryUiState> = combine(
        favoriteRepository.observeFavorites(),
        historyRepository.observeRecent(),
    ) { favorites, history ->
        LibraryUiState(favorites = favorites, history = history)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState(),
    )

    fun removeFavorite(sourceId: Long, vodId: String) {
        viewModelScope.launch { favoriteRepository.remove(sourceId, vodId) }
    }

    fun removeHistory(sourceId: Long, vodId: String) {
        viewModelScope.launch { historyRepository.delete(sourceId, vodId) }
    }

    fun clearHistory() {
        viewModelScope.launch { historyRepository.clear() }
    }
}
