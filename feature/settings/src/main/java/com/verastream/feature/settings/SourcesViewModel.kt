package com.verastream.feature.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.core.model.SourceHealth
import com.verastream.data.source.ImportSummary
import com.verastream.data.source.SourceHealthChecker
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
    /** 全量检测进行中（后台任务，退出页面也会继续）。 */
    val checking: Boolean = false,
    val checkDone: Int = 0,
    val checkTotal: Int = 0,
    /** 正在被检测的源 id：对应那一行显示转圈。 */
    val checkingIds: Set<Long> = emptySet(),
    /** 上次检测完成时间，0 表示从未检测。 */
    val lastCheckAt: Long = 0L,
)

@HiltViewModel
class SourcesViewModel @Inject constructor(
    private val sourceRepository: SourceRepository,
    private val healthChecker: SourceHealthChecker,
    private val subscriptionImporter: SubscriptionImporter,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SourcesUiState())
    val uiState: StateFlow<SourcesUiState> = _uiState.asStateFlow()

    /** 本轮检测涉及哪些源，用于结束时只统计这批结果。 */
    private var checkTargets: Set<Long> = emptySet()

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
        // 检测跑在应用级任务里，这里只跟随它的进度；重进页面时进度与结果都能接着看到
        viewModelScope.launch {
            healthChecker.state.collect { check ->
                val wasChecking = _uiState.value.checking
                _uiState.update { state ->
                    val finishedMessage = if (wasChecking && !check.running) {
                        // 结束后顺手报一下可用/不稳定/失效各多少，比只说一个总数有用；
                        // 只检测一部分源时按这一批统计，不要把全量结果混进来
                        val targets = checkTargets
                        val scoped = if (targets.isEmpty()) {
                            state.sources
                        } else {
                            state.sources.filter { it.id in targets }
                        }
                        val ok = scoped.count { it.health == SourceHealth.OK }
                        val unstable = scoped.count { it.health == SourceHealth.DEGRADED }
                        val dead = scoped.count { it.health == SourceHealth.DEAD }
                        checkTargets = emptySet()
                        "检测完成：可用 $ok（已开启）· 不稳定 $unstable（已关闭）· 不可用 $dead（已关闭）"
                    } else {
                        state.message
                    }
                    state.copy(
                        checking = check.running,
                        checkingIds = check.checking,
                        checkDone = check.done,
                        checkTotal = check.total,
                        lastCheckAt = check.finishedAt,
                        message = finishedMessage,
                    )
                }
            }
        }
    }

    /** 把源直接移到列表最前（排序动作，不是开关）。 */
    fun moveToTop(id: Long) {
        viewModelScope.launch { sourceRepository.moveToTop(id) }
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

    /** 编辑源：改名称与接口地址，保存后清掉旧分类缓存、重置检测状态。 */
    fun updateSource(source: Source, name: String, apiUrl: String, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val result = runCatching { sourceRepository.updateSource(source.copy(name = name), apiUrl) }
                .getOrElse { AppResult.Failure(DataError.Unknown(it.message ?: "保存失败")) }
            _uiState.update {
                it.copy(
                    busy = false,
                    message = when (result) {
                        is AppResult.Success -> "已保存「${result.value.name}」"
                        is AppResult.Failure -> result.error.message ?: "保存失败"
                    },
                )
            }
            // 保存失败时保留编辑框，让用户能看到原因并继续改，而不是以为已经存上了
            if (result is AppResult.Success) onSaved()
        }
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

    /** 一键清除检测不稳定的源。 */
    fun deleteDegraded() {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val removed = sourceRepository.deleteDegraded()
            _uiState.update {
                it.copy(
                    busy = false,
                    message = if (removed > 0) "已清除 $removed 个不稳定的源" else "没有不稳定的源",
                )
            }
        }
    }

    /** 一键清除开关处于关闭状态的源。 */
    fun deleteDisabled() {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val removed = sourceRepository.deleteDisabled()
            _uiState.update {
                it.copy(
                    busy = false,
                    message = if (removed > 0) "已清除 $removed 个已关闭的源" else "没有已关闭的源",
                )
            }
        }
    }

    /** 启动全量检测。任务在应用级作用域执行，离开页面也不会中断。 */
    fun checkAll() {
        startCheck("检测全部") { true }
    }

    /** 只检测还没检测过的源。 */
    fun checkUntested() {
        startCheck("没有未检测的源") { it.health == SourceHealth.UNKNOWN }
    }

    /** 只检测不稳定和不可用的源。 */
    fun checkUnhealthy() {
        startCheck("没有不稳定或不可用的源") {
            it.health == SourceHealth.DEGRADED || it.health == SourceHealth.DEAD
        }
    }

    private fun startCheck(emptyMessage: String, filter: (Source) -> Boolean) {
        val targets = _uiState.value.sources.filter(filter)
        if (targets.isEmpty()) {
            _uiState.update { it.copy(message = emptyMessage) }
            return
        }
        if (!healthChecker.start(filter)) {
            _uiState.update { it.copy(message = "已有检测在进行中，请稍候") }
            return
        }
        checkTargets = targets.map { it.id }.toSet()
    }

    fun checkOne(source: Source) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val updated = sourceRepository.checkHealth(source)
            val switchText = if (updated.enabled) "已开启" else "已关闭"
            _uiState.update { it.copy(busy = false, message = "「${updated.name}」${updated.health.name}，$switchText") }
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
