package com.plexo.android.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.plexo.android.PlexoApp
import com.plexo.android.core.proxy.ProxyStatus
import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.DownloadQueueItem
import com.plexo.android.data.model.DownloadStatus
import com.plexo.android.data.model.DownloadTaskState
import com.plexo.android.data.model.DualNetworkState
import com.plexo.android.data.model.NetworkInterfaceType
import com.plexo.android.data.model.QueueItemStatus
import com.plexo.android.data.model.SpeedUnit
import com.plexo.android.data.model.ThemeMode
import com.plexo.android.data.preferences.DownloadQueueOps
import com.plexo.android.service.PlexoForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PlexoViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as PlexoApp

    val networkState: StateFlow<DualNetworkState> = app.networkController.state

    val proxyStatus: StateFlow<ProxyStatus> = app.proxy.status

    val downloadState: StateFlow<DownloadTaskState> = app.downloadEngine.taskState

    private val _queue = MutableStateFlow<List<DownloadQueueItem>>(emptyList())
    val queue: StateFlow<List<DownloadQueueItem>> = _queue.asStateFlow()

    val settings: StateFlow<AppSettings> = app.settingsRepository.settingsFlow
        .onEach { updated ->
            app.proxy.updateSettings(updated)
            app.downloadEngine.updateSettings(updated)
            app.networkController.updateCellularDataCapMb(updated.cellularDataCapMb)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AppSettings()
        )

    init {
        viewModelScope.launch {
            _queue.value = app.queueRepository.queueFlow.first()
        }

        // Sync live download progress onto the active queue item
        viewModelScope.launch {
            app.downloadEngine.taskState.collect { task ->
                val itemId = task.activeQueueItemId ?: return@collect
                if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.PAUSED) {
                    mutateQueue { items ->
                        items.map { item ->
                            if (item.id == itemId) {
                                item.copy(
                                    fileName = task.fileName.ifBlank { item.fileName },
                                    outputPath = task.outputPath ?: item.outputPath,
                                    totalBytes = if (task.totalBytes > 0L) task.totalBytes else item.totalBytes,
                                    downloadedBytes = task.downloadedBytes,
                                    status = if (task.status == DownloadStatus.PAUSED) {
                                        QueueItemStatus.PAUSED
                                    } else {
                                        QueueItemStatus.DOWNLOADING
                                    }
                                )
                            } else item
                        }
                    }
                }
            }
        }

        // Auto-advance to the next QUEUED item when the active download completes or fails
        app.downloadEngine.onDownloadFinished = { terminal ->
            viewModelScope.launch {
                val itemId = terminal.activeQueueItemId
                if (itemId != null) {
                    val newStatus = if (terminal.status == DownloadStatus.COMPLETED) {
                        QueueItemStatus.COMPLETED
                    } else {
                        QueueItemStatus.FAILED
                    }
                    mutateQueue { items ->
                        items.map { item ->
                            if (item.id == itemId) {
                                item.copy(
                                    fileName = terminal.fileName.ifBlank { item.fileName },
                                    outputPath = terminal.outputPath ?: item.outputPath,
                                    totalBytes = if (terminal.totalBytes > 0L) terminal.totalBytes else item.totalBytes,
                                    downloadedBytes = terminal.downloadedBytes,
                                    status = newStatus,
                                    errorMessage = terminal.errorMessage
                                )
                            } else item
                        }
                    }
                }
                startNextQueuedIfIdle()
            }
        }
    }

    // --- Queue operations ---

    fun addUrlsToQueue(rawInput: String): Int {
        val urls = DownloadQueueOps.parseBatchUrls(rawInput)
        if (urls.isEmpty()) return 0
        val newItems = DownloadQueueOps.createItemsFromUrls(urls, System.currentTimeMillis())
        viewModelScope.launch {
            mutateQueue { it + newItems }
            startNextQueuedIfIdle()
        }
        return newItems.size
    }

    fun startQueueItem(id: String) {
        val item = _queue.value.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            mutateQueue { items ->
                items.map {
                    when {
                        it.id == id -> it.copy(status = QueueItemStatus.DOWNLOADING, errorMessage = null)
                        it.status == QueueItemStatus.DOWNLOADING -> it.copy(status = QueueItemStatus.PAUSED)
                        else -> it
                    }
                }
            }
            app.downloadEngine.startOrResume(item.url, settings.value, queueItemId = item.id)
        }
    }

    fun retryQueueItem(id: String) {
        viewModelScope.launch {
            mutateQueue { items ->
                items.map {
                    if (it.id == id) it.copy(status = QueueItemStatus.QUEUED, errorMessage = null)
                    else it
                }
            }
            startNextQueuedIfIdle()
        }
    }

    fun removeQueueItem(id: String) {
        if (downloadState.value.activeQueueItemId == id &&
            downloadState.value.status == DownloadStatus.DOWNLOADING
        ) {
            app.downloadEngine.cancel()
        }
        viewModelScope.launch {
            mutateQueue { items -> items.filterNot { it.id == id } }
        }
    }

    fun moveQueueItemUp(id: String) {
        viewModelScope.launch {
            mutateQueue { DownloadQueueOps.moveUp(it, id) }
        }
    }

    fun moveQueueItemDown(id: String) {
        viewModelScope.launch {
            mutateQueue { DownloadQueueOps.moveDown(it, id) }
        }
    }

    fun clearCompletedQueueItems() {
        viewModelScope.launch {
            mutateQueue { DownloadQueueOps.clearCompleted(it) }
        }
    }

    private suspend fun startNextQueuedIfIdle() {
        val active = downloadState.value.status
        if (active == DownloadStatus.DOWNLOADING || active == DownloadStatus.PROBING) return
        val next = DownloadQueueOps.nextQueuedItem(_queue.value) ?: return
        mutateQueue { items ->
            items.map {
                if (it.id == next.id) it.copy(status = QueueItemStatus.DOWNLOADING, errorMessage = null)
                else it
            }
        }
        app.downloadEngine.startOrResume(next.url, settings.value, queueItemId = next.id)
    }

    private suspend fun mutateQueue(transform: (List<DownloadQueueItem>) -> List<DownloadQueueItem>) {
        val updated = transform(_queue.value)
        _queue.value = updated
        app.queueRepository.saveQueue(updated)
    }

    // --- Proxy / Network / Settings ---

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

    fun getSessionStatsExport(): String =
        app.networkController.formatSessionStatsExport(settings.value.speedUnit)

    fun updateBalancingMode(mode: BalancingMode) {
        val next = settings.value.copy(balancingMode = mode)
        app.proxy.updateSettings(next)
        app.downloadEngine.updateSettings(next)
        app.scheduler.reset()
        viewModelScope.launch {
            app.settingsRepository.updateBalancingMode(mode)
        }
    }

    fun setAutoMaxSpeedEnabled(enabled: Boolean) {
        val mode = if (enabled) BalancingMode.AUTO_SPEED else BalancingMode.WEIGHTED
        updateBalancingMode(mode)
    }

    fun updateSpeedUnit(unit: SpeedUnit) {
        viewModelScope.launch {
            app.settingsRepository.updateSpeedUnit(unit)
        }
    }

    fun toggleSpeedUnit() {
        val next = if (settings.value.speedUnit == SpeedUnit.MB_PER_SEC) SpeedUnit.MBPS else SpeedUnit.MB_PER_SEC
        updateSpeedUnit(next)
    }

    fun updateCellularDataCapMb(capMb: Long) {
        app.networkController.updateCellularDataCapMb(capMb)
        viewModelScope.launch {
            app.settingsRepository.updateCellularDataCapMb(capMb)
        }
    }

    fun updateDownloadFolder(uri: String, label: String) {
        val next = settings.value.copy(downloadFolderUri = uri, downloadFolderLabel = label)
        app.downloadEngine.updateSettings(next)
        viewModelScope.launch {
            app.settingsRepository.updateDownloadFolder(uri, label)
        }
    }

    fun resetDownloadFolder() {
        val next = settings.value.copy(
            downloadFolderUri = "",
            downloadFolderLabel = "Downloads/Plexo"
        )
        app.downloadEngine.updateSettings(next)
        viewModelScope.launch {
            app.settingsRepository.resetDownloadFolder()
        }
    }

    fun updateWifiWeight(weightPercent: Int) {
        val clamped = weightPercent.coerceIn(0, 100)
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
        val activeId = downloadState.value.activeQueueItemId
        app.downloadEngine.startOrResume(url, settings.value, queueItemId = activeId)
    }

    fun pauseDownload() {
        app.downloadEngine.pause()
    }

    fun cancelDownload() {
        app.downloadEngine.cancel()
    }
}
