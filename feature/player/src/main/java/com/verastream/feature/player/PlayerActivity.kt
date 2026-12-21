package com.verastream.feature.player

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import com.verastream.core.model.PlaybackTarget
import com.verastream.core.model.PlayerOrientation
import com.verastream.core.datastore.AppSettings
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.ui.theme.VeraStreamTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 播放界面：只负责展示与交互，播放器本体由 [PlaybackEngine] 持有，
 * 因此退到后台后播放不会中断，回到界面时状态自动接续。
 * 继承 FragmentActivity 是为了使用 Cast SDK 自带的 MediaRouteButton（设备选择对话框依赖它）。
 */
@AndroidEntryPoint
class PlayerActivity : FragmentActivity() {

    @Inject
    lateinit var engine: PlaybackEngine

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private var pipParams: PictureInPictureParams? = null

    /** 是否处于画中画模式：用于识别“从画中画直接进入后台”（点了关闭按钮）。 */
    private var inPipMode = false

    /** 设置里的播放方向策略，进入页面后从设置流里同步（与 AppSettings 的默认值保持一致）。 */
    private var playerOrientation = PlayerOrientation.FOLLOW_VIDEO

    /** 页面是否已经进入后台（onStop 之后、onStart 之前）。 */
    private var activityStopped = false

    private val pipListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = updatePipParams()

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            updatePipParams()
            // 跟随视频模式下，拿到画面尺寸后才能决定横屏还是竖屏
            applyOrientation()
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 先同步读一次方向策略再显示第一帧：manifest 里写的是横屏，
        // 如果等异步设置流回来再改，会先横屏显示一帧再转竖屏，看着像“先横屏又转竖屏”
        playerOrientation = runBlocking(Dispatchers.IO) {
            settingsRepository.current().playerOrientation
        }
        applyOrientation()
        enableEdgeToEdge()
        applyImmersiveMode()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestNotificationPermission()

        val target = readTarget(intent)
        if (target != null) {
            engine.start(target)
        } else if (!engine.hasPlayback) {
            // 不是从列表进入，也没有正在播放的内容（例如通知被清理后重开）
            finish()
            return
        }
        PlaybackService.start(this)

        lifecycleScope.launch {
            settingsRepository.flow.collect { settings ->
                // 设置里别的项变化也会触发这个流，方向没变就别重复设置
                if (settings.playerOrientation == playerOrientation) return@collect
                playerOrientation = settings.playerOrientation
                applyOrientation()
            }
        }

        engine.localPlayer.addListener(pipListener)
        updatePipParams()

        setContent {
            val settings by settingsRepository.flow.collectAsStateWithLifecycle(initialValue = AppSettings())
            VeraStreamTheme(accent = settings.accent, darkMode = settings.darkMode) {
                val state by engine.controller.state.collectAsStateWithLifecycle()
                PlayerScreen(
                    player = engine.controller.currentPlayer ?: engine.localPlayer,
                    state = state,
                    onBack = { finish() },
                    onTogglePlay = engine.controller::togglePlay,
                    onSpeedBoostStart = engine.controller::startSpeedBoost,
                    onSpeedBoostEnd = engine.controller::stopSpeedBoost,
                    onSeek = engine.controller::seekTo,
                    onNextEpisode = engine.controller::playNextEpisode,
                    onSelectEpisode = engine.controller::selectEpisode,
                    onSelectLine = engine.controller::selectLine,
                    onSpeedSelected = engine.controller::setSpeed,
                    onToggleLock = engine.controller::toggleLock,
                    onControlsChanged = engine.controller::setControlsVisible,
                    onRetry = engine.controller::retry,
                    onToggleOrientation = ::toggleOrientation,
                    onEnterPip = ::enterPip,
                    onSniffed = engine.controller::startSniffed,
                    onSniffFailed = engine.controller::sniffFailed,
                    pipSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE),
                    seekSpanMs = settings.seekSensitivity.spanMs,
                    showPlaybackInfo = settings.showPlaybackInfo,
                    autoHideControls = settings.autoHideControls,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTop 复用实例时，可能带来新的播放目标
        readTarget(intent)?.let(engine::start)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ 由 setAutoEnterEnabled 接管，这里只处理旧版本
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        if (isInPictureInPictureMode || engine.controller.state.value.casting) return
        if (!engine.localPlayer.isPlaying) return
        enterPip()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            inPipMode = true
        } else if (activityStopped && inPipMode) {
            // 退出画中画的回调晚于 onStop 时（窗口已被关闭），在这里补一次暂停
            inPipMode = false
            engine.controller.pause()
        }
        engine.controller.setPip(isInPictureInPictureMode)
        updatePipParams()
    }

