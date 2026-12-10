package com.verastream.data.source.jar

import android.os.Looper
import android.os.Process
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

/**
 * 第三方爬虫线程的崩溃拦截。
 *
 * TVBox 的 jar 爬虫会自己起线程做网络与解析，这些线程里抛出的异常默认会把整个进程带走，
 * 表现就是「切到某个源、点某个标签，App 直接回桌面」。
 * 这里只给非主线程、且确实来自爬虫的异常兜底：记录日志后放行该线程，进程继续活着；
 * 主线程异常仍然交给系统默认处理，不掩盖我们自己的崩溃。
 */
object SpiderCrashGuard {

    private const val TAG = "SpiderCrashGuard"
    private val inFlight = AtomicInteger(0)

    /** 标记一次爬虫调用开始/结束，调用期间起的线程出错按爬虫问题处理。 */
    fun enter() {
        inFlight.incrementAndGet()
    }

    fun exit() {
        inFlight.decrementAndGet()
    }

    /** 在 Application.onCreate 里安装，早于任何爬虫线程启动。 */
    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val main = Looper.getMainLooper()?.thread
            val fromSpider = thread !== main && (inFlight.get() > 0 || error.fromSpider())
            if (fromSpider) {
                Log.e(TAG, "爬虫线程崩溃已拦截：${thread.name}", error)
            } else {
                previous?.uncaughtException(thread, error)
                    ?: Process.killProcess(Process.myPid())
            }
        }
    }

    private fun Throwable.fromSpider(): Boolean =
        generateSequence(this) { it.cause }.any { throwable ->
            throwable.stackTrace.any { it.className.startsWith("com.github.catvod") }
        }
}
