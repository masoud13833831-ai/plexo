package com.plexo.android.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "plexo_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val BALANCING_MODE = stringPreferencesKey("balancing_mode")
        val WIFI_WEIGHT_PERCENT = intPreferencesKey("wifi_weight_percent")
        val PROXY_PORT = intPreferencesKey("proxy_port")
        val PARALLEL_STREAMS = intPreferencesKey("parallel_streams")
        val CHUNK_SIZE_KB = intPreferencesKey("chunk_size_kb")
        val AUTO_FAILOVER = booleanPreferencesKey("auto_failover")
        val ENABLE_TAIL_RACING = booleanPreferencesKey("enable_tail_racing")
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val mode = prefs[Keys.BALANCING_MODE]?.let { runCatching { BalancingMode.valueOf(it) }.getOrNull() }
            ?: BalancingMode.AUTO_SPEED
        val theme = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.DARK
        AppSettings(
            balancingMode = mode,
            wifiWeightPercent = (prefs[Keys.WIFI_WEIGHT_PERCENT] ?: 50).coerceIn(0, 100),
            proxyPort = (prefs[Keys.PROXY_PORT] ?: 10808).coerceIn(1024, 65535),
            parallelStreams = (prefs[Keys.PARALLEL_STREAMS] ?: 6).coerceIn(1, 16),
            chunkSizeKb = (prefs[Keys.CHUNK_SIZE_KB] ?: 1024).coerceIn(128, 8192),
            autoFailover = prefs[Keys.AUTO_FAILOVER] ?: true,
            enableTailRacing = prefs[Keys.ENABLE_TAIL_RACING] ?: true,
            themeMode = theme
        )
    }

    suspend fun updateBalancingMode(mode: BalancingMode) {
        context.dataStore.edit { it[Keys.BALANCING_MODE] = mode.name }
    }

    suspend fun updateWifiWeight(weightPercent: Int) {
        context.dataStore.edit { it[Keys.WIFI_WEIGHT_PERCENT] = weightPercent.coerceIn(0, 100) }
    }

    suspend fun updateProxyPort(port: Int) {
        context.dataStore.edit { it[Keys.PROXY_PORT] = port.coerceIn(1024, 65535) }
    }

    suspend fun updateParallelStreams(streams: Int) {
        context.dataStore.edit { it[Keys.PARALLEL_STREAMS] = streams.coerceIn(1, 16) }
    }

    suspend fun updateChunkSizeKb(chunkSizeKb: Int) {
        context.dataStore.edit { it[Keys.CHUNK_SIZE_KB] = chunkSizeKb.coerceIn(128, 8192) }
    }

    suspend fun updateAutoFailover(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_FAILOVER] = enabled }
    }

    suspend fun updateTailRacing(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ENABLE_TAIL_RACING] = enabled }
    }

    suspend fun updateThemeMode(themeMode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = themeMode.name }
    }
}
