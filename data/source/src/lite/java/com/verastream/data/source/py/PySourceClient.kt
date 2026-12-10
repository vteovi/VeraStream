package com.verastream.data.source.py

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import com.verastream.core.model.Source
import com.verastream.data.source.jar.JarPlayback
import com.verastream.data.source.maccms.MacCmsPage
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lite 版没有打包 Python 运行时（`:thirdparty:chaquo`），
 * 这里保留与完整版完全相同的入口，调用一律返回「不支持」。
 */
@Singleton
class PySourceClient @Inject constructor() {

    /** Lite 版不能加载 `.py` 爬虫源。 */
    val isSupported: Boolean = false

    suspend fun homeContent(source: Source): AppResult<MacCmsPage> = unsupported()

    suspend fun categoryContent(source: Source, typeId: String, page: Int): AppResult<MacCmsPage> =
        unsupported()

    suspend fun detailContent(source: Source, vodId: String): AppResult<MacCmsPage> = unsupported()

    suspend fun searchContent(source: Source, keyword: String, page: Int): AppResult<MacCmsPage> =
        unsupported()

    suspend fun playback(source: Source, flag: String, id: String): AppResult<JarPlayback?> =
        unsupported()

    private fun <T> unsupported(): AppResult<T> =
        AppResult.Failure(DataError.Parse("Lite 版不支持 Python 源"))
}
