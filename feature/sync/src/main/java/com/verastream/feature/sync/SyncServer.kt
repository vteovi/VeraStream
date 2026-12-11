package com.verastream.feature.sync

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 共享端的极简 HTTP 服务：只处理 `GET /sync`，返回 JSON 数据。
 *
 * 局域网里只有这一个固定接口，用 ServerSocket 手写响应就够，
 * 不引第三方服务器框架，省体积也省依赖。
 */
class SyncServer private constructor(
    private val socket: ServerSocket,
    private val scope: CoroutineScope,
) {

    fun stop() {
        runCatching { socket.close() }
        scope.cancel()
    }

    private suspend fun serve(payload: suspend () -> ByteArray) {
        while (scope.isActive) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                break
            }
            scope.launch {
                // 单个连接出问题（对端中途断开等）不能带走整个共享服务
                runCatching { handle(client, payload) }
            }
        }
    }

    private suspend fun handle(client: Socket, payload: suspend () -> ByteArray) {
        client.use { connection ->
            // 对端只连不发（例如点了一下「测试连接」）时，别把连接挂太久
            connection.soTimeout = 15_000
            val reader = connection.getInputStream().bufferedReader()
            val requestLine = reader.readLine() ?: return
            // 读完请求头，避免对端还在写时直接关连接
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            val path = requestLine.split(' ').getOrNull(1).orEmpty()
            val (status, body) = if (requestLine.startsWith("GET ") && path.startsWith("/sync")) {
                runCatching { payload() }.fold(
                    onSuccess = { "200 OK" to it },
                    onFailure = { error ->
                        // 把失败原因带回接收端，界面上能直接看到是哪一步出的问题
                        val reason = (error.message ?: error.javaClass.simpleName).take(200)
                        val detail = JSONObject().apply { put("error", reason) }.toString()
                        "500 Internal Server Error" to detail.toByteArray(Charsets.UTF_8)
                    },
                )
            } else {
                "404 Not Found" to ByteArray(0)
            }
            val header = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: application/json; charset=utf-8\r\n")
                // 带上长度，接收端才能算出进度、也能立刻知道总共多大
                append("Content-Length: ").append(body.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            val output = connection.getOutputStream()
            output.write(header.toByteArray(Charsets.UTF_8))
            output.write(body)
            output.flush()
        }
    }

    companion object {
        /** 启动服务。端口被占用时返回 null，由界面提示用户。 */
        fun start(port: Int, payload: suspend () -> ByteArray): SyncServer? = runCatching {
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
            val server = SyncServer(socket, CoroutineScope(SupervisorJob() + Dispatchers.IO))
            server.scope.launch { server.serve(payload) }
            server
        }.getOrNull()
    }
}
