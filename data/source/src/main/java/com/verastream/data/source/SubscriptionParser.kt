package com.verastream.data.source

import com.verastream.core.common.AppResult
import com.verastream.core.common.normalizeApiUrl
import com.verastream.core.model.DataError
import com.verastream.core.model.LiveSource
import com.verastream.core.model.ParseApi
import com.verastream.core.model.SourceType
import com.verastream.core.model.SubscriptionEntry
import com.verastream.core.model.SubscriptionParseResult
import com.verastream.data.source.live.LivePlaylists
import com.verastream.data.source.tvbox.TvBoxCrypto
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 订阅解析。支持的输入：
 * - 自有 JSON `{sources:[...]}`
 * - 裸数组 `[{name, api}]`
 * - TVBox 配置（含加密配置）：从 `sites` 里挖出真实可用的苹果CMS 接口，
 *   接口可能直接写在 `api`，也可能藏在 spider 源的 `ext` 里；
 * - `urls` / `subs` / `subscriptions`：多仓地址，交给上层继续拉取。
 */
@Singleton
class SubscriptionParser @Inject constructor() {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(raw: String): AppResult<SubscriptionParseResult> {
        val trimmed = raw.trim().removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return AppResult.Failure(DataError.Empty("订阅内容为空"))

        // TVBox 加密配置先解出明文 JSON
        val content = TvBoxCrypto.decode(trimmed) ?: trimmed
        val root = parseJson(content)
            ?: return AppResult.Failure(DataError.Parse("订阅内容不是合法 JSON"))

        return when (root) {
            is JsonArray -> AppResult.Success(fromArray(root))
            is JsonObject -> {
                // sites 可能是数组，也可能是 {"data":[...]} 这类包装；键名还可能是 tbl_site / site
                val sites = extractSites(root)
                when {
                    root["sources"] is JsonArray -> AppResult.Success(fromOwnFormat(root))
                    sites != null || root["urls"] is JsonArray ->
                        AppResult.Success(fromTvBox(root, sites.orEmpty()))
                    root["api"] != null -> AppResult.Success(fromArray(JsonArray(listOf(root))))
                    else -> AppResult.Failure(DataError.Parse("无法识别的订阅格式"))
                }
            }
            else -> AppResult.Failure(DataError.Parse("无法识别的订阅格式"))
        }
    }

    /**
     * 解析 JSON：先按原样解析，失败再尝试截取内嵌的 JSON。
     * 后者能兼容 JSONP（`callback({...})`）、`var config = {...};`
     * 以及正文前后夹了说明文字的配置文件。
     */
    private fun parseJson(text: String): JsonElement? {
        runCatching { json.parseToJsonElement(text) }.getOrNull()?.let { return it }
        listOf('{' to '}', '[' to ']').forEach { (open, close) ->
            val start = text.indexOf(open)
            val end = text.lastIndexOf(close)
            if (start >= 0 && end > start) {
                runCatching { json.parseToJsonElement(text.substring(start, end + 1)) }
                    .getOrNull()?.let { return it }
            }
        }
        return null
    }

    /**
     * 找出配置里的站点数组。兼容：
     * - `sites` / `tbl_site` / `site`（键名大小写不敏感）；
     * - 值可能是数组，也可能是 `{"default":1,"data":[...]}` 这类包装；
     * - 都对不上时，兜底扫顶层数组，要求元素都带 `api` 字段。
     */
    private fun extractSites(root: JsonObject): List<JsonObject>? {
        for (want in SITE_KEYS) {
            val entry = root.entries.firstOrNull { it.key.equals(want, ignoreCase = true) }
                ?: continue
            return siteList(entry.value)
        }
        root.values.forEach { value ->
            val list = (value as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return@forEach
            if (list.isNotEmpty() && list.all { it["api"] != null }) return list
        }
        return null
    }

    private fun siteList(value: JsonElement): List<JsonObject> = when (value) {
        is JsonArray -> value.mapNotNull { it as? JsonObject }
        is JsonObject -> SUB_KEYS.firstNotNullOfOrNull { key ->
            (value[key] as? JsonArray)?.mapNotNull { it as? JsonObject }?.takeIf { it.isNotEmpty() }
        }.orEmpty()

        else -> emptyList()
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
            entries += SubscriptionEntry(
                name = name,
                api = api,
                enabled = enabled,
                type = sourceTypeOf(api),
            )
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
            entries += SubscriptionEntry(
                name = name,
                api = api,
                enabled = obj.bool("enabled") ?: true,
                type = sourceTypeOf(api),
            )
        }
        return dedupe(SubscriptionParseResult(entries, skipped))
    }

