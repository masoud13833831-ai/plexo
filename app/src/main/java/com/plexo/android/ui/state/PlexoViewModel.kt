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
        viewModelScope.launch {
            app.settingsRepository.updateBalancingMode(mode)
            app.scheduler.reset()
        }
    }

    fun updateWifiWeight(weightPercent: Int) {
        viewModelScope.launch {
            app.settingsRepository.updateWifiWeight(weightPercent)
        }
    }

    fun updateProxyPort(port: Int) {
        viewModelScope.launch {
            app.settingsRepository.updateProxyPort(port)
        }
    }

    fun updateParallelStreams(streams: Int) {
        viewModelScope.launch {
            app.settingsRepository.updateParallelStreams(streams)
        }
    }

    fun updateChunkSizeKb(chunkSizeKb: Int) {
        viewModelScope.launch {
            app.settingsRepository.updateChunkSizeKb(chunkSizeKb)
        }
    }

    fun updateAutoFailover(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.updateAutoFailover(enabled)
        }
    }

    fun updateTailRacing(enabled: Boolean) {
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
