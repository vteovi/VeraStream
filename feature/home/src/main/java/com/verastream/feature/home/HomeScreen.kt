package com.verastream.feature.home

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verastream.core.ui.component.EmptyState
import com.verastream.core.ui.component.ErrorState
import com.verastream.core.ui.component.PosterCard
import com.verastream.core.ui.component.SourceHealthDot
import com.verastream.core.ui.component.SourceTypeTag
import com.verastream.data.source.SourceFeed
import com.verastream.feature.home.live.LiveActivity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenDetail: (sourceId: Long, vodId: String, title: String) -> Unit,
    /** 长按海报：按片名去全站聚合搜索。 */
    onSearchVod: (String) -> Unit,
    onOpenBrowse: (sourceId: Long, sourceName: String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLibrary: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 设置里切到「单源首页」时整页换成单源页面，两个页面各自独立、互不影响
    if (state.singleMode) {
        SingleHomeScreen(
            state = state,
            viewModel = viewModel,
            onOpenDetail = onOpenDetail, onSearchVod = onSearchVod,
            onOpenSearch = onOpenSearch,
            onOpenSources = onOpenSources,
            onOpenSettings = onOpenSettings,
            onOpenLibrary = onOpenLibrary,
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("VeraStream") },
                actions = {
                    IconButton(onClick = { context.startActivity(Intent(context, LiveActivity::class.java)) }) {
                        Icon(Icons.Filled.LiveTv, contentDescription = "直播")
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Filled.Search, contentDescription = "搜索")
                    }
                    IconButton(onClick = onOpenLibrary) {
                        Icon(Icons.Filled.Bookmark, contentDescription = "收藏与历史")
                    }
                    IconButton(onClick = onOpenSources) {
                        Icon(Icons.Filled.Storage, contentDescription = "源管理")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "设置")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onOpenSearch) {
                Icon(Icons.Filled.Search, contentDescription = "搜索")
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading && state.feed.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }

                !state.hasSources -> EmptySources(onOpenSources)

                state.feed.isEmpty() -> EmptyState("所有源都没有返回内容，检查源是否可用")

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(state.feed, key = { it.source.id }) { feed ->
                        SourceSection(
                            feed = feed,
                            onOpenDetail = onOpenDetail, onSearchVod = onSearchVod,
                            onOpenBrowse = onOpenBrowse,
                            onRetry = { viewModel.retrySource(feed.source.id) },
                        )
                    }
                }
            }
        }
    }
}

/** 聚合首页与单源首页共用的"还没有源"引导。 */
@Composable
internal fun EmptySources(onOpenSources: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "还没有任何源",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "VeraStream 本身不提供内容，需要你自己添加苹果CMS 接口或导入订阅。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onOpenSources) { Text("去添加源") }
    }
}

@Composable
private fun SourceSection(
    feed: SourceFeed,
    onOpenDetail: (Long, String, String) -> Unit,
    onSearchVod: (String) -> Unit,
    onOpenBrowse: (Long, String) -> Unit,
    onRetry: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 源状态指示灯放在源名前面，只留颜色不写文字，避免标题行太挤
            SourceHealthDot(feed.source.health)
            Spacer(Modifier.width(8.dp))
            // 名字后面跟一个类型小标（CMS / JAR / PY / JS），颜色区分类型
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = feed.source.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                SourceTypeTag(feed.source.type)
            }
            TextButton(onClick = { onOpenBrowse(feed.source.id, feed.source.name) }) {
                Text("全部")
            }
        }

        val error = feed.error
        when {
            error != null -> ErrorState(error, onRetry, Modifier.height(160.dp))
            // 该源还在加载（渐进加载时的占位行），先显示骨架位而不是"没有内容"
            feed.items.isEmpty() -> LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                userScrollEnabled = false,
            ) {
                items(PLACEHOLDER_COUNT) {
                    Box(
                        Modifier
                            .width(112.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
            }

            else -> LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(feed.items, key = { it.vodId }) { vod ->
                    PosterCard(
                        title = vod.name,
                        posterUrl = vod.pic,
                        cornerText = vod.remarks ?: vod.year,
                        onClick = { onOpenDetail(vod.sourceId, vod.vodId, vod.name) },
                        onLongClick = { onSearchVod(vod.name) },
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** 某个源还在加载时展示的骨架海报数量。 */
private const val PLACEHOLDER_COUNT = 6
