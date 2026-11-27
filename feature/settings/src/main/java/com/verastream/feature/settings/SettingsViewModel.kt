package com.verastream.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.datastore.AppSettings
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.AccentPalette
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.flow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )

    fun setAccent(palette: AccentPalette) {
        viewModelScope.launch { settingsRepository.setAccent(palette) }
    }

    fun setUserAgent(value: String) {
        viewModelScope.launch { settingsRepository.setUserAgent(value) }
    }

    fun setReferer(value: String) {
        viewModelScope.launch { settingsRepository.setReferer(value) }
    }

    fun setTimeouts(connectMs: Long, readMs: Long) {
        viewModelScope.launch { settingsRepository.setTimeouts(connectMs, readMs) }
    }

    fun setDefaultSpeed(value: Float) {
        viewModelScope.launch { settingsRepository.setDefaultSpeed(value) }
    }

    fun setAutoPlayNext(value: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoPlayNext(value) }
    }

    fun setMaxSearchSources(value: Int) {
        viewModelScope.launch { settingsRepository.setMaxSearchSources(value) }
    }
}
