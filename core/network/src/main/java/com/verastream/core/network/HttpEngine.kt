package com.verastream.core.network

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** 已解码为文本的响应，`body` 统一为 UTF-8 字符串。 */
data class TextResponse(
    val body: String,
    val code: Int,
    val finalUrl: String,
)

/** 网络访问抽象，方便用 MockWebServer 与假实现替换。 */
interface HttpEngine {
    suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): AppResult<TextResponse>
}

class OkHttpHttpEngine(
    private val client: OkHttpClient,
) : HttpEngine {

    override suspend fun getText(url: String, headers: Map<String, String>): AppResult<TextResponse> =
        withContext(Dispatchers.IO) {
            try {
                val builder = Request.Builder().url(url).get()
                headers.forEach { (key, value) -> builder.header(key, value) }
                client.newCall(builder.build()).execute().use { response ->
                    val bytes = response.body?.bytes() ?: ByteArray(0)
                    val text = CharsetSniffer.decode(bytes, response.header("Content-Type"))
                    if (!response.isSuccessful) {
                        AppResult.Failure(DataError.Http(response.code))
                    } else {
                        AppResult.Success(
                            TextResponse(
                                body = text,
                                code = response.code,
                                finalUrl = response.request.url.toString(),
                            ),
                        )
                    }
                }
            } catch (e: SocketTimeoutException) {
                AppResult.Failure(DataError.Timeout(e.message))
            } catch (e: IOException) {
                AppResult.Failure(DataError.Network(e.message))
            } catch (e: Exception) {
                AppResult.Failure(DataError.Unknown(e.message))
            }
        }
}

object DefaultHttpClientFactory {
    fun create(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()
}
