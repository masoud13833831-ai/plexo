package com.plexo.android.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.plexo.android.PlexoApp
import com.plexo.android.core.proxy.ProxyStatus
import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.BatchAddResult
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class PlexoViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as PlexoApp

    val networkState: StateFlow<DualNetworkState> = app.networkController.state

    val proxyStatus: StateFlow<ProxyStatus> = app.proxy.status

    val downloadState: StateFlow<DownloadTaskState> = app.downloadEngine.taskState

    // Isolated state snapshot for the Single Link tab (never overwritten by Queue items)
    private val _singleLinkState = MutableStateFlow(DownloadTaskState())
    val singleLinkState: StateFlow<DownloadTaskState> = _singleLinkState.asStateFlow()

    private val queueMutex = Mutex()
    private var lastQueuePersistMs = 0L

    private val _queue = MutableStateFlow<List<DownloadQueueItem>>(emptyList())
    val queue: StateFlow<List<DownloadQueueItem>> = _queue.asStateFlow()

    private val _isQueueRunning = MutableStateFlow(false)
    val isQueueRunning: StateFlow<Boolean> = _isQueueRunning.asStateFlow()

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
            val loaded = DownloadQueueOps.recoverInterruptedItems(app.queueRepository.queueFlow.first())
            queueMutex.withLock {
                _queue.value = loaded
                app.queueRepository.saveQueue(loaded)
            }
        }

        // Route live engine snapshots cleanly to Single Link OR Queue item (strictly decoupled)
        viewModelScope.launch {
            app.downloadEngine.taskState.collect { task ->
                if (task.isQueueTask) {
                    val now = System.currentTimeMillis()
                    val isTransition = task.status != DownloadStatus.DOWNLOADING
                    mutateQueue(persist = isTransition || (now - lastQueuePersistMs >= 2000L)) { items ->
                        DownloadQueueOps.syncProgress(items, task)
                    }
                    if (isTransition || (now - lastQueuePersistMs >= 2000L)) {
                        lastQueuePersistMs = now
                    }
                } else if (task.status != DownloadStatus.IDLE) {
                    _singleLinkState.value = task
                }
            }
        }

        // Sequential ADM auto-advance after ParallelDownloadEngine finishes full cleanup
        app.downloadEngine.onDownloadFinished = { terminal ->
            viewModelScope.launch {
                if (terminal.isQueueTask) {
                    mutateQueue(persist = true) { items ->
                        DownloadQueueOps.syncProgress(items, terminal)
                    }
                    val shouldAdvance = DownloadQueueOps.shouldAutoAdvance(
                        terminal = terminal,
                        isQueueRunning = _isQueueRunning.value,
                        autoStartNext = settings.value.autoStartNextInQueue
                    )
                    if (shouldAdvance) {
                        startNextQueuedItemLocked()
                    } else {
                        _isQueueRunning.value = false
                    }
                } else {
                    _singleLinkState.value = terminal
                }
            }
        }
    }

    // --- Single Link operations (strictly isolated from Queue) ---

    fun startOrResumeSingleLink(url: String) {
        val trimmed = url.trim()
        if (!DownloadQueueOps.isValidHttpUrl(trimmed)) return
        // Starting a single-link download pauses queue auto-advance so they never fight
        _isQueueRunning.value = false
        viewModelScope.launch {
            mutateQueue(persist = true) { DownloadQueueOps.markAllActivePaused(it) }
            app.downloadEngine.startOrResume(trimmed, settings.value, queueItemId = null)
        }
    }

    fun pauseSingleLink() {
        val cur = app.downloadEngine.taskState.value
        if (!cur.isQueueTask) {
            app.downloadEngine.pause()
        }
    }

    fun cancelSingleLink() {
        val cur = app.downloadEngine.taskState.value
        if (!cur.isQueueTask) {
            app.downloadEngine.cancel()
            _singleLinkState.value = DownloadTaskState(status = DownloadStatus.CANCELLED)
        }
    }

    // --- ADM-Style Queue Master Controls ---

    fun startQueue() {
        _isQueueRunning.value = true
        viewModelScope.launch {
            val active = app.downloadEngine.taskState.value
            if (active.isQueueTask && (active.status == DownloadStatus.DOWNLOADING || active.status == DownloadStatus.PROBING)) {
                return@launch
            }
            val next = queueMutex.withLock { DownloadQueueOps.nextStartableItem(_queue.value) }
            if (next == null) {
                _isQueueRunning.value = false
                return@launch
            }
            mutateQueue(persist = true) { DownloadQueueOps.markItemStarting(it, next.id) }
            app.downloadEngine.startOrResume(next.url, settings.value, queueItemId = next.id)
        }
    }

    fun pauseQueue() {
        _isQueueRunning.value = false
        val active = app.downloadEngine.taskState.value
        if (active.isQueueTask && (active.status == DownloadStatus.DOWNLOADING || active.status == DownloadStatus.PROBING)) {
            app.downloadEngine.pause()
        }
        viewModelScope.launch {
            mutateQueue(persist = true) { DownloadQueueOps.markAllActivePaused(it) }
        }
    }

    fun stopAll() {
        _isQueueRunning.value = false
        app.downloadEngine.cancel()
        viewModelScope.launch {
            mutateQueue(persist = true) { DownloadQueueOps.markAllActivePaused(it) }
        }
    }

    fun setAutoStartNextInQueue(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.updateAutoStartNextInQueue(enabled)
        }
    }

    // --- Per-Item Queue Operations ---

    fun addUrlsToQueue(rawInput: String, onResult: ((BatchAddResult) -> Unit)? = null) {
        viewModelScope.launch {
            val result = queueMutex.withLock {
                val (updated, stats) = DownloadQueueOps.appendUniqueUrls(
                    existing = _queue.value,
                    rawInput = rawInput,
                    nowMs = System.currentTimeMillis()
                )
                if (stats.addedCount > 0) {
                    _queue.value = updated
                    app.queueRepository.saveQueue(updated)
                }
                stats
            }
            onResult?.invoke(result)
            // Only auto-start if queue runner is already active AND nothing is downloading
            if (result.addedCount > 0 && _isQueueRunning.value && settings.value.autoStartNextInQueue) {
                val active = app.downloadEngine.taskState.value
                if (active.status != DownloadStatus.DOWNLOADING && active.status != DownloadStatus.PROBING) {
                    startNextQueuedItemLocked()
                }
            }
        }
    }

    fun startQueueItem(id: String) {
        viewModelScope.launch {
            val item = queueMutex.withLock { _queue.value.firstOrNull { it.id == id } } ?: return@launch
            _isQueueRunning.value = true
            mutateQueue(persist = true) { DownloadQueueOps.markItemStarting(it, item.id) }
            app.downloadEngine.startOrResume(item.url, settings.value, queueItemId = item.id)
        }
    }

    fun pauseQueueItem(id: String) {
        val active = app.downloadEngine.taskState.value
        if (active.activeQueueItemId == id) {
            _isQueueRunning.value = false
            app.downloadEngine.pause()
        }
        viewModelScope.launch {
            mutateQueue(persist = true) { items ->
                items.map {
                    if (it.id == id && it.status == QueueItemStatus.DOWNLOADING) {
                        it.copy(status = QueueItemStatus.PAUSED, speedBytesPerSec = 0L, etaSeconds = null)
                    } else it
                }
            }
        }
    }

    fun retryQueueItem(id: String) {
        viewModelScope.launch {
            mutateQueue(persist = true) { DownloadQueueOps.markItemForRetry(it, id) }
            val active = app.downloadEngine.taskState.value
            if (_isQueueRunning.value &&
                active.status != DownloadStatus.DOWNLOADING &&
                active.status != DownloadStatus.PROBING
            ) {
                startNextQueuedItemLocked()
            }
        }
    }

    fun removeQueueItem(id: String) {
        val active = app.downloadEngine.taskState.value
        if (active.activeQueueItemId == id &&
            (active.status == DownloadStatus.DOWNLOADING || active.status == DownloadStatus.PROBING)
        ) {
            app.downloadEngine.cancel()
        }
        viewModelScope.launch {
            mutateQueue(persist = true) { DownloadQueueOps.removeItem(it, id) }
        }
    }

    fun moveQueueItemUp(id: String) {
        viewModelScope.launch {
            mutateQueue(persist = true) { DownloadQueueOps.moveUp(it, id) }
        }
    }

    fun moveQueueItemDown(id: String) {
        viewModelScope.launch {
            mutateQueue(persist = true) { DownloadQueueOps.moveDown(it, id) }
        }
    }

    fun clearCompletedQueueItems() {
        viewModelScope.launch {
            mutateQueue(persist = true) { DownloadQueueOps.clearCompleted(it) }
        }
    }

    private suspend fun startNextQueuedItemLocked() {
        val next = queueMutex.withLock {
            val candidate = DownloadQueueOps.nextQueuedItem(_queue.value)
            if (candidate != null) {
                val updated = DownloadQueueOps.markItemStarting(_queue.value, candidate.id)
                _queue.value = updated
                app.queueRepository.saveQueue(updated)
            }
            candidate
        }
        if (next != null) {
            app.downloadEngine.startOrResume(next.url, settings.value, queueItemId = next.id)
        } else {
            _isQueueRunning.value = false
        }
    }

    private suspend fun mutateQueue(
        persist: Boolean,
        transform: (List<DownloadQueueItem>) -> List<DownloadQueueItem>
    ) {
        queueMutex.withLock {
            val updated = transform(_queue.value)
            _queue.value = updated
            if (persist) {
                app.queueRepository.saveQueue(updated)
            }
        }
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
}
