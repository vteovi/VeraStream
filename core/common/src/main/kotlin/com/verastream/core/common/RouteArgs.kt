package com.verastream.core.common

/**
 * 导航参数编解码。
 *
 * 爬虫源给的影片 id 往往是拼接出来的复合串（有的直接把播放页、海报地址拼进去），
 * 里面带 `/`、`?`、`#`，直接拼进 route 会让 NavController 匹配不到目的地并直接抛异常退出。
 * 这里统一转成只含 `0-9a-f` 的十六进制串，再带上 `x` 前缀，读的时候能明确区分新旧值。
 */
fun encodeRouteArg(value: String): String = buildString(value.length * 3 + 1) {
    append(PREFIX)
    value.toByteArray(Charsets.UTF_8).forEach { byte ->
        val code = byte.toInt() and 0xFF
        append(HEX[code shr 4])
        append(HEX[code and 0x0F])
    }
}

fun decodeRouteArg(value: String): String {
    if (!value.startsWith(PREFIX)) return value
    val hex = value.substring(PREFIX.length)
    if (hex.isEmpty() || hex.length % 2 != 0) return value
    val bytes = ByteArray(hex.length / 2)
    for (index in bytes.indices) {
        val high = hex[index * 2].digitToIntOrNull(16) ?: return value
        val low = hex[index * 2 + 1].digitToIntOrNull(16) ?: return value
        bytes[index] = ((high shl 4) or low).toByte()
    }
    return runCatching { String(bytes, Charsets.UTF_8) }.getOrDefault(value)
}

private const val PREFIX = "x"
private const val HEX = "0123456789abcdef"
