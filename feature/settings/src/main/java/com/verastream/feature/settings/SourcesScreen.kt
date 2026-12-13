package com.verastream.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verastream.core.model.Source
import com.verastream.core.model.SourceHealth
import com.verastream.core.model.SourceType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(
    onBack: () -> Unit,
    viewModel: SourcesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showClearDegradedDialog by remember { mutableStateOf(false) }
    var showClearDisabledDialog by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<Source?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importFromFile)
    }

    LaunchedEffect(state.message) {
        val message = state.message
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.consumeMessage()
        }
    }

    state.importSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = viewModel::consumeImportSummary,
            title = { Text("导入完成") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("新增 ${summary.added} 个源，更新 ${summary.updated} 个")
                    if (summary.skipped.isNotEmpty()) {
                        Text("跳过 ${summary.skipped.size} 个：")
                        summary.skipped.take(5).forEach { skipped ->
                            Text(
                                text = "· ${skipped.name}：${skipped.reason}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::consumeImportSummary) { Text("知道了") } },
        )
    }

    if (showClearDialog) {
        val unhealthyCount = state.sources.count { it.health == SourceHealth.DEAD }
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清除不可用的源") },
            text = {
                Text(
                    if (unhealthyCount > 0) {
                        "将删除 $unhealthyCount 个不可用的源及其分类缓存，不稳定的源会先保留。"
                    } else {
                        "当前没有不可用的源。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteUnhealthy()
                        showClearDialog = false
                    },
                    enabled = unhealthyCount > 0,
                ) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            },
        )
    }

    if (showClearDegradedDialog) {
        val degradedCount = state.sources.count { it.health == SourceHealth.DEGRADED }
        AlertDialog(
            onDismissRequest = { showClearDegradedDialog = false },
            title = { Text("清除不稳定的源") },
            text = {
                Text(
                    if (degradedCount > 0) {
                        "将删除 $degradedCount 个不稳定的源及其分类缓存，不可用与正常源会保留。"
                    } else {
                        "当前没有不稳定的源。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteDegraded()
                        showClearDegradedDialog = false
                    },
                    enabled = degradedCount > 0,
                ) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDegradedDialog = false }) { Text("取消") }
            },
        )
    }

    if (showClearDisabledDialog) {
        val disabledCount = state.sources.count { !it.enabled }
        AlertDialog(
            onDismissRequest = { showClearDisabledDialog = false },
            title = { Text("清除已关闭的源") },
            text = {
                Text(
                    if (disabledCount > 0) {
                        "将删除 $disabledCount 个开关已关闭的源及其分类缓存，已启用的源会保留。"
                    } else {
                        "当前没有已关闭的源。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteDisabled()
                        showClearDisabledDialog = false
                    },
                    enabled = disabledCount > 0,
                ) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDisabledDialog = false }) { Text("取消") }
            },
        )
    }

    if (showAddDialog) {
        AddSourceDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, api ->
                viewModel.addSource(name, api)
                showAddDialog = false
            },
        )
    }

    editingSource?.let { source ->
        EditSourceDialog(
            source = source,
            onDismiss = { editingSource = null },
            onConfirm = { name, api ->
                // 成功后再关弹窗；失败时保留，方便看到原因（如接口重复）继续修改
                viewModel.updateSource(source, name, api) { editingSource = null }
            },
        )
    }

    if (showImportDialog) {
        ImportDialog(
            onDismiss = { showImportDialog = false },
            onPaste = { raw ->
                viewModel.importSubscription(raw)
                showImportDialog = false
            },
            onLink = { link ->
                viewModel.importFromLink(link)
                showImportDialog = false
            },
            onPickFile = {
                showImportDialog = false
                filePicker.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("源管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    // 操作都收进右上角菜单，避免一排图标挤在标题栏
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多操作")
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("检测全部") },
                                leadingIcon = {
                                    Icon(Icons.Filled.HealthAndSafety, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    viewModel.checkAll()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("检测未检测的源") },
                                leadingIcon = {
                                    Icon(Icons.Filled.Search, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    viewModel.checkUntested()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("检测不稳定和不可用的源") },
                                leadingIcon = {
                                    Icon(Icons.Filled.Refresh, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    viewModel.checkUnhealthy()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("导入订阅") },
                                leadingIcon = {
                                    Icon(Icons.Filled.FileDownload, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    showImportDialog = true
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("清除已关闭的源") },
                                leadingIcon = {
                                    Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    showClearDisabledDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("清除不稳定的源") },
                                leadingIcon = {
                                    Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    showClearDegradedDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("清除不可用的源") },
                                leadingIcon = {
                                    Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    showClearDialog = true
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Filled.Add, contentDescription = "添加源")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.busy || state.checking) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (state.checking) {
                Text(
                    text = if (state.checkTotal > 0) {
                        "正在检测：${state.checkDone}/${state.checkTotal}（离开本页也会继续）"
                    } else {
                        "正在检测…（离开本页也会继续）"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            if (state.sources.isEmpty()) {
                Text(
                    text = "还没有源。点击右下角添加接口，或用右上角导入订阅。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // 底部多留出一截：否则最后一张卡的开关会被右下角悬浮按钮挡住
                    contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(state.sources, key = { it.id }) { source ->
                        SourceCard(
                            source = source,
                            checking = state.checkingIds.contains(source.id),
                            onToggle = { enabled -> viewModel.setEnabled(source.id, enabled) },
                            onDelete = { viewModel.deleteSource(source.id) },
                            onCheck = { viewModel.checkOne(source) },
                            onMoveTop = { viewModel.moveToTop(source.id) },
                            onEdit = { editingSource = source },
                        )
                    }
                    item {
                        SourcesSummary(sources = state.sources, lastCheckAt = state.lastCheckAt)
                    }
                }
            }
        }
    }
}

/** 列表最下面的汇总卡：数量、开关状态、检测结果与来源类型。 */
@Composable
private fun SourcesSummary(sources: List<Source>, lastCheckAt: Long) {
    val enabled = sources.count { it.enabled }
    val ok = sources.count { it.health == SourceHealth.OK }
    val degraded = sources.count { it.health == SourceHealth.DEGRADED }
    val dead = sources.count { it.health == SourceHealth.DEAD }
    val unknown = sources.count { it.health == SourceHealth.UNKNOWN }
    val types = buildList {
        sources.count { it.type == SourceType.CMS }.takeIf { it > 0 }?.let { add("采集站 $it") }
        sources.count { it.type == SourceType.JAR }.takeIf { it > 0 }?.let { add("JAR 爬虫 $it") }
        sources.count { it.type == SourceType.PYTHON }.takeIf { it > 0 }?.let { add("Python $it") }
        sources.count { it.type == SourceType.JS }.takeIf { it > 0 }?.let { add("JS $it") }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "源统计",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "共 ${sources.size} 个源 · 已启用 $enabled · 已关闭 ${sources.size - enabled}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "可用 $ok · 不稳定 $degraded · 不可用 $dead · 未检测 $unknown",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (types.isNotEmpty()) {
                Text(
                    text = "类型：" + types.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (lastCheckAt > 0L) {
                val time = remember(lastCheckAt) {
                    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(lastCheckAt))
                }
                Text(
                    text = "上次检测：$time",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceCard(
    source: Source,
    checking: Boolean,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onCheck: () -> Unit,
    onMoveTop: () -> Unit,
    onEdit: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // 只有采集站支持编辑接口地址：爬虫源的 api 是类名/脚本地址，改了只会把源弄坏
    val editable = source.type == SourceType.CMS
    Box {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                // 采集站点击卡片进入编辑，长按弹出操作菜单：移到最前 / 删除
                .combinedClickable(
                    onClick = { if (editable) onEdit() },
                    onLongClick = { menuOpen = true },
                ),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = source.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when (source.type) {
                        SourceType.JAR -> "爬虫 · ${source.apiUrl}"
                        SourceType.PYTHON -> "Python · ${source.apiUrl}"
                        SourceType.JS -> "JS · ${source.apiUrl}"
                        SourceType.CMS -> source.apiUrl
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (checking) {
                            "检测中…"
                        } else {
                            when (source.health) {
                                SourceHealth.OK -> "可用"
                                SourceHealth.DEGRADED -> "不稳定"
                                SourceHealth.DEAD -> "不可用"
                                SourceHealth.UNKNOWN -> "未检测"
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (checking) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            when (source.health) {
                                SourceHealth.OK -> MaterialTheme.colorScheme.secondary
                                SourceHealth.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.error
                            }
                        },
                    )
                    source.latencyMs?.let { latency ->
                        Text(
                            text = "${latency}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    source.lastCheckedAt?.let { checkedAt ->
                        Text(
                            text = "检测于 ${formatCheckTime(checkedAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // 检测：用图标代替文字按钮；这一行正在被检测时换成转圈，进度一目了然
            Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                if (checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                    )
                } else {
                    IconButton(onClick = onCheck, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Filled.NetworkCheck,
                            contentDescription = "检测",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Switch(checked = source.enabled, onCheckedChange = onToggle)
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (editable) {
                DropdownMenuItem(
                    text = { Text("编辑") },
                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onEdit()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("移到最前") },
                leadingIcon = { Icon(Icons.Filled.VerticalAlignTop, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onMoveTop()
                },
            )
            DropdownMenuItem(
                text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                onClick = {
                    menuOpen = false
                    onDelete()
                },
            )
        }
    }
}

/** 检测时间展示为"今天 14:03"或"11-30 14:03"。 */
private fun formatCheckTime(timestamp: Long): String {
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = timestamp }
    val sameDay = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "今天 HH:mm" else "MM-dd HH:mm"
    return java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(timestamp)
}

@Composable
private fun AddSourceDialog(onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {    var name by remember { mutableStateOf("") }
    var api by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加源") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称（可留空）") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = api,
                    onValueChange = { api = it },
                    label = { Text("苹果CMS 接口地址") },
                    placeholder = { Text("https://example.com/api.php/provide/vod/") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, api) }, enabled = api.isNotBlank()) { Text("添加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 编辑已有源：名称和接口地址；地址改过后检测状态会重置，需要重新检测。 */
@Composable
private fun EditSourceDialog(
    source: Source,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    var name by remember(source.id) { mutableStateOf(source.name) }
    var api by remember(source.id) { mutableStateOf(source.apiUrl) }
    val apiLabel = when (source.type) {
        SourceType.CMS -> "苹果CMS 接口地址"
        SourceType.JAR -> "爬虫类名（如 csp_XBPQ）"
        SourceType.PYTHON -> "Python 脚本地址"
        SourceType.JS -> "JS 规则地址"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑源") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = api,
                    onValueChange = { api = it },
                    label = { Text(apiLabel) },
                    singleLine = true,
                )
                Text(
                    text = "修改接口地址后会清除该源的分类缓存并重置检测状态。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim(), api.trim()) },
                enabled = api.isNotBlank(),
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ImportDialog(
    onDismiss: () -> Unit,
    onPaste: (String) -> Unit,
    onLink: (String) -> Unit,
    onPickFile: () -> Unit,
) {
    var raw by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入 TVBox 订阅") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "支持 TVBox 配置（sites 中的苹果CMS API 源）、自有 JSON 与裸数组。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it },
                    label = { Text("在线订阅链接") },
                    placeholder = { Text("https://box.iqinu.com/xxx.json") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onLink(link) },
                    enabled = link.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("从链接导入")
                }
                OutlinedButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth()) {
                    Text("选择本地 JSON 文件")
                }
                HorizontalDivider()
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    label = { Text("或粘贴订阅 JSON") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onPaste(raw) },
                    enabled = raw.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("导入粘贴内容")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