    private fun fromTvBox(root: JsonObject, sites: List<JsonObject>): SubscriptionParseResult {
        val entries = mutableListOf<SubscriptionEntry>()
        val skipped = mutableListOf<SubscriptionParseResult.SkippedEntry>()
        // 很多配置把爬虫包放在根节点的 `spider`，站点里就不再写 jar
        val rootJar = root.str("spider").orEmpty()
        sites.forEach { obj ->
            val name = obj.str("name") ?: obj.str("key") ?: "未命名"
            val type = obj.int("type") ?: 0
            val api = obj.str("api").orEmpty()
            val jar = obj.str("jar").orEmpty().ifBlank { rootJar }

            // TVBox 的 JS 爬虫源（drpy）：api 直接指向 `.js` 脚本，ext 是站点参数。
            // 与 Python 源一样，多仓配置里常写相对路径（`./js/xxx.js`），由导入层按配置地址补全
            if (isJsApi(api)) {
                entries += SubscriptionEntry(
                    name = name,
                    api = api,
                    enabled = true,
                    type = SourceType.JS,
                    ext = extText(obj["ext"]),
                )
                return@forEach
            }

            // TVBox 的 Java 爬虫源：api 是 `csp_Xxx` 类名，jar 是爬虫包，ext 是站点参数。
            // 其中 csp_MacCmsApi / csp_AppYsV2 这类爬虫的 ext 本身就是该站的采集接口，
            // 能直接当采集站用就更省事（不用下载 jar，Lite 版也能用），优先按采集站导入。
            if (api.startsWith("csp_")) {
                val extCollection = obj["ext"]?.let(::extApi)?.takeIf(::looksLikeMacCms)
                when {
                    extCollection != null ->
                        entries += SubscriptionEntry(name = name, api = extCollection, enabled = true)

                    jar.isBlank() ->
                        skipped += SubscriptionParseResult.SkippedEntry(name, "爬虫源没有配置 jar 地址")

                    else -> entries += SubscriptionEntry(
                        name = name,
                        api = api,
                        enabled = true,
                        type = SourceType.JAR,
                        jarUrl = jar,
                        ext = extText(obj["ext"]),
                    )
                }
                return@forEach
            }

            // TVBox 的 Python 爬虫源：api 直接指向 `.py` 脚本，ext 是站点参数。
            // 很多多仓配置里写的是相对路径（`./py/xxx.py`），交给上层按配置地址补全
            if (api.contains(".py")) {
                entries += SubscriptionEntry(
                    name = name,
                    api = api,
                    enabled = true,
                    type = SourceType.PYTHON,
                    ext = extText(obj["ext"]),
                )
                return@forEach
            }

            val resolved = resolveApi(obj)
            when {
                resolved == null ->
                    skipped += SubscriptionParseResult.SkippedEntry(
                        name,
                        if (type != 1) "spider/插件源，没有可直接使用的采集接口" else "该源没有可用接口地址",
                    )

                else -> entries += SubscriptionEntry(name = name, api = resolved, enabled = true)
            }
        }
        return dedupe(
            SubscriptionParseResult(
                entries = entries,
                skipped = skipped,
                subscriptionUrls = collectSubscriptionUrls(root),
                lives = collectLives(root),
                parses = collectParses(root),
            ),
        )
    }

