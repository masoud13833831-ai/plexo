package com.plexo.android.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.plexo.android.PlexoApp
import com.plexo.android.core.proxy.ProxyStatus
import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.DownloadTaskState
import com.plexo.android.data.model.DualNetworkState
import com.plexo.android.data.model.NetworkInterfaceType
import com.plexo.android.data.model.ThemeMode
import com.plexo.android.service.PlexoForegroundService
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PlexoViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as PlexoApp

    val networkState: StateFlow<DualNetworkState> = app.networkController.state

    val proxyStatus: StateFlow<ProxyStatus> = app.proxy.status

    val downloadState: StateFlow<DownloadTaskState> = app.downloadEngine.taskState

    val settings: StateFlow<AppSettings> = app.settingsRepository.settingsFlow
        .onEach { updated ->
            app.proxy.updateSettings(updated)
            app.downloadEngine.updateSettings(updated)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AppSettings()
        )

    fun toggleProxyService() {
        if (proxyStatus.value.isRunning) {
            PlexoForegroundService.stop(app)
        } else {
            PlexoForegroundService.start(app)
        }
    }

    fun setInterfaceEnabled(type: NetworkInterfaceType, enabled: Boolean) {
        app.networkController.setInterfaceEnabled(type, enabled)
    }

    fun resetTrafficCounters() {
        app.networkController.resetCounters()
    }

    fun updateBalancingMode(mode: BalancingMode) {
        val next = settings.value.copy(balancingMode = mode)
        app.proxy.updateSettings(next)
        app.downloadEngine.updateSettings(next)
        app.scheduler.reset()
        viewModelScope.launch {
            app.settingsRepository.updateBalancingMode(mode)
        }
    }

    fun updateWifiWeight(weightPercent: Int) {
        val clamped = weightPercent.coerceIn(0, 100)
        // Automatically switch to WEIGHTED mode when user explicitly adjusts the split ratio
        val next = settings.value.copy(
            wifiWeightPercent = clamped,
            balancingMode = BalancingMode.WEIGHTED
        )
        app.proxy.updateSettings(next)
        app.downloadEngine.updateSettings(next)
        app.scheduler.reset()
        viewModelScope.launch {
            app.settingsRepository.updateWifiWeight(clamped)
            app.settingsRepository.updateBalancingMode(BalancingMode.WEIGHTED)
        }
    }

    fun updateProxyPort(port: Int) {
        val clamped = port.coerceIn(1024, 65535)
        val next = settings.value.copy(proxyPort = clamped)
        app.proxy.updateSettings(next)
        viewModelScope.launch {
            app.settingsRepository.updateProxyPort(clamped)
        }
    }

    fun updateParallelStreams(streams: Int) {
        val clamped = streams.coerceIn(1, 16)
        val next = settings.value.copy(parallelStreams = clamped)
        app.downloadEngine.updateSettings(next)
        viewModelScope.launch {
            app.settingsRepository.updateParallelStreams(clamped)
        }
    }

    fun updateChunkSizeKb(chunkSizeKb: Int) {
        val clamped = chunkSizeKb.coerceIn(128, 8192)
        val next = settings.value.copy(chunkSizeKb = clamped)
        app.downloadEngine.updateSettings(next)
        viewModelScope.launch {
            app.settingsRepository.updateChunkSizeKb(clamped)
        }
    }

    fun updateAutoFailover(enabled: Boolean) {
        val next = settings.value.copy(autoFailover = enabled)
        app.proxy.updateSettings(next)
        app.downloadEngine.updateSettings(next)
        viewModelScope.launch {
            app.settingsRepository.updateAutoFailover(enabled)
        }
    }

    fun updateTailRacing(enabled: Boolean) {
        val next = settings.value.copy(enableTailRacing = enabled)
        app.downloadEngine.updateSettings(next)
        viewModelScope.launch {
            app.settingsRepository.updateTailRacing(enabled)
        }
    }

    fun updateThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch {
            app.settingsRepository.updateThemeMode(themeMode)
        }
    }

    fun startOrResumeDownload(url: String) {
        app.downloadEngine.startOrResume(url, settings.value)
    }

    fun pauseDownload() {
        app.downloadEngine.pause()
    }

    fun cancelDownload() {
        app.downloadEngine.cancel()
    }
}
