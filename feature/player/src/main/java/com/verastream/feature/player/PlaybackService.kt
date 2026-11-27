package com.verastream.feature.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * 后台播放服务：把 [PlaybackEngine] 里的 ExoPlayer 挂到 MediaSession 上，
 * 提供通知栏与锁屏控制，实现退到后台/息屏继续播放。
 */
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {

    @Inject
    lateinit var engine: PlaybackEngine

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        mediaSession = MediaSession.Builder(this, engine.localPlayer)
            .setSessionActivity(sessionActivity())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        // 只释放 MediaSession，播放器本体属于进程级单例，由引擎统一持有
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun sessionActivity(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        PlayerActivity.createResumeIntent(this),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        /**
         * 在前台 Activity 中调用，让播放服务启动并接管后台播放。
         * 这里用 startService 而不是 startForegroundService：
         * 真正的前台化由 Media3 在开始播放时完成，避免解析地址耗时导致 5 秒超时。
         */
        fun start(context: Context) {
            context.startService(Intent(context, PlaybackService::class.java))
        }
    }
}
