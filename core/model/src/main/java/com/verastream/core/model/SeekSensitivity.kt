package com.verastream.core.model

/**
 * 播放页左右滑动调节进度的灵敏度。
 *
 * [spanMs] 是从屏幕一侧滑到另一侧（滑满一屏宽度）对应的快进/快退时长。
 * 顺序即设置页的显示顺序，默认值「标准」（一屏 1 分半）排第一。
 */
enum class SeekSensitivity(val label: String, val spanMs: Float, val hint: String) {
    /** 默认：滑满一屏 90 秒，跟 TVBox 的老手感接近。 */
    STANDARD("标准", 90_000f, "滑满一屏 1 分半"),

    /** 想快点跳的时候用。 */
    QUICK("快", 300_000f, "滑满一屏 5 分钟"),

    FASTER("更快", 900_000f, "滑满一屏 15 分钟"),

    /** 长片子拖时间轴用，一屏半小时。 */
    FASTEST("极快", 1_800_000f, "滑满一屏 30 分钟"),

    /** 最猛档：滑满一屏一小时，短距离滑动就能跨很大一段。 */
    EXTREME("超快", 3_600_000f, "滑满一屏 60 分钟"),
}
