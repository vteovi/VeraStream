package com.verastream.data.source

import com.verastream.core.model.Source
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 全量体检的进度状态。 */
data class HealthCheckState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    /** 正在检测的源 id：界面据此在被检测那一行显示转圈，而不是原地干等。 */
    val checking: Set<Long> = emptySet(),
    /** 上次检测完成的时间戳，0 表示还没检测过。 */
    val finishedAt: Long = 0L,
)

/**
 * 应用级体检任务：跑在独立的 CoroutineScope 里，而不是某个 ViewModel 的作用域，
 * 因此退出源管理页面后检测仍会继续，结果逐个写回数据库；重新进入页面直接读库即可看到。
 */
@Singleton
class SourceHealthChecker @Inject constructor(
    private val sourceRepository: SourceRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(HealthCheckState())
    val state: StateFlow<HealthCheckState> = _state.asStateFlow()

    /** 启动一次检测；[filter] 用来只检测一部分源，默认全部。已有检测在跑时忽略本次调用并返回 false。 */
    fun start(filter: (Source) -> Boolean = { true }): Boolean {
        if (_state.value.running) return false
        _state.update { it.copy(running = true, done = 0) }
        scope.launch {
            runCatching {
                sourceRepository.checkAll(
                    onProgress = { done, total ->
                        _state.update { it.copy(done = done, total = total) }
                    },
                    onChecking = { id, checking ->
                        _state.update { state ->
                            state.copy(
                                checking = if (checking) state.checking + id else state.checking - id,
                            )
                        }
                    },
                    filter = filter,
                )
            }
            _state.update {
                it.copy(
                    running = false,
                    checking = emptySet(),
                    finishedAt = System.currentTimeMillis(),
                )
            }
        }
        return true
    }
}
