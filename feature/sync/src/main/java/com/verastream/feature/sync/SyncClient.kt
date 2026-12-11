package com.verastream.feature.sync

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** 同步端的 HTTP 客户端：拉取对方共享的数据，并把异常翻译成能照着排查的提示。 */
object SyncClient {

    private const val CONNECT_TIMEOUT_MS = 10_000L

    /**
     * 接收数据的空闲超时：只要还有字节在来就不算超时。
     * 历史记录多的时候数据量不小，用固定总超时会在传完之前就被掐断。
     */
    private const val READ_TIMEOUT_MS = 20_000L

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /**
     * 拉取对方数据。
     *
     * 连接阶段失败会自动补试一次：手机息屏后 Wi-Fi 进入省电，
     * 第一个握手包常被直接丢掉，隔几百毫秒再发往往就能连上。
     *
     * [onProgress] 每收到一块数据回调一次（已接收字节数, 总字节数，未知为 -1）。
     * [isCancelled] 返回 true 时立刻中断并抛 [SyncCancelled]。
     */
    suspend fun fetch(
        host: String,
        port: Int,
        onProgress: (received: Long, total: Long) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): ByteArray = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                return@withContext fetchOnce(host, port, onProgress, isCancelled)
            } catch (e: SyncCancelled) {
                throw e
            } catch (e: SyncException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt == 0) delay(700)
            }
        }
        throw lastError ?: SyncException("连接失败")
    }

    private fun fetchOnce(
        host: String,
        port: Int,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean,
    ): ByteArray {
        val request = Request.Builder().url("http://$host:$port/sync").get().build()
        client.newCall(request).execute().use { response ->
            if (response.code != 200) {
                val detail = runCatching { response.body?.string() }.getOrNull()
                val reason = detail
                    ?.let { runCatching { org.json.JSONObject(it).optString("error") }.getOrNull() }
                    ?.takeIf { it.isNotBlank() }
                throw SyncException(
                    if (reason != null) {
                        "对方 $host:$port 同步失败（HTTP ${response.code}）：$reason"
                    } else {
                        "对方 $host:$port 返回 HTTP ${response.code}，这个端口上跑的可能不是 VeraStream。"
                    },
                )
            }
            val body = response.body ?: throw SyncException("对方没有返回数据")
            val total = body.contentLength()
            val source = body.source()
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var received = 0L
            while (true) {
                if (isCancelled()) throw SyncCancelled()
                val read = source.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                received += read
                onProgress(received, total)
            }
            return output.toByteArray()
        }
    }

    /** 只探测端口是否可达（连上即断开），返回耗时毫秒。用于「测试连接」。 */
    suspend fun ping(host: String, port: Int, timeoutMs: Int = 6_000): Long =
        withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            System.currentTimeMillis() - startedAt
        }

    /** 把底层异常翻译成能照着排查的一句话。 */
    fun describeError(error: Throwable, host: String, port: Int): String {
        val target = "$host:$port"
        return when (error) {
            is SyncCancelled -> "已取消同步，本地数据没有改动。"
            is SyncException -> error.message ?: "同步失败"
            is SocketTimeoutException ->
                "连接 $target 超时：对方没有回应。\n" +
                    "· 对方 App 是否还开着「开启共享」\n" +
                    "· 手机是否已息屏（息屏后系统会断开 Wi-Fi）\n" +
                    "· 两台设备是否连的同一个 Wi-Fi"

            is IOException -> {
                val message = error.message.orEmpty().lowercase()
                when {
                    "timed out" in message ->
                        "连接 $target 超时：对方没有回应。\n" +
                            "· 对方 App 是否还开着「开启共享」\n" +
                            "· 手机是否已息屏\n" +
                            "· 两台设备是否连的同一个 Wi-Fi"

                    "refused" in message ->
                        "对方 $host 拒绝连接（$port 端口没有在监听）。\n" +
                            "多半是对方已经关掉了「开启共享」，或 App 被系统回收了。"

                    "unreachable" in message || "no route" in message || "host is down" in message ->
                        "网络到不了 $host。\n请确认对方 IP 没有变更、两台设备在同一 Wi-Fi。"

                    "failed host lookup" in message || "unknownhost" in message ->
                        "找不到地址 $host，请检查 IP 是否输错。"

                    else -> "网络错误：${error.message}（$target）"
                }
            }

            else -> "$target 同步失败：${error.message}"
        }
    }
}
