package com.verastream.feature.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.verastream.core.ui.theme.VeraStreamTheme
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * 直播播放页：只播直播地址，不参与点播的 [PlaybackEngine]，
 * 避免直播的音量 / 进度状态污染点播播放器。
 *
 * 一个频道常常有多条线路：某条拉不起来就自动换下一条，全都不行才提示失败原因，
 * 不再像以前那样停在黑屏上什么都不说。
 */
class LivePlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val urls = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty().filter { it.isNotBlank() }
        if (urls.isEmpty()) {
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "直播" }
        val ua = intent.getStringExtra(EXTRA_UA)
        val referer = intent.getStringExtra(EXTRA_REFERER)
        player = buildPlayer(ua, referer)

        setContent {
            VeraStreamTheme {
                LivePlayerScreen(
                    player = player,
                    title = title,
                    urls = urls,
                    onBack = { finish() },
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // 直播在后台继续播没有意义，退到后台就暂停，回来点一下继续
        player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun buildPlayer(ua: String?, referer: String?): ExoPlayer {
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        val headers = buildMap {
            ua?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
            referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
        }
        val dataSource = OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(headers)
            .setUserAgent(ua?.takeIf { it.isNotBlank() } ?: DEFAULT_UA)
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .build()
    }

    companion object {
        private const val EXTRA_URLS = "live_urls"
        private const val EXTRA_TITLE = "live_title"
        private const val EXTRA_UA = "live_ua"
        private const val EXTRA_REFERER = "live_referer"
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

        fun createIntent(
            context: Context,
            urls: List<String>,
            title: String,
            ua: String?,
            referer: String? = null,
        ): Intent = Intent(context, LivePlayerActivity::class.java).apply {
            putStringArrayListExtra(EXTRA_URLS, ArrayList(urls.filter { it.isNotBlank() }))
            putExtra(EXTRA_TITLE, title)
            ua?.let { putExtra(EXTRA_UA, it) }
            referer?.let { putExtra(EXTRA_REFERER, it) }
        }
    }
}

@Composable
private fun LivePlayerScreen(
    player: ExoPlayer?,
    title: String,
    urls: List<String>,
    onBack: () -> Unit,
) {
    // 当前线路下标：失败自动往后挪；全部失败才把错误显示出来
    val index = remember(urls) { mutableStateOf(0) }
    val error = remember(urls) { mutableStateOf<String?>(null) }
    // 点「重试」时自增，触发重新 prepare
    val retry = remember(urls) { mutableStateOf(0) }

    LaunchedEffect(player, index.value, retry.value) {
        error.value = null
        val current = player ?: return@LaunchedEffect
        current.setMediaItem(MediaItem.fromUri(urls[index.value]))
        current.prepare()
        current.playWhenReady = true
    }

    DisposableEffect(player, urls) {
        val current = player ?: return@DisposableEffect onDispose { }
        val listener = object : Player.Listener {
            override fun onPlayerError(playerError: PlaybackException) {
                if (index.value < urls.lastIndex) {
                    index.value += 1
                } else {
                    error.value = describePlaybackError(playerError)
                }
            }
        }
        current.addListener(listener)
        onDispose { current.removeListener(listener) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    this.player = player
                    useController = true
                    controllerShowTimeoutMs = 3500
                    setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    keepScreenOn = true
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White,
                )
            }
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (urls.size > 1) {
                Text(
                    text = "线路 ${index.value + 1}/${urls.size}",
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        error.value?.let { message ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 32.dp),
                ) {
                    Text(
                        text = "直播播放失败",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message,
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = {
                        index.value = 0
                        retry.value += 1
                    }) {
                        Text("重新播放", color = Color.White)
                    }
                }
            }
        }
    }
}

/** 把 ExoPlayer 的错误码翻成用户能看懂的一句话。 */
private fun describePlaybackError(error: PlaybackException): String {
    error.cause?.message?.takeIf { it.isNotBlank() }?.let { return it }
    return when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        -> "网络连接失败，直播地址可能已失效"

        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "服务器拒绝了拉流请求（可能需要 Referer）"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        -> "这个地址不是播放器认识的直播流格式"

        else -> "${error.errorCodeName}：${error.message}"
    }
}
