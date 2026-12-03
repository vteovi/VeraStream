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
import androidx.datastore.preferences.preferencesDataStore
import com.verastream.core.model.AccentPalette
import com.verastream.core.model.DarkMode
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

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

    /** 每个源自己的海报尺寸，按源独立记忆；没设置过返回 null，由调用方回落到默认尺寸。 */
    fun posterSize(sourceId: Long): Flow<String?> = context.settingsDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { it[posterSizeKey(sourceId)] }

    suspend fun setPosterSize(sourceId: Long, value: String) = edit { it[posterSizeKey(sourceId)] = value }

    private fun posterSizeKey(sourceId: Long) = stringPreferencesKey("poster_size_$sourceId")

    /** 每个源的分类页显示模式（Poster / Landscape / Waterfall），按源独立记忆。 */
    fun browseLayout(sourceId: Long): Flow<String?> = context.settingsDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { it[browseLayoutKey(sourceId)] }

    suspend fun setBrowseLayout(sourceId: Long, value: String) = edit { it[browseLayoutKey(sourceId)] = value }

    private fun browseLayoutKey(sourceId: Long) = stringPreferencesKey("browse_layout_$sourceId")

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.settingsDataStore.edit(block)
    }
}
