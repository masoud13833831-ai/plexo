package com.plexo.android.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.SpeedUnit
import com.plexo.android.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "plexo_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val BALANCING_MODE = stringPreferencesKey("balancing_mode")
        val SPEED_UNIT = stringPreferencesKey("speed_unit")
        val WIFI_WEIGHT_PERCENT = intPreferencesKey("wifi_weight_percent")
        val PROXY_PORT = intPreferencesKey("proxy_port")
        val PARALLEL_STREAMS = intPreferencesKey("parallel_streams")
        val CHUNK_SIZE_KB = intPreferencesKey("chunk_size_kb")
        val AUTO_FAILOVER = booleanPreferencesKey("auto_failover")
        val ENABLE_TAIL_RACING = booleanPreferencesKey("enable_tail_racing")
        val CELLULAR_DATA_CAP_MB = longPreferencesKey("cellular_data_cap_mb")
        val DOWNLOAD_FOLDER_URI = stringPreferencesKey("download_folder_uri")
        val DOWNLOAD_FOLDER_LABEL = stringPreferencesKey("download_folder_label")
        val AUTO_START_NEXT_IN_QUEUE = booleanPreferencesKey("auto_start_next_in_queue")
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val mode = prefs[Keys.BALANCING_MODE]?.let { runCatching { BalancingMode.valueOf(it) }.getOrNull() }
            ?: BalancingMode.AUTO_SPEED
        val speedUnit = prefs[Keys.SPEED_UNIT]?.let { runCatching { SpeedUnit.valueOf(it) }.getOrNull() }
            ?: SpeedUnit.MB_PER_SEC
        val theme = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.DARK
        AppSettings(
            balancingMode = mode,
            speedUnit = speedUnit,
            wifiWeightPercent = (prefs[Keys.WIFI_WEIGHT_PERCENT] ?: 50).coerceIn(0, 100),
            proxyPort = (prefs[Keys.PROXY_PORT] ?: 10808).coerceIn(1024, 65535),
            parallelStreams = (prefs[Keys.PARALLEL_STREAMS] ?: 6).coerceIn(1, 16),
            chunkSizeKb = (prefs[Keys.CHUNK_SIZE_KB] ?: 1024).coerceIn(128, 8192),
            autoFailover = prefs[Keys.AUTO_FAILOVER] ?: true,
            enableTailRacing = prefs[Keys.ENABLE_TAIL_RACING] ?: true,
            cellularDataCapMb = (prefs[Keys.CELLULAR_DATA_CAP_MB] ?: 0L).coerceAtLeast(0L),
            downloadFolderUri = prefs[Keys.DOWNLOAD_FOLDER_URI] ?: "",
            downloadFolderLabel = prefs[Keys.DOWNLOAD_FOLDER_LABEL]?.ifBlank { "Downloads/Plexo" } ?: "Downloads/Plexo",
            autoStartNextInQueue = prefs[Keys.AUTO_START_NEXT_IN_QUEUE] ?: true,
            themeMode = theme
        )
    }

    suspend fun updateBalancingMode(mode: BalancingMode) {
        context.dataStore.edit { it[Keys.BALANCING_MODE] = mode.name }
    }

    suspend fun updateSpeedUnit(unit: SpeedUnit) {
        context.dataStore.edit { it[Keys.SPEED_UNIT] = unit.name }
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

    suspend fun updateCellularDataCapMb(capMb: Long) {
        context.dataStore.edit { it[Keys.CELLULAR_DATA_CAP_MB] = capMb.coerceAtLeast(0L) }
    }

    suspend fun updateDownloadFolder(uri: String, label: String) {
        context.dataStore.edit {
            it[Keys.DOWNLOAD_FOLDER_URI] = uri
            it[Keys.DOWNLOAD_FOLDER_LABEL] = label.ifBlank { "Downloads/Plexo" }
        }
    }

    suspend fun resetDownloadFolder() {
        updateDownloadFolder("", "Downloads/Plexo")
    }

    suspend fun updateAutoStartNextInQueue(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_START_NEXT_IN_QUEUE] = enabled }
    }

    suspend fun updateThemeMode(themeMode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = themeMode.name }
    }
}
