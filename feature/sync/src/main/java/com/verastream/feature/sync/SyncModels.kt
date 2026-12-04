package com.verastream.feature.sync

/** 可同步的数据类别；[key] 是传输时 JSON 里的字段名。 */
enum class SyncScope(val key: String, val label: String) {
    SOURCES("sources", "视频源"),
    SETTINGS("settings", "应用配置"),
    FAVORITES("favorites", "收藏"),
    HISTORY("history", "播放记录"),
}

/** 局域网内发现的一台设备。 */
data class LanDevice(val ip: String, val port: Int, val name: String) {
    val key: String get() = "$ip:$port"
}

/** 同步过程中可以预期、并且已经翻译成人话的失败，与底层网络异常分开。 */
class SyncException(message: String) : Exception(message)

/** 用户中途点了取消。 */
class SyncCancelled : Exception("已取消")

/** 导入结果：每一类实际写入（新增或更新）了多少条。 */
data class SyncImportSummary(val counts: Map<SyncScope, Int>) {
    val total: Int get() = counts.values.sum()
}
