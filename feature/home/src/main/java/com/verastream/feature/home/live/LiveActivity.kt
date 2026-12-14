package com.verastream.feature.home.live

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.verastream.core.ui.theme.VeraStreamTheme
import dagger.hilt.android.AndroidEntryPoint

/** 直播页入口：从首页顶栏的电视按钮进入。 */
@AndroidEntryPoint
class LiveActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VeraStreamTheme {
                LiveScreen(onBack = { finish() })
            }
        }
    }
}
