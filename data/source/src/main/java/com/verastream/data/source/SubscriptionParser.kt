package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.common.normalizeApiUrl
import com.verastream.core.model.DataError
import com.verastream.core.model.SubscriptionEntry
import com.verastream.core.model.SubscriptionParseResult
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 订阅解析。主格式为自有 JSON，同时尽力兼容：
 * - 裸数组 `[{name, api}]`
 * - 单个 `{name, api}`
 * - TVBox 配置中的 `sites[type=1]`（仅苹果CMS 接口，spider 类型跳过并说明原因）
 */
@Singleton
class SubscriptionParser @Inject constructor() {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(raw: String): AppResult<SubscriptionParseResult> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return AppResult.Failure(DataError.Empty("订阅内容为空"))

        val root = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
            ?: return AppResult.Failure(DataError.Parse("订阅内容不是合法 JSON"))

        return when (root) {
            is JsonArray -> AppResult.Success(fromArray(root))
            is JsonObject -> when {
                root["sources"] is JsonArray -> AppResult.Success(fromOwnFormat(root))
                root["sites"] is JsonArray -> AppResult.Success(fromTvBox(root))
                root["api"] != null -> AppResult.Success(fromArray(JsonArray(listOf(root))))
                else -> AppResult.Failure(DataError.Parse("无法识别的订阅格式"))
            }
            else -> AppResult.Failure(DataError.Parse("无法识别的订阅格式"))
        }
    }

    private fun fromOwnFormat(root: JsonObject): SubscriptionParseResult {
        val entries = mutableListOf<SubscriptionEntry>()
        val skipped = mutableListOf<SubscriptionParseResult.SkippedEntry>()
        (root["sources"] as JsonArray).forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val name = obj.str("name").orEmpty()
            val api = obj.str("api").orEmpty()
            val enabled = obj.bool("enabled") ?: true
            if (api.isBlank()) {
                skipped += SubscriptionParseResult.SkippedEntry(name.ifBlank { "未命名" }, "缺少 api 字段")
                return@forEach
            }
            entries += SubscriptionEntry(name = name, api = api, enabled = enabled)
        }
        return dedupe(SubscriptionParseResult(entries, skipped))
    }

    private fun fromArray(array: JsonArray): SubscriptionParseResult {
        val entries = mutableListOf<SubscriptionEntry>()
        val skipped = mutableListOf<SubscriptionParseResult.SkippedEntry>()
        array.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val name = obj.str("name").orEmpty()
            val api = obj.str("api").orEmpty()
            if (api.isBlank()) {
                skipped += SubscriptionParseResult.SkippedEntry(name.ifBlank { "未命名" }, "缺少 api 字段")
                return@forEach
            }
            entries += SubscriptionEntry(name = name, api = api, enabled = obj.bool("enabled") ?: true)
        }
        return dedupe(SubscriptionParseResult(entries, skipped))
    }

    private fun fromTvBox(root: JsonObject): SubscriptionParseResult {
        val entries = mutableListOf<SubscriptionEntry>()
        val skipped = mutableListOf<SubscriptionParseResult.SkippedEntry>()
        (root["sites"] as JsonArray).forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val name = obj.str("name").orEmpty().ifBlank { "未命名" }
            val api = obj.str("api").orEmpty()
            val type = obj.int("type") ?: 0
            when {
                type != 1 -> skipped += SubscriptionParseResult.SkippedEntry(name, "仅支持 API 型源，已跳过 spider/XPath 源")
                api.isBlank() -> skipped += SubscriptionParseResult.SkippedEntry(name, "该源未提供 api 地址")
                !looksLikeMacCms(api) -> skipped += SubscriptionParseResult.SkippedEntry(name, "不是苹果CMS 接口")
                else -> entries += SubscriptionEntry(name = name, api = api, enabled = true)
            }
        }
        return dedupe(SubscriptionParseResult(entries, skipped))
    }

    private fun looksLikeMacCms(api: String): Boolean {
        val lower = api.lowercase()
        return lower.contains("api.php") || lower.contains("provide/vod")
    }

    private fun dedupe(result: SubscriptionParseResult): SubscriptionParseResult {
        val seen = mutableSetOf<String>()
        val entries = result.entries.filter { entry ->
            val key = normalizeApiUrl(entry.api)
            if (key.isBlank() || !seen.add(key)) return@filter false
            true
        }
        return result.copy(entries = entries)
    }

    private fun JsonObject.str(key: String): String? = stringValue(key)

    private fun JsonObject.int(key: String): Int? = stringValue(key)?.toIntOrNull()

    private fun JsonObject.bool(key: String): Boolean? = when (stringValue(key)?.lowercase()) {
        "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> null
    }

    private fun JsonObject.stringValue(key: String): String? {
        val element: JsonElement = this[key] ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        val content = primitive.content.trim()
        return content.ifEmpty { null }
    }
}