    /**
     * TVBox 配置里的网页解析接口 `parses`：`{name, type, url, ext}`。
     * `url` 可以是相对路径（多仓里常见 `./parse/xxx`），由导入层按配置地址补全。
     */
    private fun collectParses(root: JsonObject): List<ParseApi> {
        val array = root["parses"] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            val url = obj.str("url") ?: return@mapNotNull null
            ParseApi(
                name = name,
                type = obj.int("type") ?: 0,
                url = url,
                ext = extText(obj["ext"]),
            )
        }.distinctBy { it.name + "|" + it.url }
    }

    /**
     * TVBox 配置里的直播源 `lives`。
     *
     * 常见三种写法：
     * - `{name, url, ua}`：url 直接指向 m3u / txt / json 频道列表；
     * - `{group, channels:[{name, urls:[...]}]}`：频道已经展开，url 可能是
     *   `proxy://do=live&type=txt&ext=<base64 地址>`，需要解出真实列表地址；
     * - `{name, type:3, api:"csp_Live", ext:"..."}`：爬虫型，频道由 jar / js 脚本提供。
     *
     * 三类都保留下来：前两类进直播页，第三类至少要能在直播页说出「为什么没加载」，
     * 不能像以前那样在导入阶段被静默丢掉。
     */
    private fun collectLives(root: JsonObject): List<LiveSource> {
        val array = root["lives"] as? JsonArray ?: return emptyList()
        val result = mutableListOf<LiveSource>()
        array.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val rawName = obj.str("name") ?: obj.str("group").orEmpty()
            val name = rawName.takeIf { it.isNotBlank() && !it.equals("redirect", true) } ?: "直播"
            val ua = obj.str("ua")
            val playerType = obj.int("playerType") ?: 0
            val type = obj.int("type") ?: 0
            val api = obj.str("api") ?: obj.str("jar")
            val ext = extText(obj["ext"])
            val urls = mutableListOf<String>()
            obj.str("url")?.let(urls::add)
            val channels = obj["channels"] as? JsonArray
            channels?.forEach channelLoop@{ channel ->
                val channelObj = channel as? JsonObject ?: return@channelLoop
                val channelUrls = channelObj["urls"] as? JsonArray ?: return@channelLoop
                channelUrls.forEach { urlElement ->
                    val text = (urlElement as? JsonPrimitive)?.content?.trim()
                    if (!text.isNullOrEmpty()) urls += text
                }
            }
            if (urls.isEmpty()) {
                // 没有列表地址：只有爬虫型才有意义（频道由脚本提供）
                if (type != 0 || !api.isNullOrBlank()) {
                    result += LiveSource(
                        name = name,
                        url = "",
                        ua = ua,
                        playerType = playerType,
                        type = type,
                        api = api,
                        ext = ext,
                    )
                }
                return@forEach
            }
            urls.forEach { raw ->
                // proxy:// 能解出真实地址就用解出来的；解不出来（或本地文件）保留原样，
                // 让直播页把「这条源为什么播不了」讲清楚
                val url = LivePlaylists.resolve(raw) ?: raw.trim()
                if (url.isEmpty()) return@forEach
                result += LiveSource(
                    name = name,
                    url = url,
                    ua = ua,
                    playerType = playerType,
                    type = type,
                    api = api,
                    ext = ext,
                )
            }
        }
        return result.distinctBy { it.url.ifEmpty { it.name + "|" + it.api } }
    }

    /**
     * 取一条 site 能直接用的采集接口：优先 `api`，其次 `url`，最后从 `ext` 里挖。
     *
     * `api` / `url` 只要是能请求的 http 地址就直接收：采集站接口形态五花八门
     * （`api.php/provide/vod`、`/api/maccms`、`/vodjson`、带查询串的都有），
     * 不能只认苹果CMS 的标准路径，否则会把一批正常采集站当成爬虫源丢掉。
     * `ext` 的兜底则要严格：爬虫源的 ext 里常是脚本、配置或多域名列表。
     */
    private fun resolveApi(obj: JsonObject): String? {
        obj.str("api")?.takeIf(::isUsableApi)?.let { return it }
        obj.str("url")?.takeIf(::isUsableApi)?.let { return it }
        obj["ext"]?.let { ext -> extApi(ext)?.takeIf(::looksLikeMacCms)?.let { return it } }
        return null
    }

    /** `ext` 可能是对象、JSON 字符串、数组或纯地址，统一递归找出 http 接口。 */
    private fun extApi(element: JsonElement): String? = when (element) {
        is JsonPrimitive -> {
            if (element is JsonNull) {
                null
            } else {
                val text = element.content.trim()
                when {
                    text.startsWith("http") -> text.takeIf(::isUsableApi)
                    text.startsWith("{") || text.startsWith("[") ->
                        runCatching { json.parseToJsonElement(text) }.getOrNull()?.let(::extApi)

                    else -> null
                }
            }
        }

        is JsonObject ->
            EXT_KEYS.firstNotNullOfOrNull { key -> element.str(key)?.takeIf(::isUsableApi) }
                ?: element.values.firstNotNullOfOrNull(::extApi)

        is JsonArray -> element.firstNotNullOfOrNull(::extApi)
        else -> null
    }

    /** 按 api 形态判断源类型：`.py` → Python，`.js`（含查询串）→ JS，其余按采集站。 */
    private fun sourceTypeOf(api: String): SourceType = when {
        api.contains(".py") -> SourceType.PYTHON
        isJsApi(api) -> SourceType.JS
        else -> SourceType.CMS
    }

    /** TVBox 判定 JS 源的规则：以 `.js` 结尾，或 `.js` 后面跟查询串。 */
    private fun isJsApi(api: String): Boolean {
        val lower = api.lowercase()
        return lower.endsWith(".js") || JS_QUERY.containsMatchIn(lower)
    }

    /** 多仓里指向其它配置的地址。 */
    private fun collectSubscriptionUrls(root: JsonObject): List<String> {
        val result = LinkedHashSet<String>()
        URL_KEYS.forEach { key ->
            (root[key] as? JsonArray)?.forEach { element ->
                val candidate = when (element) {
                    is JsonObject -> element.str("url") ?: element.str("api") ?: element.str("ext")
                    is JsonPrimitive ->
                        if (element is JsonNull) null else element.content.trim().ifBlank { null }

                    else -> null
                }
                if (candidate != null && isHttpUrl(candidate)) result += candidate
            }
        }
        return result.toList()
    }

    /** 能直接当采集接口使用：http 地址，且不是脚本 / 配置 / 多域名列表。 */
    private fun isUsableApi(value: String): Boolean {
        if (!value.startsWith("http://") && !value.startsWith("https://")) return false
        if (value.contains(',') || value.contains(' ')) return false
        return !ASSET_PATTERN.containsMatchIn(value.lowercase())
    }

    private fun isHttpUrl(value: String): Boolean =
        value.startsWith("http://") || value.startsWith("https://")

    /** 苹果CMS 采集接口的常见形态；判断口径与影枢一致：带 api / .php / provide/vod 都算。 */
    private fun looksLikeMacCms(api: String): Boolean {
        val lower = api.lowercase()
        return lower.contains("provide/vod") ||
            lower.contains("api.php") ||
            lower.contains("v1.vod") ||
            lower.contains("ajax/data") ||
            lower.contains("api") ||
            lower.contains(".php")
    }

    /** `ext` 可能是对象、数组或纯字符串，统一转成爬虫 init 需要的字符串。 */
    private fun extText(element: JsonElement?): String? = when (element) {
        null, is JsonNull -> null
        is JsonPrimitive -> element.content.trim().ifEmpty { null }
        else -> element.toString().takeIf { it.isNotBlank() }
    }

    private fun dedupe(result: SubscriptionParseResult): SubscriptionParseResult {
        val seen = mutableSetOf<String>()
        val entries = result.entries.filter { entry ->
            // 爬虫源按「类名 + jar + ext」去重：同一个 csp_Xxx 常被配置复用成多个站点
            // （例如 BiliGuard 同时挂哔哔合集、少儿教育、小学/初中/高中课堂），
            // ext 不同就是不同内容，丢掉任何一个都会比 TVBox 少一批源。
            // 脚本源（Python / JS）按原始地址去重，不能按采集接口补斜杠 / 去查询串。
            val key = when (entry.type) {
                SourceType.JAR ->
                    entry.api.trim() + "|" + entry.jarUrl.orEmpty().trim() + "|" + entry.ext.orEmpty()

                SourceType.PYTHON, SourceType.JS -> entry.api.trim()
                else -> normalizeApiUrl(entry.api)
            }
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

    private companion object {
        val SITE_KEYS = listOf("sites", "tbl_site", "site")
        val SUB_KEYS = listOf("data", "list", "sites", "site")
        val EXT_KEYS = listOf("url", "api", "extend", "siteUrl", "site", "baseUrl", "base_url")
        val URL_KEYS = listOf("urls", "subs", "subscriptions")
        val ASSET_PATTERN = Regex("""\.(?:json|txt|js|mjs|ya?ml)(?:[?#]|$)""")

        /** `.js?xxx` / `.js#xxx` 这类带参数的脚本地址。 */
        val JS_QUERY = Regex("""\.js[?#]""")
    }
}
