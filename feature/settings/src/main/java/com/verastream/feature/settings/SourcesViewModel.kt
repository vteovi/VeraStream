package com.verastream.feature.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.model.Source
import com.verastream.core.model.SourceHealth
import com.verastream.data.source.ImportSummary
import com.verastream.data.source.SourceRepository
import com.verastream.data.source.SubscriptionImporter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SourcesUiState(
    val sources: List<Source> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
    val importSummary: ImportSummary? = null,
)

@HiltViewModel
class SourcesViewModel @Inject constructor(
    private val sourceRepository: SourceRepository,
    private val subscriptionImporter: SubscriptionImporter,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SourcesUiState())
    val uiState: StateFlow<SourcesUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            sourceRepository.observeSources().collect { sources ->
                // 排序：置顶（sortOrder 为负）无条件在最前，其余按可用性（检测结果）排序
                val sorted = sources.sortedWith(
                    compareBy(
                        { if (it.sortOrder < 0) 0 else 1 },
                        { healthRank(it.health) },
                        { it.sortOrder },
                    ),
                )
                _uiState.update { it.copy(sources = sorted) }
            }
        }
    }

    fun togglePin(id: Long) {
        viewModelScope.launch { sourceRepository.togglePin(id) }
    }

    private fun healthRank(health: SourceHealth): Int = when (health) {
        SourceHealth.OK -> 0
        SourceHealth.DEGRADED -> 1
        SourceHealth.UNKNOWN -> 2
        SourceHealth.DEAD -> 3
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

    /** 一键清除检测失败的源。 */
    fun deleteUnhealthy() {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val removed = sourceRepository.deleteUnhealthy()
            _uiState.update {
                it.copy(
                    busy = false,
                    message = if (removed > 0) "已清除 $removed 个不可用的源" else "没有不可用的源",
                )
            }
        }
    }

    fun checkAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            val checked = sourceRepository.checkAll()
            val ok = checked.count { it.health.name == "OK" }
            _uiState.update {
                it.copy(busy = false, message = "检测完成：$ok/${checked.size} 个源可用，已同步启用开关")
            }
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
            importRaw(raw, subscriptionName = null)
        }
    }

    /** 从在线链接导入：支持 JSON 直链、TVBox 加密配置、多仓，以及含配置链接的网页。 */
    fun importFromLink(link: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            when (val result = subscriptionImporter.importFromLink(link)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(busy = false, importSummary = result.value)
                }

                is AppResult.Failure -> _uiState.update {
                    it.copy(busy = false, message = result.error.message ?: "获取在线订阅失败")
                }
            }
        }
    }

    /** 从本地文件导入（SAF 选择后传入 content:// Uri）。 */
    fun importFromFile(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = stream.readBytes()
                        if (bytes.size > MAX_FILE_BYTES) null else String(bytes, Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            if (raw.isNullOrBlank()) {
                _uiState.update { it.copy(busy = false, message = "读取文件失败，请选择小于 2MB 的 JSON 文件") }
                return@launch
            }
            val fileName = uri.lastPathSegment?.substringAfterLast('/')
            importRaw(raw, fileName)
        }
    }

    private suspend fun importRaw(raw: String, subscriptionName: String?) {
        when (val result = sourceRepository.importSubscription(raw, subscriptionName)) {
            is AppResult.Success -> _uiState.update {
                it.copy(busy = false, importSummary = result.value)
            }

            is AppResult.Failure -> _uiState.update {
                it.copy(busy = false, message = result.error.message ?: "导入失败")
            }
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun consumeImportSummary() {
        _uiState.update { it.copy(importSummary = null) }
    }

    private companion object {
        const val MAX_FILE_BYTES = 2 * 1024 * 1024
    }
}
