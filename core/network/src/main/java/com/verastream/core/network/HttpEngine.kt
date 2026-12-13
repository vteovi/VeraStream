package com.verastream.core.network

import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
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
        // 采集站常见自签 / 过期 / 域名不匹配证书，还有只开 TLS 1.0/1.1 的老服务器。
        // TVBox、影枢这类播放器都是直接放行，不然用户在别处能用的源在这里握手就失败
        .sslSocketFactory(UnsafeSsl.socketFactory, UnsafeSsl.trustManager)
        .hostnameVerifier { _, _ -> true }
        .connectionSpecs(
            listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT),
        )
        .build()
}

/** 放行所有证书与主机名，仅用于用户自行添加的视频源，不做敏感数据传输。 */
internal object UnsafeSsl {
    val trustManager: X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    val socketFactory: SSLSocketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf<TrustManager>(trustManager), null)
    }.socketFactory
}