    override fun onStart() {
        super.onStart()
        activityStopped = false
    }

    override fun onResume() {
        super.onResume()
        // 回到全屏（画中画被展开）时清掉标记，避免之后按 Home 进画中画时误判
        if (!isInPictureInPictureMode) inPipMode = false
    }

    /**
     * 按设置决定屏幕方向。
     * 跟随视频时如果还没拿到画面尺寸，保持当前方向不动（manifest 的横屏），
     * 等 onVideoSizeChanged 再定，避免先竖屏再横屏地闪一下。
     */
    private fun applyOrientation() {
        when (playerOrientation) {
            PlayerOrientation.AUTO_ROTATE ->
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR

            PlayerOrientation.FOLLOW_SYSTEM ->
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

            PlayerOrientation.FOLLOW_VIDEO ->
                requestedOrientation = videoOrientation() ?: return
        }
    }

    private fun videoOrientation(): Int? {
        val size = engine.localPlayer.videoSize
        if (size.width <= 0 || size.height <= 0) return null
        val landscape = size.width * size.pixelWidthHeightRatio >= size.height
        return if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    /** 横竖屏切换：默认横屏，点一次切到竖屏，再点回横屏（跟随设备方向）。 */
    private fun toggleOrientation() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    /** 全屏沉浸：隐藏状态栏与导航栏，从边缘滑动可临时唤出。 */
    private fun applyImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 权限弹窗等系统窗口关闭后状态栏会重新出现，重新获得焦点时再隐藏一次
        if (hasFocus && !isInPictureInPictureMode) applyImmersiveMode()
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        // 个别 ROM 对画中画参数校验更严，失败时放弃画中画即可，不能影响播放
        runCatching {
            updatePipParams()
            val params = pipParams ?: return
            enterPictureInPictureMode(params)
        }
    }

    /** 同步画中画参数：宽高比跟随视频尺寸，Android 12+ 播放时允许按 Home 自动进入。 */
    private fun updatePipParams() {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val player = engine.localPlayer
            val casting = engine.controller.state.value.casting
            val builder = PictureInPictureParams.Builder()
            buildAspectRatio()?.let(builder::setAspectRatio)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(player.isPlaying && !casting)
                builder.setSeamlessResizeEnabled(true)
            }
            val params = builder.build()
            pipParams = params
            setPictureInPictureParams(params)
        }
    }

    private fun buildAspectRatio(): Rational? {
        val size = engine.localPlayer.videoSize
        if (size.width <= 0 || size.height <= 0) return null
        val ratio = (size.width.toFloat() * size.pixelWidthHeightRatio / size.height)
            .coerceIn(1f / MAX_PIP_ASPECT, MAX_PIP_ASPECT)
        return Rational((ratio * 1000).roundToInt(), 1000)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onStop() {
        super.onStop()
        activityStopped = true
        engine.saveProgress()
        pauseIfPipClosed()
    }

    override fun onPause() {
        super.onPause()
        pauseIfPipClosed()
    }

    /**
     * 画中画窗口被关闭时立即暂停播放。
     * 判断依据：刚从画中画回到前台又马上失去前台（展开成全屏不会走 onPause/onStop），
     * 且此时已不在画中画模式里。关掉窗口后不会再回到前台，所以这里直接暂停；
     * 原先延迟检查的做法会让声音多响一小会儿。
     */
    private fun pauseIfPipClosed() {
        if (!inPipMode || isInPictureInPictureMode || isChangingConfigurations) return
        inPipMode = false
        engine.controller.pause()
    }

    override fun onDestroy() {
        engine.localPlayer.removeListener(pipListener)
        if (isFinishing && !isChangingConfigurations) {
            // 用户真正关闭播放界面（含画中画关闭按钮）时才停止播放
            engine.stopPlayback()
        }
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

        /** 从通知栏返回播放界面：不带目标，直接恢复引擎里正在播放的内容。 */
        fun createResumeIntent(context: Context): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
    }
}
