package com.verastream.feature.player

import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.PlaybackTarget
import com.verastream.data.library.HistoryRepository
import com.verastream.data.source.SourceRepository
import com.verastream.data.source.VodRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

/**
 * 进程级播放引擎：ExoPlayer、播放控制器和请求头注入器都是单例，
 * 播放器 Activity 销毁（退到后台）不会中断播放，通知栏/锁屏通过 MediaSession 控制。
 */
@Singleton
@OptIn(UnstableApi::class)
class PlaybackEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    vodRepository: VodRepository,
    historyRepository: HistoryRepository,
    sourceRepository: SourceRepository,
    settingsRepository: SettingsRepository,
    okHttpClient: OkHttpClient,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val headerInjector = HeaderInjector()

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                DefaultDataSource.Factory(
                    context,
                    OkHttpDataSource.Factory(
                        okHttpClient.newBuilder().addInterceptor(headerInjector).build(),
                    ),
                ),
            ),
        )
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    val controller: PlayerController = PlayerController(
        scope = scope,
        vodRepository = vodRepository,
        historyRepository = historyRepository,
        sourceRepository = sourceRepository,
        settingsRepository = settingsRepository,
        headerInjector = headerInjector,
    ).apply { attach(player) }

    /** 是否还有可恢复的播放内容（从通知栏返回时用）。 */
    val hasPlayback: Boolean get() = controller.state.value.detail != null

    fun start(target: PlaybackTarget) = controller.load(target)

    /** 用户主动结束播放：停播并清空状态，同时关闭后台服务。 */
    fun stopPlayback() {
        controller.stop()
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    fun saveProgress() = controller.saveProgress()
}
