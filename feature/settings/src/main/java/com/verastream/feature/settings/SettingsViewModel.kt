package com.verastream.feature.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.datastore.AppSettings
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 一个可选的外部播放器。 */
data class PlayerOption(val packageName: String, val label: String)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.flow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )

    fun setAccent(palette: AccentPalette) {
        viewModelScope.launch { settingsRepository.setAccent(palette) }
    }

    fun setDarkMode(mode: DarkMode) {
        viewModelScope.launch { settingsRepository.setDarkMode(mode) }
    }

    fun setExternalPlayer(packageName: String) {
        viewModelScope.launch { settingsRepository.setExternalPlayer(packageName) }
    }

    /** 设备上能播放视频的应用列表（不含本应用），用于外部播放器选择。 */
    fun queryExternalPlayers(): List<PlayerOption> {
        val pm = context.packageManager
        val probe = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://verastream/player-probe"), "video/*")
        }
        return pm.queryIntentActivities(probe, 0)
            .map { PlayerOption(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.label }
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
