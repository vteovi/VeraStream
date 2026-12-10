package com.verastream.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verastream.app.navigation.VeraNavHost
import com.verastream.core.datastore.AppSettings
import com.verastream.core.datastore.SettingsRepository
import com.verastream.core.model.DarkMode
import com.verastream.core.ui.theme.VeraStreamTheme
import com.verastream.data.source.jar.JarDownload
import com.verastream.data.source.jar.JarDownloadManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var jarDownloads: JarDownloadManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by settingsRepository.flow.collectAsStateWithLifecycle(initialValue = AppSettings())
            val downloads by jarDownloads.downloads.collectAsStateWithLifecycle(emptyMap())
            val dark = when (settings.darkMode) {
                DarkMode.SYSTEM -> isSystemInDarkTheme()
                DarkMode.LIGHT -> false
                DarkMode.DARK -> true
            }
            // 浅色主题下状态栏/导航栏图标要变深，否则白图标在浅背景上看不清
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            VeraStreamTheme(accent = settings.accent, darkMode = settings.darkMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        VeraNavHost()
                        // 爬虫 jar 在应用级后台下载，切到哪个页面都能看到进度
                        JarDownloadBanner(
                            downloads = downloads.values.toList(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(12.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 正在下载的爬虫 jar 进度条，没有下载任务时不占位。 */
@Composable
private fun JarDownloadBanner(
    downloads: List<JarDownload>,
    modifier: Modifier = Modifier,
) {
    if (downloads.isEmpty()) return
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            downloads.forEach { item ->
                Text(
                    text = if (item.indeterminate) {
                        "正在下载爬虫「${item.label}」"
                    } else {
                        "正在下载爬虫「${item.label}」 ${item.percent}%"
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
                if (item.indeterminate) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { item.percent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

