package com.verastream.core.model

/**
 * 播放页的屏幕方向策略。
 *
 * 顺序即设置页的显示顺序：默认值是「跟随视频」，所以它排第一。
 */
enum class PlayerOrientation(val label: String) {
    /** 按画面比例决定：横画幅横屏、竖画幅竖屏。默认策略。 */
    FOLLOW_VIDEO("跟随视频"),

    /** 交给系统决定，即跟随系统旋转开关与当前设备方向。 */
    FOLLOW_SYSTEM("跟随系统"),

    /** 跟随重力感应自动旋转，不受系统「自动旋转」开关限制。 */
    AUTO_ROTATE("自动旋转"),
}
