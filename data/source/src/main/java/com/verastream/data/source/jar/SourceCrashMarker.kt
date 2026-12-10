package com.verastream.data.source.jar

import android.content.Context
import com.verastream.core.model.Source
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 第三方爬虫源（Python / jar）的崩溃标记。
 *
 * 脚本导致的进程级崩溃（native abort、栈溢出等）在 Java 层 catch 不到，
 * 如果发生在启动阶段，表现就是「一打开 App 就闪退」。这里在真正执行脚本前
 * 把当前源同步写进 SharedPreferences，正常返回就清掉；下次启动发现标记还在，
 * 说明上次进程是被这个源带走的，直接关掉它，避免无限闪退。
 */
@Singleton
class SourceCrashMarker @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class CrashedSource(val id: Long, val name: String)

    fun begin(source: Source) {
        prefs.edit()
            .putLong(KEY_ID, source.id)
            .putString(KEY_NAME, source.name)
            .putLong(KEY_AT, System.currentTimeMillis())
            .commit()
    }

    fun end() {
        prefs.edit().remove(KEY_ID).remove(KEY_NAME).remove(KEY_AT).commit()
    }

    /** 取出并清除上次留下的崩溃标记；太久远的不算（多半是手动杀进程）。 */
    fun consume(): CrashedSource? {
        val id = prefs.getLong(KEY_ID, 0L)
        if (id <= 0L) return null
        val name = prefs.getString(KEY_NAME, null).orEmpty()
        val at = prefs.getLong(KEY_AT, 0L)
        end()
        if (System.currentTimeMillis() - at > STALE_MS) return null
        return CrashedSource(id, name)
    }

    private companion object {
        const val PREFS = "source_crash"
        const val KEY_ID = "source_id"
        const val KEY_NAME = "source_name"
        const val KEY_AT = "at"

        /** 标记超过这个时间就不认：正常使用中被系统杀掉也会留下标记。 */
        const val STALE_MS = 10 * 60 * 1000L
    }
}
