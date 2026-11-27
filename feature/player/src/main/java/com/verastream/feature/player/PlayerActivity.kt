package com.verastream.feature.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.verastream.core.model.PlaybackTarget
import com.verastream.core.ui.theme.VeraStreamTheme
import com.verastream.data.library.HistoryRepository
import com.verastream.data.source.SourceRepository
import com.verastream.data.source.VodRepository
import com.verastream.core.datastore.SettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.roundToInt
import okhttp3.OkHttpClient

@AndroidEntryPoint
class PlayerActivity : ComponentActivity() {

    @Inject
    lateinit var vodRepository: VodRepository

    @Inject
    lateinit var historyRepository: HistoryRepository

    @Inject
    lateinit var sourceRepository: SourceRepository

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var okHttpClient: OkHttpClient

    private val headerInjector = HeaderInjector()
    private lateinit var player: ExoPlayer
    private lateinit var controller: PlayerController
    private var pipParams: PictureInPictureParams? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val target = readTarget(intent)
        if (target == null) {
            finish()
            return
        }

        val httpClient = okHttpClient.newBuilder().addInterceptor(headerInjector).build()
        val dataSourceFactory = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(httpClient))
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = updatePipParams()

            override fun onVideoSizeChanged(videoSize: VideoSize) = updatePipParams()
        })

        controller = PlayerController(
            context = this,
            scope = lifecycleScope,
            vodRepository = vodRepository,
            historyRepository = historyRepository,
            sourceRepository = sourceRepository,
            settingsRepository = settingsRepository,
            headerInjector = headerInjector,
        )
        controller.attach(player)
        controller.load(target)

        setContent {
            VeraStreamTheme {
                val state by controller.state.collectAsStateWithLifecycle()
                PlayerScreen(
                    player = player,
                    state = state,
                    onBack = { finish() },
                    onTogglePlay = controller::togglePlay,
                    onSeek = controller::seekTo,
                    onNextEpisode = controller::playNextEpisode,
                    onSelectEpisode = controller::selectEpisode,
                    onSelectLine = controller::selectLine,
                    onSpeedSelected = controller::setSpeed,
                    onToggleLock = controller::toggleLock,
                    onControlsChanged = controller::setControlsVisible,
                    onRetry = { controller.load(target) },
                )
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ 由 setAutoEnterEnabled 接管，这里只处理旧版本
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        if (isInPictureInPictureMode || !player.isPlaying) return
        enterPip()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (::controller.isInitialized) controller.setPip(isInPictureInPictureMode)
        updatePipParams()
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        updatePipParams()
        val params = pipParams ?: return
        enterPictureInPictureMode(params)
    }

    /** 同步画中画参数：宽高比跟随视频尺寸，Android 12+ 播放时允许按 Home 自动进入。 */
    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !::player.isInitialized) return
        val builder = PictureInPictureParams.Builder()
        buildAspectRatio()?.let(builder::setAspectRatio)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(player.isPlaying)
            builder.setSeamlessResizeEnabled(true)
        }
        val params = builder.build()
        pipParams = params
        setPictureInPictureParams(params)
    }

    private fun buildAspectRatio(): Rational? {
        val size = player.videoSize
        if (size.width <= 0 || size.height <= 0) return null
        val ratio = (size.width.toFloat() * size.pixelWidthHeightRatio / size.height)
            .coerceIn(1f / MAX_PIP_ASPECT, MAX_PIP_ASPECT)
        return Rational((ratio * 1000).roundToInt(), 1000)
    }

    override fun onStop() {
        super.onStop()
        controller.saveProgress()
    }

    override fun onDestroy() {
        controller.release()
        player.release()
        super.onDestroy()
    }

    private fun readTarget(intent: Intent?): PlaybackTarget? {
        val sourceId = intent?.getLongExtra(EXTRA_SOURCE_ID, -1L) ?: -1L
        val vodId = intent?.getStringExtra(EXTRA_VOD_ID) ?: return null
        if (sourceId < 0L || vodId.isBlank()) return null
        return PlaybackTarget(
            sourceId = sourceId,
            vodId = vodId,
            vodName = intent.getStringExtra(EXTRA_VOD_NAME).orEmpty(),
            vodPic = intent.getStringExtra(EXTRA_VOD_PIC),
            lineIndex = intent.getIntExtra(EXTRA_LINE_INDEX, 0),
            episodeIndex = intent.getIntExtra(EXTRA_EPISODE_INDEX, 0),
            positionMs = intent.getLongExtra(EXTRA_POSITION, 0L),
        )
    }

    companion object {
        /** 画中画允许的最大宽高比（系统限制为 2.39:1）。 */
        private const val MAX_PIP_ASPECT = 2.39f

        private const val EXTRA_SOURCE_ID = "extra_source_id"
        private const val EXTRA_VOD_ID = "extra_vod_id"
        private const val EXTRA_VOD_NAME = "extra_vod_name"
        private const val EXTRA_VOD_PIC = "extra_vod_pic"
        private const val EXTRA_LINE_INDEX = "extra_line_index"
        private const val EXTRA_EPISODE_INDEX = "extra_episode_index"
        private const val EXTRA_POSITION = "extra_position"

        fun createIntent(context: Context, target: PlaybackTarget): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_SOURCE_ID, target.sourceId)
                putExtra(EXTRA_VOD_ID, target.vodId)
                putExtra(EXTRA_VOD_NAME, target.vodName)
                putExtra(EXTRA_VOD_PIC, target.vodPic)
                putExtra(EXTRA_LINE_INDEX, target.lineIndex)
                putExtra(EXTRA_EPISODE_INDEX, target.episodeIndex)
                putExtra(EXTRA_POSITION, target.positionMs)
            }
    }
}
