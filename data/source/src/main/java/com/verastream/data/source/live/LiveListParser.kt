package com.verastream.data.source.live

import com.verastream.core.model.LiveChannel
import com.verastream.core.model.LiveGroup

/**
 * 直播频道列表解析，兼容 TVBox 的两种常见格式：
 *
 * - m3u：`#EXTINF:-1 tvg-name="CCTV1" group-title="央视",CCTV-1` + 下一行播放地址；
 * - txt：`央视,#genre#` 切换分组，`CCTV-1,http://a#http://b` 一个频道多条线路。
 */
object LiveListParser {

    fun parse(text: String): List<LiveGroup> {
        val body = text.trim()
        if (body.isEmpty()) return emptyList()
        return if (body.startsWith("#EXTM3U", ignoreCase = true)) parseM3u(body) else parseTxt(body)
    }

    private fun parseM3u(body: String): List<LiveGroup> {
        val groups = linkedMapOf<String, MutableList<LiveChannel>>()
        var currentGroup = DEFAULT_GROUP
        var pendingName: String? = null
        var pendingGroup: String? = null
        body.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    pendingGroup = GROUP_TITLE.find(line)?.groupValues?.get(1)
                    pendingName = line.substringAfter(',', "").trim().ifEmpty { null }
                }

                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    currentGroup = line.substringAfter(':').trim().ifBlank { currentGroup }
                }

                line.startsWith("#") -> Unit
                isStreamUrl(line) -> {
                    val name = pendingName ?: return@forEach
                    val group = pendingGroup?.takeIf { it.isNotBlank() } ?: currentGroup
                    groups.getOrPut(group) { mutableListOf() }
                        .add(LiveChannel(name = name, urls = listOf(line)))
                    pendingName = null
                    pendingGroup = null
                }
            }
        }
        return groups.toGroups()
    }

    private fun parseTxt(body: String): List<LiveGroup> {
        val groups = linkedMapOf<String, MutableList<LiveChannel>>()
        var currentGroup = DEFAULT_GROUP
        body.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("//")) return@forEach
            if (line.endsWith("#genre#")) {
                currentGroup = line.removeSuffix("#genre#").substringBefore(',').trim()
                    .ifBlank { DEFAULT_GROUP }
                return@forEach
            }
            val split = line.indexOf(',')
            if (split <= 0) return@forEach
            val name = line.substring(0, split).trim()
            val urls = line.substring(split + 1)
                .split('#')
                .map { it.trim() }
                .filter(::isStreamUrl)
                .distinct()
            if (name.isEmpty() || urls.isEmpty()) return@forEach
            groups.getOrPut(currentGroup) { mutableListOf() }
                .add(LiveChannel(name = name, urls = urls))
        }
        return groups.toGroups()
    }

    /**
     * 同一个频道在列表里可能出现多次（多线路各写一行），
     * 这里按频道名合并，把 URL 全部保留下来，播放时优先用第一条。
     */
    private fun Map<String, MutableList<LiveChannel>>.toGroups(): List<LiveGroup> =
        map { (name, channels) ->
            val merged = linkedMapOf<String, MutableList<String>>()
            channels.forEach { channel ->
                merged.getOrPut(channel.name) { mutableListOf() }.addAll(channel.urls)
            }
            LiveGroup(
                name = name.ifBlank { DEFAULT_GROUP },
                channels = merged.map { (channelName, urls) ->
                    LiveChannel(name = channelName, urls = urls.distinct())
                },
            )
        }.filter { it.channels.isNotEmpty() }

    /** 只保留播放器能处理的协议；rtmp/rtsp 交给播放器报错，不在这里丢弃。 */
    private fun isStreamUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.startsWith("rtmp://") || lower.startsWith("rtsp://") ||
            lower.startsWith("rtp://") || lower.startsWith("udp://")
    }

    private val GROUP_TITLE = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private const val DEFAULT_GROUP = "其他"
}
