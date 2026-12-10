package com.verastream.data.source.jar

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lite 版不会下载爬虫 jar，这里保留与完整版一致的入口：
 * 进度流恒为空，界面上的下载进度卡片因此永远不会出现。
 */
@Singleton
class JarDownloadManager @Inject constructor() {

    val downloads: StateFlow<Map<String, JarDownload>> =
        MutableStateFlow<Map<String, JarDownload>>(emptyMap()).asStateFlow()
}
