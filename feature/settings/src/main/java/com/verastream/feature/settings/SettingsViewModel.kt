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
import com.verastream.core.model.PlayerOrientation
import com.verastream.core.model.SeekSensitivity
import com.verastream.feature.sync.SyncRepository
import com.verastream.feature.sync.SyncScope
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
    private val syncRepository: SyncRepository,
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

    /** 默认海报尺寸：站点没有单独设置过尺寸时使用。 */
    fun setDefaultPosterSize(sizeName: String) {
        viewModelScope.launch { settingsRepository.setDefaultPosterSize(sizeName) }
    }

    /** 首页显示模式：聚合（每个源一行）/ 单源（只显示一个源）。 */
    fun setHomeMode(mode: String) {
        viewModelScope.launch { settingsRepository.setHomeMode(mode) }
    }

    fun setExternalPlayer(packageName: String) {
        viewModelScope.launch { settingsRepository.setExternalPlayer(packageName) }
    }

    /**
     * 设备上能播放视频的应用列表（不含本应用），用于外部播放器选择。
     * 系统"每次询问"的列表来自同一组 intent 匹配，这里用多个常见协议与媒体类型分别扫描再合并，
     * 才能收齐只声明了部分 scheme（file/rtsp 等）或 mime（m3u8 等）的播放器。
     * 注意：探测组合必须与 AndroidManifest 里的 queries 一一对应，否则会被包可见性过滤掉。
     */
    fun queryExternalPlayers(): List<PlayerOption> {
        val pm = context.packageManager
        val seen = LinkedHashMap<String, PlayerOption>()
        PROBE_TARGETS.forEach { (url, mime) ->
            val probe = Intent(Intent.ACTION_VIEW).apply {
                if (mime != null) {
                    setDataAndType(Uri.parse(url), mime)
                } else {
                    data = Uri.parse(url)
                }
            }
            pm.queryIntentActivities(probe, 0).forEach { info ->
                val pkg = info.activityInfo.packageName
                if (pkg != context.packageName && pkg !in seen) {
                    seen[pkg] = PlayerOption(pkg, info.loadLabel(pm).toString())
                }
            }
        }
        return seen.values.sortedBy { it.label }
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

    /** 播放时的屏幕方向策略。 */
    fun setPlayerOrientation(value: PlayerOrientation) {
        viewModelScope.launch { settingsRepository.setPlayerOrientation(value) }
    }

    /** 外部播放时是否先嗅探真实流地址。 */
    fun setExternalSniff(value: Boolean) {
        viewModelScope.launch { settingsRepository.setExternalSniff(value) }
    }

    /** 播放页左右滑动调进度的灵敏度。 */
    fun setSeekSensitivity(value: SeekSensitivity) {
        viewModelScope.launch { settingsRepository.setSeekSensitivity(value) }
    }

    /** 播放画面右上角是否显示播放信息。 */
    fun setShowPlaybackInfo(value: Boolean) {
        viewModelScope.launch { settingsRepository.setShowPlaybackInfo(value) }
    }

    /** 播放时控制栏是否自动隐藏。 */
    fun setAutoHideControls(value: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoHideControls(value) }
    }

    fun setMaxSearchSources(value: Int) {
        viewModelScope.launch { settingsRepository.setMaxSearchSources(value) }
    }

    /**
     * 备份：把视频源（含已下载的爬虫程序）、配置、收藏与播放记录导出成 JSON，
     * 写入用户在系统文件管理器里选定的文件。走 SAF，不需要存储权限。
     */
    suspend fun backupTo(uri: Uri): Result<String> = runCatching {
        val bytes = syncRepository.exportJson(SyncScope.entries.toSet())
        val stream = context.contentResolver.openOutputStream(uri)
            ?: error("无法写入所选文件")
        stream.use { it.write(bytes) }
        "备份完成，共 ${bytes.size / 1024} KB"
    }

    /** 恢复：把备份文件里的数据合并回本机（只增改、不删除），返回处理结果说明。 */
    suspend fun restoreFrom(uri: Uri): Result<String> = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("无法读取所选文件")
        val summary = syncRepository.importJson(bytes, SyncScope.entries.toSet())
        if (summary.total == 0) {
            "恢复完成，备份里没有可导入的数据"
        } else {
            "恢复完成，共处理 ${summary.total} 条数据"
        }
    }
}

/** 外部播放器探测组合：(示例地址, MIME)；MIME 为 null 表示不带类型，用于匹配只声明 scheme 的播放器。 */
private val PROBE_TARGETS: List<Pair<String, String?>> = listOf(
    "http://verastream.probe/v.mp4" to "video/*",
    "https://verastream.probe/v.mp4" to "video/*",
    "http://verastream.probe/v.m3u8" to "application/x-mpegURL",
    "rtsp://verastream.probe/v.mp4" to "video/*",
    "file:///sdcard/Download/v.mp4" to "video/*",
    "content://verastream.probe/v.mp4" to "video/*",
    "http://verastream.probe/v.mp4" to null,
)
