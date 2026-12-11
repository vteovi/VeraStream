package com.verastream.feature.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.verastream.core.ui.theme.VeraStreamTheme
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * 直播播放页：只播单条直播地址，不参与点播的 [PlaybackEngine]，
 * 避免直播的音量 / 进度状态污染点播播放器。
 */
class LivePlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (url.isEmpty()) {
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "直播" }
        val ua = intent.getStringExtra(EXTRA_UA)
        player = buildPlayer(ua)

        setContent {
            VeraStreamTheme {
                LivePlayerScreen(
                    player = player,
                    title = title,
                    url = url,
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

    private fun buildPlayer(ua: String?): ExoPlayer {
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        val headers = if (ua.isNullOrBlank()) emptyMap() else mapOf("User-Agent" to ua)
        val dataSource = OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(headers)
            .setUserAgent(ua?.takeIf { it.isNotBlank() } ?: DEFAULT_UA)
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .build()
    }

    companion object {
        private const val EXTRA_URL = "live_url"
        private const val EXTRA_TITLE = "live_title"
        private const val EXTRA_UA = "live_ua"
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

        fun createIntent(context: Context, url: String, title: String, ua: String?): Intent =
            Intent(context, LivePlayerActivity::class.java).apply {
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_TITLE, title)
                ua?.let { putExtra(EXTRA_UA, it) }
            }
    }
}

@Composable
private fun LivePlayerScreen(
    player: ExoPlayer?,
    title: String,
    url: String,
    onBack: () -> Unit,
) {
    val mediaItem = remember(url) { MediaItem.fromUri(url) }
    DisposableEffect(player, mediaItem) {
        player?.apply {
            setMediaItem(mediaItem)
            prepare()
            playWhenReady = true
        }
        onDispose { player?.stop() }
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
        }
    }
}
