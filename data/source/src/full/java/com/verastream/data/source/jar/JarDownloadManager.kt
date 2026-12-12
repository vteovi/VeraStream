package com.verastream.data.source.jar

import android.content.Context
import com.github.catvod.utils.Util
import com.verastream.core.common.AppDispatchers
import com.verastream.core.common.AppResult
import com.verastream.core.model.DataError
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 爬虫 jar 的下载与缓存。
 *
 * jar 存到 `filesDir/jar`，进程重启后直接复用，不用每次打开源都重新下载；
 * 下载任务跑在应用级作用域，切页面甚至离开源管理页也会继续，
 * 进度通过 [downloads] 暴露，界面可以随时重新订阅查看。
 */
@Singleton
class JarDownloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    dispatchers: AppDispatchers,
) {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val jobs = HashMap<String, Deferred<AppResult<File>>>()
    private val jobLock = Mutex()
    private val _downloads = MutableStateFlow<Map<String, JarDownload>>(emptyMap())
    val downloads: StateFlow<Map<String, JarDownload>> = _downloads.asStateFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** jar 地址可能带 `;md5;xxx` 校验段，拆出纯地址。 */
    fun urlOf(raw: String): String = raw.substringBefore(";md5;").trim()

    fun md5Of(raw: String): String = raw.substringAfter(";md5;", "").trim()

    fun fileOf(raw: String): File = File(dir(), Util.md5(urlOf(raw)) + ".jar")

    /** 已经下载且校验通过的 jar，没有则返回 null。 */
    fun cached(raw: String): File? {
        val file = fileOf(raw)
        if (!file.exists() || file.length() <= 0L) return null
        val md5 = md5Of(raw)
        if (md5.isNotEmpty() && !Util.md5(file).equals(md5, ignoreCase = true)) return null
        return file.lockDown()
    }

    /**
     * 确保 jar 已就绪：有缓存直接返回；否则复用（或启动）一个应用级下载任务并等它完成。
     * 调用方页面被销毁不会中断下载，下次调用会挂到同一个任务上。
     */
    suspend fun ensure(raw: String, label: String): AppResult<File> {
        val url = urlOf(raw)
        if (url.isBlank()) return AppResult.Failure(DataError.Parse("该源没有配置 jar 地址"))
        cached(raw)?.let { return AppResult.Success(it) }
        if (!url.startsWith("http")) {
            return AppResult.Failure(
                DataError.Parse("爬虫 jar 是相对路径「$url」，请通过订阅链接重新导入该源"),
            )
        }
        val job = jobLock.withLock {
            jobs[url] ?: scope.async {
                try {
                    download(raw, label)
                } finally {
                    jobLock.withLock { jobs.remove(url) }
                }
            }.also { jobs[url] = it }
        }
        return job.await()
    }

    /**
     * 后台预热 jar：立即返回，不阻塞调用方（例如设备同步导入完成后）。
     * 下载进度照样进 [downloads]，真正使用时 [ensure] 会挂到同一个任务上。
     */
    fun prefetch(raw: String, label: String) {
        val url = urlOf(raw)
        if (url.isBlank() || !url.startsWith("http")) return
        if (cached(raw) != null) return
        scope.launch { ensure(raw, label) }
    }

    private suspend fun download(raw: String, label: String): AppResult<File> {
        val url = urlOf(raw)
        _downloads.update { it + (url to JarDownload(url = url, label = label)) }
        var lastFailure: AppResult.Failure? = null
        try {
            for (attempt in 1..MAX_ATTEMPTS) {
                val result = downloadOnce(raw, label)
                if (result is AppResult.Success) return result
                lastFailure = result as AppResult.Failure
                // 4xx、内容为空、md5 不符这类确定性失败重试也没用
                if (!retryable(lastFailure.error)) return result
                if (attempt < MAX_ATTEMPTS) delay(RETRY_DELAY_MS * attempt)
            }
            return lastFailure ?: AppResult.Failure(DataError.Unknown("下载爬虫 jar 失败"))
        } finally {
            _downloads.update { it - url }
        }
    }

    /** 一次下载尝试：先写 `.part` 临时文件，成功后再改名成正式缓存。 */
    private fun downloadOnce(raw: String, label: String): AppResult<File> {
        val url = urlOf(raw)
        val target = fileOf(raw)
        val temp = File(target.parentFile, target.name + ".part")
        return try {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) {
                    return AppResult.Failure(DataError.Http(response.code))
                }
                val body = response.body ?: return AppResult.Failure(DataError.Empty("爬虫 jar 内容为空"))
                val total = body.contentLength()
                temp.delete()
                var received = 0L
                var lastPercent = -1
                body.byteStream().use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var lastProgressAt = System.currentTimeMillis()
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            received += read
                            val now = System.currentTimeMillis()
                            // 进度太密会拖慢下载，按百分比或 200ms 节流
                            val percent = if (total > 0) ((received * 100) / total).toInt() else -1
                            if (percent != lastPercent || now - lastProgressAt >= PROGRESS_INTERVAL_MS) {
                                lastPercent = percent
                                lastProgressAt = now
                                _downloads.update {
                                    it + (url to JarDownload(url, label, received, total))
                                }
                            }
                        }
                    }
                }
                if (temp.length() <= 0L) {
                    return AppResult.Failure(DataError.Empty("爬虫 jar 内容为空"))
                }
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                val md5 = md5Of(raw)
                if (md5.isNotEmpty() && !Util.md5(target).equals(md5, ignoreCase = true)) {
                    target.delete()
                    AppResult.Failure(DataError.Parse("爬虫 jar 校验失败，下载内容与配置里的 md5 不一致"))
                } else {
                    AppResult.Success(target.lockDown())
                }
            }
        } catch (e: IOException) {
            AppResult.Failure(DataError.Network(e.message ?: "下载爬虫 jar 失败"))
        } catch (e: Exception) {
            AppResult.Failure(DataError.Unknown(e.message ?: "下载爬虫 jar 失败"))
        } finally {
            temp.delete()
        }
    }

    /** 网络类错误才值得重试；地址错误、内容为空、校验不通过重试也没用。 */
    private fun retryable(error: DataError): Boolean = when (error) {
        is DataError.Network, is DataError.Timeout -> true
        is DataError.Http -> error.code >= 500 || error.code == 429
        else -> false
    }

    private fun dir(): File = File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    /**
     * Android 14 起 DexClassLoader 拒绝加载可写的 dex（报 “Writable dex file is not allowed”），
     * jar 必须设成只读；重新下载时会先删除旧文件再改名，不受影响。
     */
    private fun File.lockDown(): File {
        runCatching {
            if (!setReadOnly()) setWritable(false, false)
        }
        return this
    }

    private companion object {
        const val DIR_NAME = "jar"
        const val PROGRESS_INTERVAL_MS = 200L

        /** 网络抖动时重试几次；不少爬虫 jar 放在经常抽风的对象存储/CDN 上。 */
        const val MAX_ATTEMPTS = 3
        const val RETRY_DELAY_MS = 1_500L
    }
}
