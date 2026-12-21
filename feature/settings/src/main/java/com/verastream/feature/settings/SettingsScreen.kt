package com.verastream.feature.settings

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verastream.core.datastore.AppSettings
import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode
import com.verastream.core.model.PlayerOrientation
import com.verastream.core.model.SeekSensitivity
import com.verastream.core.ui.component.PosterSizeSpec
import com.verastream.core.ui.theme.color
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenSync: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var showUaDialog by remember { mutableStateOf(false) }
    var showRefererDialog by remember { mutableStateOf(false) }
    var maxSearchInput by remember(settings.maxSearchSources) {
        mutableStateOf(settings.maxSearchSources.toString())
    }
    var showPlayerDialog by remember { mutableStateOf(false) }
    // 每次打开选择框时重新扫描，避免刚安装的播放器要重启应用才出现
    var playerOptions by remember { mutableStateOf(viewModel.queryExternalPlayers()) }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    // 备份/恢复都走系统文件管理器（SAF），不需要申请存储权限
    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val message = viewModel.backupTo(uri).fold(
                    onSuccess = { it },
                    onFailure = { "备份失败：${it.message ?: "未知错误"}" },
                )
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val message = viewModel.restoreFrom(uri).fold(
                    onSuccess = { it },
                    onFailure = { "恢复失败：${it.message ?: "未知错误"}" },
                )
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SectionTitle("外观")
            }
            item {
                Column {
                    Text(
                        text = "深色模式",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DarkMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.darkMode == mode,
                                onClick = { viewModel.setDarkMode(mode) },
                                label = { Text(mode.label) },
                            )
                        }
                    }
                }
            }
            item {
                Column {
                    Text(
                        text = "主题色",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(AccentPalette.entries.toList()) { palette ->
                            FilterChip(
                                selected = settings.accent == palette,
                                onClick = { viewModel.setAccent(palette) },
                                label = { Text(palette.label) },
                                leadingIcon = {
                                    Box(
                                        Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(palette.color()),
                                    )
                                },
                            )
                        }
                    }
                }
            }

            item {
                Column {
                    Text(
                        text = "默认海报尺寸",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 站点在分类页自己选过尺寸时优先用站点的，没选过才用这里的默认值
                        PosterSizeSpec.entries.forEach { size ->
                            FilterChip(
                                selected = PosterSizeSpec.fromName(settings.defaultPosterSize) == size,
                                onClick = { viewModel.setDefaultPosterSize(size.name) },
                                label = { Text(size.label) },
                            )
                        }
                    }
                }
            }
            item {
                Column {
                    Text(
                        text = "首页显示模式",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.homeMode != AppSettings.HOME_MODE_SINGLE,
                            onClick = { viewModel.setHomeMode(AppSettings.HOME_MODE_AGGREGATE) },
                            label = { Text("聚合首页") },
                        )
                        FilterChip(
                            selected = settings.homeMode == AppSettings.HOME_MODE_SINGLE,
                            onClick = { viewModel.setHomeMode(AppSettings.HOME_MODE_SINGLE) },
                            label = { Text("单源首页") },
                        )
                    }
                    Text(
                        text = "单源首页只在顶部显示一个视频源，最新页和分类标签都来自该源，" +
                            "可以在首页标题处切换源。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item { HorizontalDivider() }
            item {
                SectionTitle("播放")
            }
            item {
                val currentLabel = when {
                    settings.externalPlayerPackage.isBlank() -> "系统默认（每次询问）"
                    else -> playerOptions
                        .firstOrNull { it.packageName == settings.externalPlayerPackage }
                        ?.label ?: settings.externalPlayerPackage
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            playerOptions = viewModel.queryExternalPlayers()
                            showPlayerDialog = true
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "外部播放器",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = currentLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item { HorizontalDivider() }
            item {
                SectionTitle("网络")
            }
            item {
                HeaderRow(
                    title = "User-Agent",
                    value = userAgentSummary(settings.userAgent),
                    onClick = { showUaDialog = true },
                )
            }
            item {
                HeaderRow(
                    title = "Referer",
                    value = refererSummary(settings.referer),
                    onClick = { showRefererDialog = true },
                )
            }
            item {
                Column {
                    Text(
                        text = "请求超时",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10_000L, 15_000L, 20_000L, 30_000L).forEach { seconds ->
                            FilterChip(
                                selected = settings.readTimeoutMs == seconds,
                                onClick = { viewModel.setTimeouts(seconds, seconds) },
                                label = { Text("${seconds / 1000}s") },
                            )
                        }
                    }
                }
            }

            item { HorizontalDivider() }
            item { SectionTitle("播放") }

            item {
                Column {
                    Text(
                        text = "默认倍速",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                            FilterChip(
                                selected = settings.defaultSpeed == speed,
                                onClick = { viewModel.setDefaultSpeed(speed) },
                                label = { Text("${speed}x") },
                            )
                        }
                    }
                }
            }
            item {
                Column {
                    Text(
                        text = "播放屏幕方向",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlayerOrientation.entries.forEach { orientation ->
                            FilterChip(
                                selected = settings.playerOrientation == orientation,
                                onClick = { viewModel.setPlayerOrientation(orientation) },
                                label = { Text(orientation.label) },
                            )
                        }
                    }
                }
            }
            item {
                SeekSensitivitySetting(
                    value = settings.seekSensitivity,
                    onSelect = viewModel::setSeekSensitivity,
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "控制栏自动隐藏",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "播放时几秒不操作就收起进度条、播放按钮和标题栏，点一下画面重新显示",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.autoHideControls,
                        onCheckedChange = viewModel::setAutoHideControls,
                    )
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "显示播放信息",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "播放画面右上角显示已播时间、电量和系统时间（控制栏隐藏时出现）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.showPlaybackInfo,
                        onCheckedChange = viewModel::setShowPlaybackInfo,
                    )
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "自动连播下一集",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Switch(
                        checked = settings.autoPlayNext,
                        onCheckedChange = viewModel::setAutoPlayNext,
                    )
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "外部播放先嗅探真实流地址",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = if (settings.externalSniff) {
                                "爬虫源只给网页时，后台先解析出真实地址再交给外部播放器"
                            } else {
                                "旧方式：直接把爬虫返回的地址交给外部播放器，可能是个网页"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.externalSniff,
                        onCheckedChange = viewModel::setExternalSniff,
                    )
                }
            }

            item { HorizontalDivider() }
            item { SectionTitle("搜索") }

            item {
                OutlinedTextField(
                    value = maxSearchInput,
                    onValueChange = { value ->
                        maxSearchInput = value.filter { it.isDigit() }
                        maxSearchInput.toIntOrNull()?.let(viewModel::setMaxSearchSources)
                    },
                    label = { Text("参与搜索的源数量上限") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item { HorizontalDivider() }
            item { SectionTitle("数据") }
            item {
                HeaderRow(
                    title = "设备同步",
                    value = "局域网内与另一台设备互传视频源、配置、收藏与播放记录",
                    onClick = onOpenSync,
                )
            }
            item {
                HeaderRow(
                    title = "备份数据",
                    value = "导出视频源、配置、收藏与播放记录到文件",
                    onClick = {
                        // 文件名带时间戳，避免多次备份互相覆盖
                        val name = "verastream-backup-" +
                            SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date()) +
                            ".json"
                        backupLauncher.launch(name)
                    },
                )
            }
            item {
                HeaderRow(
                    title = "恢复数据",
                    value = "从备份文件恢复，与现有数据合并",
                    onClick = {
                        restoreLauncher.launch(
                            arrayOf("application/json", "text/plain", "application/octet-stream"),
                        )
                    },
                )
            }

            item { HorizontalDivider() }
            item { SectionTitle("关于") }
            item { AboutBlock() }

            item { HorizontalDivider() }
            item {
                Text(
                    text = "VeraStream 不提供任何内容，所有源由使用者自行添加。请确认你所在地的法律法规。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showPlayerDialog) {
        AlertDialog(
            onDismissRequest = { showPlayerDialog = false },
            title = { Text("选择外部播放器") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PlayerOptionRow(
                        label = "系统默认（每次询问）",
                        packageName = "",
                        selected = settings.externalPlayerPackage.isBlank(),
                        onClick = {
                            viewModel.setExternalPlayer("")
                            showPlayerDialog = false
                        },
                    )
                    if (playerOptions.isEmpty()) {
                        Text(
                            text = "没有检测到其它视频播放应用",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    playerOptions.forEach { option ->
                        PlayerOptionRow(
                            label = option.label,
                            packageName = option.packageName,
                            selected = settings.externalPlayerPackage == option.packageName,
                            onClick = {
                                viewModel.setExternalPlayer(option.packageName)
                                showPlayerDialog = false
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPlayerDialog = false }) { Text("取消") }
            },
        )
    }

    if (showUaDialog) {
        HeaderDialog(
            title = "User-Agent",
            presets = USER_AGENT_PRESETS,
            current = settings.userAgent,
            onDismiss = { showUaDialog = false },
            onConfirm = { value ->
                viewModel.setUserAgent(value)
                showUaDialog = false
            },
        )
    }

    if (showRefererDialog) {
        HeaderDialog(
            title = "Referer",
            presets = REFERER_PRESETS,
            current = settings.referer,
            onDismiss = { showRefererDialog = false },
            onConfirm = { value ->
                viewModel.setReferer(value)
                showRefererDialog = false
            },
        )
    }
}

/** 请求头设置项：点击后弹窗选内置值，或手动输入。 */
@Composable
private fun HeaderRow(
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 请求头选择弹窗：内置几个常用值，点一下即生效；手动输入藏在“手动输入…”里。 */
@Composable
private fun HeaderDialog(
    title: String,
    presets: List<HeaderPreset>,
    current: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var customMode by remember { mutableStateOf(false) }
    var customText by remember {
        mutableStateOf(if (presets.none { it.value == current }) current else "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                presets.forEach { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onConfirm(preset.value) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            if (preset.value.isNotBlank()) {
                                Text(
                                    text = preset.value,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (current == preset.value) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "当前选择",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                if (customMode) {
                    OutlinedTextField(
                        value = customText,
                        onValueChange = { customText = it },
                        label = { Text("自定义内容") },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        minLines = 2,
                    )
                } else {
                    TextButton(onClick = { customMode = true }) { Text("手动输入…") }
                }
            }
        },
        confirmButton = {
            if (customMode) {
                TextButton(onClick = { onConfirm(customText.trim()) }) { Text("确定") }
            } else {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
        dismissButton = if (customMode) {
            { TextButton(onClick = { customMode = false }) { Text("取消") } }
        } else {
            null
        },
    )
}

/** 一个内置请求头值：label 用于列表展示，value 是实际写入设置的内容。 */
private data class HeaderPreset(val label: String, val value: String)

private val USER_AGENT_PRESETS = listOf(
    HeaderPreset("默认（Chrome 安卓版）", ""),
    HeaderPreset("TVBox", "okhttp/3.15"),
    HeaderPreset(
        "Edge（Android）",
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36 EdgA/120.0.2210.80",
    ),
    HeaderPreset(
        "Edge（Windows）",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Safari/537.36 Edg/120.0.2210.80",
    ),
    HeaderPreset(
        "Chrome（Windows）",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Safari/537.36",
    ),
    HeaderPreset(
        "智能电视",
        "Mozilla/5.0 (Linux; Android 9; SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/76.0.3809.111 Safari/537.36",
    ),
)

private val REFERER_PRESETS = listOf(
    HeaderPreset("自动（用源站域名）", ""),
    HeaderPreset("百度搜索", "https://www.baidu.com/"),
    HeaderPreset("必应搜索", "https://cn.bing.com/"),
    HeaderPreset("Google", "https://www.google.com/"),
)

private fun userAgentSummary(value: String): String =
    if (value.isBlank()) {
        "默认（Chrome 安卓版）"
    } else {
        USER_AGENT_PRESETS.firstOrNull { it.value == value }?.label ?: value
    }

private fun refererSummary(value: String): String =
    if (value.isBlank()) {
        "自动（用源站域名）"
    } else {
        REFERER_PRESETS.firstOrNull { it.value == value }?.label ?: value
    }

/** 「播放」区块里的滑动调进度灵敏度：档位越高，滑满一屏跳得越远。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeekSensitivitySetting(
    value: SeekSensitivity,
    onSelect: (SeekSensitivity) -> Unit,
) {
    Column {
        Text(
            text = "滑动调进度快慢",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SeekSensitivity.entries.forEach { level ->
                FilterChip(
                    selected = value == level,
                    onClick = { onSelect(level) },
                    label = { Text(level.label) },
                )
            }
        }
        Text(
            text = "播放页左右滑动：${value.hint}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PlayerOptionRow(
    label: String,
    packageName: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (packageName.isNotBlank()) {
                Text(
                    text = packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "当前选择",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** 「关于」区块：应用名、版本号、版本代码与包名，全部从已安装包信息里读，不写死在代码里。 */
@Suppress("DEPRECATION")
@Composable
private fun AboutBlock() {
    val context = LocalContext.current
    val packageInfo = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    }
    val appLabel = remember(context) {
        runCatching {
            context.packageManager
                .getApplicationLabel(context.applicationInfo)
                .toString()
        }.getOrNull().orEmpty()
    }
    val versionName = packageInfo?.versionName.orEmpty().ifBlank { "未知" }
    val versionCode = when {
        packageInfo == null -> 0L
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> packageInfo.longVersionCode
        else -> @Suppress("DEPRECATION") packageInfo.versionCode.toLong()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = appLabel.ifBlank { "VeraStream" },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "版本 $versionName（$versionCode）",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "包名 ${context.packageName}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "TVBox 接口兼容的流媒体客户端，支持 JAR / JS / PY / 采集站类型视频源与自定义直播源。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
}
