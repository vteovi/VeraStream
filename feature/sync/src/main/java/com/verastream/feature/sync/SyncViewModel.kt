package com.verastream.feature.sync

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SyncUiState(
    val deviceName: String = "",
    val localIp: String = "",
    /** 是否已开启共享（本机作为发送端）。 */
    val sharing: Boolean = false,
    val shareError: String = "",
    val shareScopes: Set<SyncScope> = SyncScope.entries.toSet(),
    /** 局域网内发现的设备。 */
    val devices: List<LanDevice> = emptyList(),
    val discovering: Boolean = false,
    val pullScopes: Set<SyncScope> = SyncScope.entries.toSet(),
    val targetIp: String = "",
    val targetPort: String = LanDiscovery.HTTP_PORT.toString(),
    /** 当前选中的设备（ip:port），只用于列表高亮。 */
    val selectedDevice: String = "",
    val syncing: Boolean = false,
    val phase: String = "",
    /** 写库阶段有确切进度（0~1）；null 表示未知，用不确定进度条。 */
    val progress: Float? = null,
    val result: String = "",
    val resultOk: Boolean = false,
    val testing: Boolean = false,
    val testResult: String = "",
    val testOk: Boolean = false,
)

@HiltViewModel
class SyncViewModel @Inject constructor(
    private val syncRepository: SyncRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SyncUiState(deviceName = LanDiscovery.deviceName()))
    val uiState: StateFlow<SyncUiState> = _uiState.asStateFlow()

    private var server: SyncServer? = null
    private var announcer: Announcer? = null
    private var listener: Listener? = null
    private var syncJob: Job? = null

    /** 用户点了取消，接收和写库阶段都会检查。 */
    private var cancelRequested = false

    /** 进度回调节流，避免每收一个 TCP 包就重建一次界面。 */
    private var lastProgressAt = 0L

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val ip = LanDiscovery.localIp().orEmpty()
            _uiState.update { it.copy(localIp = ip) }
        }
    }

    fun toggleShareScope(scope: SyncScope) {
        _uiState.update { state ->
            val scopes = if (scope in state.shareScopes) {
                state.shareScopes - scope
            } else {
                state.shareScopes + scope
            }
            state.copy(shareScopes = scopes, shareError = "")
        }
    }

    fun togglePullScope(scope: SyncScope) {
        _uiState.update { state ->
            val scopes = if (scope in state.pullScopes) {
                state.pullScopes - scope
            } else {
                state.pullScopes + scope
            }
            state.copy(pullScopes = scopes)
        }
    }

    // ------------------------------------------------------------------------
    // 共享端
    // ------------------------------------------------------------------------

    fun startSharing() {
        val state = _uiState.value
        if (state.sharing) return
        if (state.shareScopes.isEmpty()) {
            _uiState.update { it.copy(shareError = "请至少选择一类数据") }
            return
        }
        viewModelScope.launch {
            // 每次请求时实时导出：开启共享之后新加的收藏、刚看完的记录也能同步过去
            val started = SyncServer.start(LanDiscovery.HTTP_PORT) {
                syncRepository.exportJson(_uiState.value.shareScopes)
            }
            if (started == null) {
                _uiState.update {
                    it.copy(shareError = "共享端口 ${LanDiscovery.HTTP_PORT} 被占用，请稍后重试")
                }
                return@launch
            }
            server = started
            announcer = LanDiscovery.startAnnouncing(
                context = context,
                httpPort = LanDiscovery.HTTP_PORT,
                name = _uiState.value.deviceName,
                scope = viewModelScope,
            )
            _uiState.update {
                it.copy(
                    sharing = true,
                    shareError = "",
                    localIp = LanDiscovery.localIp().orEmpty(),
                )
            }
        }
    }

    fun stopSharing() {
        announcer?.stop()
        announcer = null
        server?.stop()
        server = null
        _uiState.update { it.copy(sharing = false) }
    }

    // ------------------------------------------------------------------------
    // 接收端
    // ------------------------------------------------------------------------

    fun startDiscovery() {
        if (listener != null) return
        _uiState.update { it.copy(discovering = true) }
        listener = LanDiscovery.startListening(context, viewModelScope) { device ->
            _uiState.update { state ->
                val index = state.devices.indexOfFirst { it.ip == device.ip && it.port == device.port }
                val devices = if (index >= 0) {
                    state.devices.toMutableList().also { it[index] = device }
                } else {
                    state.devices + device
                }
                state.copy(devices = devices)
            }
        }
        // 立即探测一次，已开启共享的设备会马上回应
        listener?.probe()
    }

    /** 手动刷新：确保监听在跑，再发一次探测包。 */
    fun refreshDevices() {
        if (listener == null) startDiscovery() else listener?.probe()
    }

    fun stopDiscovery() {
        listener?.stop()
        listener = null
        _uiState.update { it.copy(devices = emptyList(), discovering = false) }
    }

    fun selectDevice(device: LanDevice) {
        _uiState.update {
            it.copy(
                targetIp = device.ip,
                targetPort = device.port.toString(),
                selectedDevice = device.key,
            )
        }
    }

    fun setTargetIp(value: String) {
        _uiState.update { it.copy(targetIp = value.trim(), selectedDevice = "") }
    }

    fun setTargetPort(value: String) {
        _uiState.update { it.copy(targetPort = value.filter { char -> char.isDigit() }) }
    }

    /** 只测「能不能连到对方端口」，不导入任何数据，用来区分网络问题和数据问题。 */
    fun testConnection() {
        val state = _uiState.value
        val host = state.targetIp.trim()
        val port = state.targetPort.trim().toIntOrNull()
        if (host.isBlank() || port == null) {
            _uiState.update { it.copy(testOk = false, testResult = "请输入对方 IP 和端口") }
            return
        }
        if (state.testing) return
        viewModelScope.launch {
            _uiState.update { it.copy(testing = true, testResult = "") }
            val result = runCatching { SyncClient.ping(host, port) }
            _uiState.update {
                result.fold(
                    onSuccess = { elapsed ->
                        it.copy(
                            testing = false,
                            testOk = true,
                            testResult = "连接正常：$host:$port 可达（$elapsed ms），可以同步。",
                        )
                    },
                    onFailure = { error ->
                        it.copy(
                            testing = false,
                            testOk = false,
                            testResult = SyncClient.describeError(error, host, port),
                        )
                    },
                )
            }
        }
    }

    fun cancelSync() {
        cancelRequested = true
    }

    fun startSync() {
        val state = _uiState.value
        if (state.syncing) return
        if (state.pullScopes.isEmpty()) {
            _uiState.update { it.copy(resultOk = false, result = "请至少选择一类数据") }
            return
        }
        val host = state.targetIp.trim()
        val port = state.targetPort.trim().toIntOrNull()
        if (host.isBlank() || port == null) {
            _uiState.update { it.copy(resultOk = false, result = "请输入对方 IP 和端口") }
            return
        }

        cancelRequested = false
        syncJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    syncing = true,
                    result = "",
                    phase = "正在连接 $host:$port…",
                    progress = null,
                )
            }
            try {
                val bytes = SyncClient.fetch(
                    host = host,
                    port = port,
                    onProgress = { received, total ->
                        updatePhase(buildString {
                            append("正在接收数据… ").append(formatBytes(received))
                            if (total > 0) append(" / ").append(formatBytes(total))
                        })
                    },
                    isCancelled = { cancelRequested },
                )
                _uiState.update { it.copy(phase = "正在写入本机…", progress = null) }
                val summary = syncRepository.importJson(
                    bytes = bytes,
                    scopes = _uiState.value.pullScopes,
                    onProgress = { scope, done, total ->
                        updateImportProgress(scope, done, total)
                    },
                    isCancelled = { cancelRequested },
                )
                showImportResult(summary)
            } catch (error: SyncCancelled) {
                _uiState.update {
                    it.copy(
                        syncing = false,
                        phase = "",
                        progress = null,
                        resultOk = false,
                        result = "已取消，本地数据没有改动。",
                    )
                }
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        syncing = false,
                        phase = "",
                        progress = null,
                        resultOk = false,
                        result = "同步失败：${SyncClient.describeError(error, host, port)}",
                    )
                }
            }
        }
    }

    private fun updatePhase(text: String) {
        val now = System.currentTimeMillis()
        if (now - lastProgressAt < PROGRESS_INTERVAL_MS) return
        lastProgressAt = now
        _uiState.update { it.copy(phase = text) }
    }

    private fun updateImportProgress(scope: SyncScope, done: Int, total: Int) {
        val now = System.currentTimeMillis()
        val finished = total > 0 && done >= total
        if (!finished && now - lastProgressAt < PROGRESS_INTERVAL_MS) return
        lastProgressAt = now
        _uiState.update {
            it.copy(
                phase = "正在写入${scope.label} $done/$total 条…",
                progress = if (total > 0) done.toFloat() / total else null,
            )
        }
    }

    private fun showImportResult(summary: SyncImportSummary) {
        val parts = summary.counts
            .filterValues { it > 0 }
            .map { (scope, count) -> "${scope.label} $count 条" }
        val changed = summary.total > 0
        _uiState.update {
            it.copy(
                syncing = false,
                phase = "",
                progress = null,
                resultOk = changed,
                result = if (changed) {
                    "同步完成：\n${parts.joinToString("，")}"
                } else {
                    "数据已是最新，没有需要更新的条目。"
                },
            )
        }
    }

    override fun onCleared() {
        syncJob?.cancel()
        stopSharing()
        stopDiscovery()
        super.onCleared()
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 80L

        fun formatBytes(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024f)
            else -> String.format("%.1f MB", bytes / (1024f * 1024f))
        }
    }
}
