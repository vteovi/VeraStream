package com.verastream.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode
import com.verastream.core.model.PlayerOrientation
import com.verastream.core.model.SeekSensitivity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** 一项原始设置：类型用于还原 DataStore 的值类型，值统一转成字符串传输。 */
data class RawPreference(val type: String, val value: String)

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val accent = stringPreferencesKey("accent_palette")
        val darkMode = stringPreferencesKey("dark_mode")
        val userAgent = stringPreferencesKey("user_agent")
        val referer = stringPreferencesKey("referer")
        val connectTimeout = longPreferencesKey("connect_timeout_ms")
        val readTimeout = longPreferencesKey("read_timeout_ms")
        val defaultSpeed = floatPreferencesKey("default_speed")
        val autoPlayNext = booleanPreferencesKey("auto_play_next")
        val maxSearchSources = intPreferencesKey("max_search_sources")
        val externalPlayer = stringPreferencesKey("external_player_package")
        val useExternalPlayer = booleanPreferencesKey("use_external_player")
        val defaultPosterSize = stringPreferencesKey("default_poster_size")
        /** 首页显示模式：AGGREGATE（聚合）/ SINGLE（单源）。 */
        val homeMode = stringPreferencesKey("home_mode")
        /** 单源首页选中的源 id。 */
        val singleHomeSourceId = longPreferencesKey("home_single_source_id")
        /** 播放时的屏幕方向策略。 */
        val playerOrientation = stringPreferencesKey("player_orientation")
        /** 外部播放时是否先后台嗅探出爬虫源的真实流地址。 */
        val externalSniff = booleanPreferencesKey("external_sniff")
        /** 聚合搜索页的展示方式。 */
        val searchLayout = stringPreferencesKey("search_layout")
        /** 播放页左右滑动调进度的灵敏度。 */
        val seekSensitivity = stringPreferencesKey("seek_sensitivity")
        /** 播放画面右上角是否显示播放信息（已播时间/电量/系统时间）。 */
        val showPlaybackInfo = booleanPreferencesKey("show_playback_info")
        /** 播放时控制栏是否自动隐藏。 */
        val autoHideControls = booleanPreferencesKey("auto_hide_controls")
        /** 旧版本的全局海报尺寸，升级后作为默认海报尺寸的初值。 */
        val legacyPosterSize = stringPreferencesKey("poster_size")
    }

    val flow: Flow<AppSettings> = context.settingsDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs ->
            val defaults = AppSettings()
            AppSettings(
                accent = prefs[Keys.accent]
                    ?.let { name -> AccentPalette.entries.firstOrNull { it.name == name } }
                    ?: defaults.accent,
                darkMode = prefs[Keys.darkMode]
                    ?.let { name -> DarkMode.entries.firstOrNull { it.name == name } }
                    ?: defaults.darkMode,
                userAgent = prefs[Keys.userAgent] ?: defaults.userAgent,
                referer = prefs[Keys.referer] ?: defaults.referer,
                connectTimeoutMs = prefs[Keys.connectTimeout] ?: defaults.connectTimeoutMs,
                readTimeoutMs = prefs[Keys.readTimeout] ?: defaults.readTimeoutMs,
                defaultSpeed = prefs[Keys.defaultSpeed] ?: defaults.defaultSpeed,
                autoPlayNext = prefs[Keys.autoPlayNext] ?: defaults.autoPlayNext,
                maxSearchSources = prefs[Keys.maxSearchSources] ?: defaults.maxSearchSources,
                externalPlayerPackage = prefs[Keys.externalPlayer] ?: defaults.externalPlayerPackage,
                useExternalPlayer = prefs[Keys.useExternalPlayer] ?: defaults.useExternalPlayer,
                defaultPosterSize = prefs[Keys.defaultPosterSize]
                    ?: prefs[Keys.legacyPosterSize]
                    ?: defaults.defaultPosterSize,
                homeMode = prefs[Keys.homeMode] ?: defaults.homeMode,
                singleHomeSourceId = prefs[Keys.singleHomeSourceId] ?: defaults.singleHomeSourceId,
                playerOrientation = prefs[Keys.playerOrientation]
                    ?.let { name -> PlayerOrientation.entries.firstOrNull { it.name == name } }
                    ?: defaults.playerOrientation,
                externalSniff = prefs[Keys.externalSniff] ?: defaults.externalSniff,
                seekSensitivity = prefs[Keys.seekSensitivity]
                    ?.let { name -> SeekSensitivity.entries.firstOrNull { it.name == name } }
                    ?: defaults.seekSensitivity,
                showPlaybackInfo = prefs[Keys.showPlaybackInfo] ?: defaults.showPlaybackInfo,
                autoHideControls = prefs[Keys.autoHideControls] ?: defaults.autoHideControls,
            )
        }

    suspend fun current(): AppSettings = flow.first()

    suspend fun setAccent(value: AccentPalette) = edit { it[Keys.accent] = value.name }

    suspend fun setDarkMode(value: DarkMode) = edit { it[Keys.darkMode] = value.name }

    suspend fun setUserAgent(value: String) = edit { it[Keys.userAgent] = value.trim() }

    suspend fun setReferer(value: String) = edit { it[Keys.referer] = value.trim() }

    suspend fun setTimeouts(connectMs: Long, readMs: Long) = edit {
        it[Keys.connectTimeout] = connectMs.coerceIn(3_000L, 60_000L)
        it[Keys.readTimeout] = readMs.coerceIn(3_000L, 60_000L)
    }

    suspend fun setDefaultSpeed(value: Float) = edit { it[Keys.defaultSpeed] = value }

    suspend fun setAutoPlayNext(value: Boolean) = edit { it[Keys.autoPlayNext] = value }

    suspend fun setMaxSearchSources(value: Int) = edit { it[Keys.maxSearchSources] = value.coerceIn(1, 200) }

    /** 设置默认外部播放器，空字符串表示系统默认（每次询问）。 */
    suspend fun setExternalPlayer(packageName: String) = edit { it[Keys.externalPlayer] = packageName.trim() }

    /** 记住详情页的内/外部播放开关，下次进入详情页沿用。 */
    suspend fun setUseExternalPlayer(value: Boolean) = edit { it[Keys.useExternalPlayer] = value }

    /** 默认海报尺寸：站点没有单独设置过尺寸时用它。 */
    suspend fun setDefaultPosterSize(value: String) = edit { it[Keys.defaultPosterSize] = value }

    /** 首页显示模式：聚合（多源各一行）/ 单源（只显示一个源）。 */
    suspend fun setHomeMode(value: String) = edit { it[Keys.homeMode] = value }

    /** 记住单源首页当前选中的源。 */
    suspend fun setSingleHomeSourceId(sourceId: Long) = edit { it[Keys.singleHomeSourceId] = sourceId }

    /** 播放时的屏幕方向策略。 */
    suspend fun setPlayerOrientation(value: PlayerOrientation) = edit { it[Keys.playerOrientation] = value.name }

    /** 外部播放时是否后台嗅探爬虫源的真实流地址：关闭则直接把手头的地址交给外部播放器。 */
    suspend fun setExternalSniff(value: Boolean) = edit { it[Keys.externalSniff] = value }

    /** 播放页左右滑动调进度的灵敏度。 */
    suspend fun setSeekSensitivity(value: SeekSensitivity) = edit { it[Keys.seekSensitivity] = value.name }

    /** 播放画面右上角是否显示播放信息。 */
    suspend fun setShowPlaybackInfo(value: Boolean) = edit { it[Keys.showPlaybackInfo] = value }

    /** 播放时控制栏是否自动隐藏。 */
    suspend fun setAutoHideControls(value: Boolean) = edit { it[Keys.autoHideControls] = value }

    /** 每个源自己的海报尺寸，按源独立记忆；没设置过返回 null，由调用方回落到默认尺寸。 */
    fun posterSize(sourceId: Long): Flow<String?> = context.settingsDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { it[posterSizeKey(sourceId)] }

    suspend fun setPosterSize(sourceId: Long, value: String) = edit { it[posterSizeKey(sourceId)] = value }

    private fun posterSizeKey(sourceId: Long) = stringPreferencesKey("$KEY_POSTER_SIZE$sourceId")

    /** 每个源的分类页显示模式（Poster / Landscape / Waterfall），按源独立记忆。 */
    fun browseLayout(sourceId: Long): Flow<String?> = context.settingsDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { it[browseLayoutKey(sourceId)] }

    suspend fun setBrowseLayout(sourceId: Long, value: String) = edit { it[browseLayoutKey(sourceId)] = value }

    private fun browseLayoutKey(sourceId: Long) = stringPreferencesKey("$KEY_BROWSE_LAYOUT$sourceId")

    /** 聚合搜索页的展示方式：分组横排（List）/ 竖向海报 / 横向海报 / 瀑布流。 */
    fun searchLayout(): Flow<String?> = context.settingsDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { it[Keys.searchLayout] }

    suspend fun setSearchLayout(value: String) = edit { it[Keys.searchLayout] = value }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.settingsDataStore.edit(block)
    }

    /**
     * 导出全部原始设置，供设备同步使用。
     * 按源存储的键（海报尺寸、显示模式）原样带出，源 id 由调用方按接口地址重新映射。
     */
    suspend fun snapshot(): Map<String, RawPreference> = withContext(Dispatchers.IO) {
        context.settingsDataStore.data.first().asMap().mapNotNull { (key, value) ->
            when (value) {
                is Boolean -> key.name to RawPreference("boolean", value.toString())
                is Int -> key.name to RawPreference("int", value.toString())
                is Long -> key.name to RawPreference("long", value.toString())
                is Float -> key.name to RawPreference("float", value.toString())
                is String -> key.name to RawPreference("string", value)
                // 字符串集合用不可见字符拼起来，避免值里本身带逗号
                is Set<*> -> key.name to RawPreference(
                    "stringSet",
                    value.filterIsInstance<String>().sorted().joinToString(SEPARATOR),
                )

                else -> null
            }
        }.toMap()
    }

    /** 把同步过来的设置写回本机，键不存在时新建、已存在时覆盖，不清理其它设置。 */
    suspend fun applySnapshot(entries: Map<String, RawPreference>) = edit { prefs ->
        entries.forEach { (name, raw) ->
            when (raw.type) {
                "boolean" -> raw.value.toBooleanStrictOrNull()
                    ?.let { prefs[booleanPreferencesKey(name)] = it }

                "int" -> raw.value.toIntOrNull()?.let { prefs[intPreferencesKey(name)] = it }
                "long" -> raw.value.toLongOrNull()?.let { prefs[longPreferencesKey(name)] = it }
                "float" -> raw.value.toFloatOrNull()?.let { prefs[floatPreferencesKey(name)] = it }
                "string" -> prefs[stringPreferencesKey(name)] = raw.value
                "stringSet" -> {
                    val set = raw.value.split(SEPARATOR).filter { it.isNotEmpty() }.toSet()
                    prefs[stringSetPreferencesKey(name)] = set
                }
            }
        }
    }

    companion object {
        /** 按源存储的设置项前缀：同步到另一台设备时，需要把键里的源 id 换成对方的 id。 */
        const val KEY_POSTER_SIZE = "poster_size_"
        const val KEY_BROWSE_LAYOUT = "browse_layout_"

        private const val SEPARATOR = "\u0001"

        private val perSourceKeyPrefixes = listOf(KEY_POSTER_SIZE, KEY_BROWSE_LAYOUT)

        /** 若该设置键是按源存的，返回它的前缀；不是则返回 null。 */
        fun perSourcePrefix(key: String): String? =
            perSourceKeyPrefixes.firstOrNull { key.startsWith(it) }
    }
}
