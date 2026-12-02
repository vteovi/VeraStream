package com.verastream.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode
import com.verastream.core.ui.theme.color

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var uaInput by remember(settings.userAgent) { mutableStateOf(settings.userAgent) }
    var refererInput by remember(settings.referer) { mutableStateOf(settings.referer) }
    var maxSearchInput by remember(settings.maxSearchSources) {
        mutableStateOf(settings.maxSearchSources.toString())
    }
    var showPlayerDialog by remember { mutableStateOf(false) }
    // 每次打开选择框时重新扫描，避免刚安装的播放器要重启应用才出现
    var playerOptions by remember { mutableStateOf(viewModel.queryExternalPlayers()) }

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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "外部播放传选集列表",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "生成 .m3u 播放列表，支持播放列表的播放器才能看到选集",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.externalPlaylist,
                        onCheckedChange = viewModel::setExternalPlaylist,
                    )
                }
            }

            item { HorizontalDivider() }
            item {
                SectionTitle("网络")
            }
            item {
                OutlinedTextField(
                    value = uaInput,
                    onValueChange = {
                        uaInput = it
                        viewModel.setUserAgent(it)
                    },
                    label = { Text("User-Agent") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
            }
            item {
                OutlinedTextField(
                    value = refererInput,
                    onValueChange = {
                        refererInput = it
                        viewModel.setReferer(it)
                    },
                    label = { Text("Referer（留空则用源站域名）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "自动连播下一集",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = settings.autoPlayNext,
                        onCheckedChange = viewModel::setAutoPlayNext,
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

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
}
