package com.verastream.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.model.Source
import com.verastream.data.source.ImportSummary
import com.verastream.data.source.SourceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SourcesUiState(
    val sources: List<Source> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
    val importSummary: ImportSummary? = null,
)

@HiltViewModel
class SourcesViewModel @Inject constructor(
    private val sourceRepository: SourceRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SourcesUiState())
    val uiState: StateFlow<SourcesUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            sourceRepository.observeSources().collect { sources ->
                _uiState.update { it.copy(sources = sources) }
            }
        }
    }

    fun addSource(name: String, apiUrl: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val result = sourceRepository.addSource(name, apiUrl)
            _uiState.update {
                it.copy(
                    busy = false,
                    message = when (result) {
                        is AppResult.Success -> "已添加「${result.value.name}」，当前状态：${result.value.health.name}"
                        is AppResult.Failure -> result.error.message ?: "添加失败"
                    },
                )
            }
        }
    }

    fun deleteSource(id: Long) {
        viewModelScope.launch { sourceRepository.deleteSource(id) }
    }

    fun setEnabled(id: Long, enabled: Boolean) {
        viewModelScope.launch { sourceRepository.setEnabled(id, enabled) }
    }

    fun checkAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            val checked = sourceRepository.checkAll()
            val ok = checked.count { it.health.name == "OK" }
            _uiState.update { it.copy(busy = false, message = "检测完成：$ok/${checked.size} 个源可用") }
        }
    }

    fun checkOne(source: Source) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val updated = sourceRepository.checkHealth(source)
            _uiState.update { it.copy(busy = false, message = "「${updated.name}」状态：${updated.health.name}") }
        }
    }

    fun importSubscription(raw: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            when (val result = sourceRepository.importSubscription(raw)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(busy = false, importSummary = result.value)
                }

                is AppResult.Failure -> _uiState.update {
                    it.copy(busy = false, message = result.error.message ?: "导入失败")
                }
            }
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun consumeImportSummary() {
        _uiState.update { it.copy(importSummary = null) }
    }
}
