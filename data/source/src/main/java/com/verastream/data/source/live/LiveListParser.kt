package com.verastream.data.source.live

import com.verastream.core.model.LiveChannel
import com.verastream.core.model.LiveGroup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 直播频道列表解析，兼容 TVBox 的几种常见格式：
 *
 * - m3u：`#EXTINF:-1 tvg-name="CCTV1" group-title="央视",CCTV-1` + 下一行播放地址；
 * - txt：`央视,#genre#` 切换分组，`CCTV-1,http://a#http://b` 一个频道多条线路；
 * - json：`[{"group":"央视","channels":[{"name":"CCTV1","urls":["http://a"]}]}]`，
 *   也兼容 `{"groups":[...]}`、`{"lives":[...]}` 以及扁平的 `[{"name":"CCTV1","url":"..."}]`。
 */
object LiveListParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(text: String): List<LiveGroup> {
        val body = text.trim().removePrefix("\uFEFF").trim()
        if (body.isEmpty()) return emptyList()
        return when {
            body.startsWith("#EXTM3U", ignoreCase = true) -> parseM3u(body)
            body.startsWith("[") || body.startsWith("{") ->
                parseJson(body).takeIf { it.isNotEmpty() } ?: parseTxt(body)

            else -> parseTxt(body)
        }
    }

    private fun parseJson(body: String): List<LiveGroup> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val groups = linkedMapOf<String, MutableList<LiveChannel>>()

        fun add(group: String, channel: LiveChannel) {
            val name = group.ifBlank { DEFAULT_GROUP }
            groups.getOrPut(name) { mutableListOf() }.add(channel)
        }

        /** 一个对象里带 `channels` 数组时，把它当成一个分组展开。 */
        fun takeGroup(obj: JsonObject) {
            val channels = obj["channels"] as? JsonArray ?: return
            val groupName = obj.text("group") ?: obj.text("name") ?: DEFAULT_GROUP
            channels.forEach { element ->
                val channelObj = element as? JsonObject ?: return@forEach
                val channelName = channelObj.text("name") ?: return@forEach
                val urls = channelUrls(channelObj)
                if (urls.isNotEmpty()) add(groupName, LiveChannel(name = channelName, urls = urls))
            }
        }

        val list = when (root) {
            is JsonArray -> root
            is JsonObject -> GROUP_KEYS.firstNotNullOfOrNull { key ->
                (root[key] as? JsonArray)?.takeIf { it.isNotEmpty() }
            }
            else -> null
        } ?: return emptyList()

        list.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            if (obj["channels"] is JsonArray) {
                takeGroup(obj)
            } else {
                // 扁平写法：一个对象就是一个频道，没有分组信息
                val name = obj.text("name") ?: return@forEach
                val urls = channelUrls(obj)
                if (urls.isNotEmpty()) add(DEFAULT_GROUP, LiveChannel(name = name, urls = urls))
            }
        }
        return groups.toGroups()
    }

    /** 频道的线路：`urls` 数组、`urls` 字符串（`#` / `,` 分隔）或单个 `url`。 */
    private fun channelUrls(obj: JsonObject): List<String> {
        val raw = mutableListOf<String>()
        when (val urls = obj["urls"] ?: obj["url"]) {
            is JsonArray -> urls.forEach { element -> (element as? JsonPrimitive)?.contentOrNull()?.let(raw::add) }
            is JsonPrimitive -> urls.contentOrNull()?.let { text ->
                raw += text.split('#', ',').map { it.trim() }
            }

            else -> Unit
        }
        return raw.map { it.trim() }.filter(::isStreamUrl).distinct()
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

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonPrimitive.contentOrNull(): String? =
        if (this is JsonNull) null else content.takeIf { it.isNotBlank() }

    /** 只保留播放器能处理的协议；rtmp/rtsp 交给播放器报错，不在这里丢弃。 */
    private fun isStreamUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.startsWith("rtmp://") || lower.startsWith("rtsp://") ||
            lower.startsWith("rtp://") || lower.startsWith("udp://")
    }

    private val GROUP_KEYS = listOf("groups", "lives", "data", "list")
    private val GROUP_TITLE = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private const val DEFAULT_GROUP = "其他"
}
