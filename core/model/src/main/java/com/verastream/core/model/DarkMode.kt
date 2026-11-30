package com.verastream.core.model

/** 深色模式，可设置浅色/深色/跟随系统，默认跟随系统。 */
enum class DarkMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}
