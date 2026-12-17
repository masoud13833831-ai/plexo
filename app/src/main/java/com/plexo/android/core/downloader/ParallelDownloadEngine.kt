package com.plexo.android.core.downloader

import android.content.Context
import android.os.Environment
import com.plexo.android.core.network.DualNetworkController
import com.plexo.android.core.network.NetworkScheduler
import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.ChunkStatus
import com.plexo.android.data.model.DownloadChunk
import com.plexo.android.data.model.DownloadStatus
import com.plexo.android.data.model.DownloadTaskState
import com.plexo.android.data.model.NetworkInterfaceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Multi-network parallel HTTP/HTTPS downloader.
 *
 * In [BalancingMode.AUTO_SPEED] (default — Work-Stealing mode):
 * - Spawns dedicated, independent worker coroutines per active interface (Wi-Fi & Cellular).
 * - Each worker steals the next free PENDING chunk from the Mutex-protected shared queue,
 *   downloads it at 100% of its interface's maximum speed without waiting for the other
 *   interface, and immediately grabs the next free chunk upon completion.
 * - If a chunk fails on one interface, it is returned to PENDING so the surviving interface's
 *   workers immediately pick it up.
 * - When no PENDING chunks remain, idle workers on the faster interface can tail-race
 *   (hedge) slow remaining chunks — first-to-finish wins cleanly.
 *
 * In [BalancingMode.WEIGHTED] / [BalancingMode.ROUND_ROBIN] / single-interface modes:
 * - Workers consult live [NetworkScheduler] using live [activeSettings] on every chunk.
 */
class ParallelDownloadEngine(
    private val context: Context,
    private val networkController: DualNetworkController,
    private val scheduler: NetworkScheduler,
    private val scope: CoroutineScope
) {
    private val _taskState = MutableStateFlow(DownloadTaskState())
    val taskState: StateFlow<DownloadTaskState> = _taskState.asStateFlow()

    @Volatile
    private var activeSettings: AppSettings = AppSettings()

    private val queueMutex = Mutex()
    private var downloadJob: Job? = null
    private var speedTickerJob: Job? = null

    private val isPaused = AtomicBoolean(false)
    private val completedChunks = ConcurrentHashMap.newKeySet<Int>()
    private val activeHedgeChunks = ConcurrentHashMap<Int, Boolean>()

    private val wifiBytes = AtomicLong(0L)
    private val cellBytes = AtomicLong(0L)
    private val intervalBytes = AtomicLong(0L)
    private val wifiActiveWorkers = AtomicInteger(0)
    private val cellActiveWorkers = AtomicInteger(0)

    fun updateSettings(settings: AppSettings) {
        val prev = activeSettings
        activeSettings = settings
        if (prev.balancingMode != settings.balancingMode ||
            prev.wifiWeightPercent != settings.wifiWeightPercent
        ) {
            scheduler.reset()
        }
    }

    fun startOrResume(url: String, settings: AppSettings) {
        updateSettings(settings)
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return

        val current = _taskState.value
        val resuming = current.status == DownloadStatus.PAUSED &&
            current.url == trimmed &&
            current.chunks.isNotEmpty() &&
            !current.outputPath.isNullOrBlank()

        if (downloadJob?.isActive == true) return
        isPaused.set(false)

        downloadJob = scope.launch(Dispatchers.IO) {
            try {
                if (resuming) {
                    runDownload(
                        url = trimmed,
                        targetFile = File(current.outputPath!!),
                        supportsRange = current.supportsRange,
                        totalBytes = current.totalBytes
                    )
                } else {
                    startFreshDownload(trimmed)
                }
            } catch (_: CancellationException) {
                if (isPaused.get()) {
                    _taskState.update {
                        it.copy(
                            status = DownloadStatus.PAUSED,
                            combinedSpeedBytesPerSec = 0L,
                            wifiActiveWorkers = 0,
                            cellularActiveWorkers = 0
                        )
                    }
                } else {
                    _taskState.update {
                        it.copy(
                            status = DownloadStatus.CANCELLED,
                            combinedSpeedBytesPerSec = 0L,
                            wifiActiveWorkers = 0,
                            cellularActiveWorkers = 0
                        )
                    }
                }
            } catch (e: Exception) {
                _taskState.update {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        combinedSpeedBytesPerSec = 0L,
                        wifiActiveWorkers = 0,
                        cellularActiveWorkers = 0,
                        errorMessage = e.message ?: "Download failed"
                    )
                }
            } finally {
                wifiActiveWorkers.set(0)
                cellActiveWorkers.set(0)
                stopSpeedTicker()
            }
        }
    }

    fun pause() {
        if (_taskState.value.status != DownloadStatus.DOWNLOADING) return
        isPaused.set(true)
        downloadJob?.cancel()
    }

    fun cancel() {
        isPaused.set(false)
        downloadJob?.cancel()
        stopSpeedTicker()
        completedChunks.clear()
        activeHedgeChunks.clear()
        wifiActiveWorkers.set(0)
        cellActiveWorkers.set(0)
        _taskState.value = DownloadTaskState(status = DownloadStatus.CANCELLED)
    }

    private suspend fun startFreshDownload(urlString: String) {
        val snapshotSettings = activeSettings
        scheduler.reset()
        completedChunks.clear()
        activeHedgeChunks.clear()
        wifiBytes.set(0L)
        cellBytes.set(0L)
        intervalBytes.set(0L)

        _taskState.value = DownloadTaskState(
            url = urlString,
            status = DownloadStatus.PROBING
        )

        val probe = probeServer(urlString, snapshotSettings)
        val fileName = RangeChunkPlanner.deriveFileName(urlString, probe.contentDisposition)
        val downloadsDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        downloadsDir.mkdirs()
        val outputFile = File(downloadsDir, fileName)

        val chunks = RangeChunkPlanner.planChunks(
            contentLength = probe.contentLength,
            supportsRange = probe.supportsRange,
            preferredChunkSizeBytes = snapshotSettings.chunkSizeKb * 1024L,
            maxParallelStreams = snapshotSettings.parallelStreams
        )

        if (probe.contentLength > 0L) {
            RandomAccessFile(outputFile, "rw").use { raf ->
                raf.setLength(probe.contentLength)
            }
        }

        _taskState.value = DownloadTaskState(
            url = urlString,
            fileName = fileName,
            outputPath = outputFile.absolutePath,
            status = DownloadStatus.DOWNLOADING,
            supportsRange = probe.supportsRange,
            totalBytes = probe.contentLength,
            chunks = chunks
        )

        runDownload(
            url = urlString,
            targetFile = outputFile,
            supportsRange = probe.supportsRange,
            totalBytes = probe.contentLength
        )
    }

    private data class ProbeResult(
        val contentLength: Long,
        val supportsRange: Boolean,
        val contentDisposition: String?
    )

    private fun probeServer(urlString: String, settings: AppSettings): ProbeResult {
        val url = URL(urlString)
        val iface = scheduler.pickInterface(networkController.state.value, settings)
            ?: throw IOException("No active Wi-Fi or Cellular network available")

        val headConn = (networkController.openBoundConnection(iface, url) as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
        }
        try {
            val code = headConn.responseCode
            if (code in 200..299) {
                val acceptRanges = headConn.getHeaderField("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
                val contentLength = headConn.contentLengthLong
                val disposition = headConn.getHeaderField("Content-Disposition")
                if (acceptRanges && contentLength > 0L) {
                    return ProbeResult(contentLength, true, disposition)
                }
            }
        } catch (_: IOException) {
            // Fall through to GET Range: bytes=0-0 probe
        } finally {
            headConn.disconnect()
        }

        val rangeConn = (networkController.openBoundConnection(iface, url) as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=0-0")
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
        }
        return try {
            val code = rangeConn.responseCode
            val disposition = rangeConn.getHeaderField("Content-Disposition")
            when (code) {
                HttpURLConnection.HTTP_PARTIAL -> {
                    val total = RangeChunkPlanner.parseTotalLengthFromContentRange(
                        rangeConn.getHeaderField("Content-Range")
                    )
                    ProbeResult(total, total > 0L, disposition)
                }
                HttpURLConnection.HTTP_OK -> {
                    ProbeResult(rangeConn.contentLengthLong, false, disposition)
                }
                else -> throw IOException("Server responded with HTTP $code")
            }
        } finally {
            rangeConn.disconnect()
        }
    }

    private suspend fun runDownload(
        url: String,
        targetFile: File,
        supportsRange: Boolean,
        totalBytes: Long
    ) {
        _taskState.update { it.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null) }
        startSpeedTicker()

        val workerCount = if (supportsRange) activeSettings.parallelStreams.coerceIn(1, 16) else 1
        val netState = networkController.state.value
        val useDedicatedWorkStealing = supportsRange &&
            activeSettings.balancingMode == BalancingMode.AUTO_SPEED &&
            netState.wifi.isUsable &&
            netState.cellular.isUsable &&
            workerCount >= 2

        val raf = RandomAccessFile(targetFile, "rw")
        val channel: FileChannel = raf.channel

        try {
            coroutineScope {
                val jobs = if (useDedicatedWorkStealing) {
                    // Split worker pool evenly across both interfaces: each interface works independently at 100% max speed
                    val wifiWorkers = max(1, (workerCount + 1) / 2)
                    val cellWorkers = max(1, workerCount / 2)
                    val wJobs = (0 until wifiWorkers).map {
                        async(Dispatchers.IO) {
                            workerLoop(url, channel, supportsRange, pinnedInterface = NetworkInterfaceType.WIFI)
                        }
                    }
                    val cJobs = (0 until cellWorkers).map {
                        async(Dispatchers.IO) {
                            workerLoop(url, channel, supportsRange, pinnedInterface = NetworkInterfaceType.CELLULAR)
                        }
                    }
                    wJobs + cJobs
                } else {
                    (0 until workerCount).map {
                        async(Dispatchers.IO) {
                            workerLoop(url, channel, supportsRange, pinnedInterface = null)
                        }
                    }
                }
                jobs.awaitAll()
            }

            val allDone = _taskState.value.chunks.all {
                it.status == ChunkStatus.COMPLETED || it.status == ChunkStatus.HEDGED_WINNER
            }
            if (allDone) {
                _taskState.update {
                    it.copy(
                        status = DownloadStatus.COMPLETED,
                        downloadedBytes = if (totalBytes > 0L) totalBytes else it.downloadedBytes,
                        combinedSpeedBytesPerSec = 0L,
                        wifiActiveWorkers = 0,
                        cellularActiveWorkers = 0,
                        etaSeconds = 0L
                    )
                }
            } else {
                val firstErr = _taskState.value.chunks.firstOrNull { it.status == ChunkStatus.FAILED }?.lastError
                _taskState.update {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        combinedSpeedBytesPerSec = 0L,
                        wifiActiveWorkers = 0,
                        cellularActiveWorkers = 0,
                        errorMessage = firstErr ?: "Some chunks failed to download"
                    )
                }
            }
        } finally {
            runCatching { channel.close() }
            runCatching { raf.close() }
        }
    }

    private suspend fun workerLoop(
        url: String,
        channel: FileChannel,
        supportsRange: Boolean,
        pinnedInterface: NetworkInterfaceType?
    ) {
        val maxAttemptsPerChunk = 4
        while (scope.isActive && !isPaused.get()) {
            val liveSettings = activeSettings
            val iface = chooseWorkerInterface(pinnedInterface, liveSettings)
            if (iface == null) {
                // If pinned interface went offline, exit gracefully so surviving workers finish remaining PENDING chunks
                if (pinnedInterface != null && !networkController.state.value.let {
                        if (pinnedInterface == NetworkInterfaceType.WIFI) it.wifi.isUsable else it.cellular.isUsable
                    }
                ) {
                    break
                }
                delay(300L)
                continue
            }

            val nextWork = claimNextChunk(enableTailRacing = liveSettings.enableTailRacing) ?: break
            val (chunk, isHedge) = nextWork

            if (completedChunks.contains(chunk.index)) {
                if (isHedge) activeHedgeChunks.remove(chunk.index)
                continue
            }

            updateChunk(chunk.index) {
                it.copy(
                    status = if (completedChunks.contains(chunk.index)) it.status else ChunkStatus.DOWNLOADING,
                    assignedInterface = iface,
                    attempts = it.attempts + 1
                )
            }

            incrementWorkerCount(iface)
            try {
                downloadChunkOverInterface(
                    urlString = url,
                    chunk = chunk,
                    iface = iface,
                    channel = channel,
                    supportsRange = supportsRange,
                    isHedge = isHedge
                )
                if (completedChunks.add(chunk.index)) {
                    updateChunk(chunk.index) {
                        it.copy(
                            status = if (isHedge) ChunkStatus.HEDGED_WINNER else ChunkStatus.COMPLETED,
                            completedByInterface = iface,
                            downloadedBytes = if (it.totalBytes > 0L) it.totalBytes else it.downloadedBytes,
                            lastError = null
                        )
                    }
                }
            } catch (e: CancellationException) {
                // Requeue chunk cleanly if paused so resume restarts it cleanly
                if (!completedChunks.contains(chunk.index) && !isHedge) {
                    requeueChunk(chunk.index, null)
                }
                throw e
            } catch (e: Exception) {
                if (!completedChunks.contains(chunk.index) && !isHedge) {
                    val attemptsNow = _taskState.value.chunks.getOrNull(chunk.index)?.attempts ?: 1
                    if (attemptsNow >= maxAttemptsPerChunk) {
                        updateChunk(chunk.index) {
                            it.copy(status = ChunkStatus.FAILED, lastError = e.message)
                        }
                    } else {
                        // Return chunk back to PENDING so the surviving/other interface steals it immediately!
                        requeueChunk(chunk.index, e.message)
                        delay(200L * attemptsNow)
                    }
                }
            } finally {
                decrementWorkerCount(iface)
                if (isHedge) {
                    activeHedgeChunks.remove(chunk.index)
                }
            }
        }
    }

    private fun chooseWorkerInterface(
        pinnedInterface: NetworkInterfaceType?,
        settings: AppSettings
    ): NetworkInterfaceType? {
        val state = networkController.state.value
        if (pinnedInterface != null && settings.balancingMode == BalancingMode.AUTO_SPEED) {
            val pinnedUsable = if (pinnedInterface == NetworkInterfaceType.WIFI) {
                state.wifi.isUsable
            } else {
                state.cellular.isUsable
            }
            if (pinnedUsable) return pinnedInterface
            // Pinned interface dropped: allow failover to surviving link if autoFailover is enabled
            return if (settings.autoFailover) {
                val other = if (pinnedInterface == NetworkInterfaceType.WIFI) {
                    NetworkInterfaceType.CELLULAR
                } else {
                    NetworkInterfaceType.WIFI
                }
                val otherUsable = if (other == NetworkInterfaceType.WIFI) state.wifi.isUsable else state.cellular.isUsable
                if (otherUsable) other else null
            } else null
        }
        return scheduler.pickInterface(state, settings)
    }

    private suspend fun claimNextChunk(enableTailRacing: Boolean): Pair<DownloadChunk, Boolean>? =
        queueMutex.withLock {
            val currentChunks = _taskState.value.chunks
            val pending = currentChunks.firstOrNull {
                it.status == ChunkStatus.PENDING && !completedChunks.contains(it.index)
            }
            if (pending != null) {
                updateChunk(pending.index) { it.copy(status = ChunkStatus.DOWNLOADING) }
                return@withLock pending to false
            }

            if (enableTailRacing) {
                val hedgeCandidate = RangeChunkPlanner.findHedgingCandidate(currentChunks)
                if (hedgeCandidate != null && activeHedgeChunks.putIfAbsent(hedgeCandidate.index, true) == null) {
                    return@withLock hedgeCandidate to true
                }
            }
            null
        }

    private suspend fun requeueChunk(index: Int, error: String?) =
        queueMutex.withLock {
            if (!completedChunks.contains(index)) {
                updateChunk(index) {
                    it.copy(
                        status = ChunkStatus.PENDING,
                        downloadedBytes = 0L,
                        assignedInterface = null,
                        lastError = error
                    )
                }
            }
        }

    private fun downloadChunkOverInterface(
        urlString: String,
        chunk: DownloadChunk,
        iface: NetworkInterfaceType,
        channel: FileChannel,
        supportsRange: Boolean,
        isHedge: Boolean
    ) {
        val url = URL(urlString)
        val conn = (networkController.openBoundConnection(iface, url) as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            if (supportsRange && chunk.endByte >= chunk.startByte) {
                setRequestProperty("Range", "bytes=${chunk.startByte}-${chunk.endByte}")
            }
        }

        networkController.incrementActiveConnections(iface)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code on ${iface.label} for chunk ${chunk.index}")
            }

            val buffer = ByteArray(32 * 1024)
            var offset = chunk.startByte
            var chunkWritten = 0L

            conn.inputStream.use { input ->
                while (true) {
                    if (isPaused.get()) throw CancellationException("Paused")
                    if (completedChunks.contains(chunk.index)) {
                        return
                    }
                    val read = input.read(buffer)
                    if (read == -1) break

                    channel.write(ByteBuffer.wrap(buffer, 0, read), offset)
                    offset += read
                    chunkWritten += read

                    networkController.recordBytes(iface, read.toLong())
                    intervalBytes.addAndGet(read.toLong())
                    if (iface == NetworkInterfaceType.WIFI) {
                        wifiBytes.addAndGet(read.toLong())
                    } else {
                        cellBytes.addAndGet(read.toLong())
                    }

                    if (!isHedge) {
                        updateChunk(chunk.index) {
                            if (completedChunks.contains(chunk.index)) it
                            else it.copy(downloadedBytes = chunkWritten)
                        }
                    }
                }
            }
        } finally {
            networkController.decrementActiveConnections(iface)
            conn.disconnect()
        }
    }

    private fun incrementWorkerCount(iface: NetworkInterfaceType) {
        val w = if (iface == NetworkInterfaceType.WIFI) wifiActiveWorkers.incrementAndGet() else wifiActiveWorkers.get()
        val c = if (iface == NetworkInterfaceType.CELLULAR) cellActiveWorkers.incrementAndGet() else cellActiveWorkers.get()
        _taskState.update { it.copy(wifiActiveWorkers = w, cellularActiveWorkers = c) }
    }

    private fun decrementWorkerCount(iface: NetworkInterfaceType) {
        val w = if (iface == NetworkInterfaceType.WIFI) wifiActiveWorkers.updateAndGet { max(0, it - 1) } else wifiActiveWorkers.get()
        val c = if (iface == NetworkInterfaceType.CELLULAR) cellActiveWorkers.updateAndGet { max(0, it - 1) } else cellActiveWorkers.get()
        _taskState.update { it.copy(wifiActiveWorkers = w, cellularActiveWorkers = c) }
    }

    private fun updateChunk(index: Int, transform: (DownloadChunk) -> DownloadChunk) {
        _taskState.update { state ->
            val updated = state.chunks.toMutableList()
            if (index in updated.indices) {
                updated[index] = transform(updated[index])
            }
            val totalDownloaded = updated.sumOf { it.downloadedBytes }
            state.copy(
                chunks = updated,
                downloadedBytes = totalDownloaded,
                wifiBytes = wifiBytes.get(),
                cellularBytes = cellBytes.get()
            )
        }
    }

    private fun startSpeedTicker() {
        stopSpeedTicker()
        speedTickerJob = scope.launch(Dispatchers.Default) {
            val tickMs = 500L
            while (isActive) {
                delay(tickMs)
                val bps = (intervalBytes.getAndSet(0L) * 1000L) / tickMs
                _taskState.update { state ->
                    val remaining = max(0L, state.totalBytes - state.downloadedBytes)
                    val eta = if (state.totalBytes > 0L && bps > 0L) remaining / bps else null
                    state.copy(
                        combinedSpeedBytesPerSec = bps,
                        etaSeconds = eta,
                        wifiBytes = wifiBytes.get(),
                        cellularBytes = cellBytes.get(),
                        wifiActiveWorkers = wifiActiveWorkers.get(),
                        cellularActiveWorkers = cellActiveWorkers.get()
                    )
                }
            }
        }
    }

    private fun stopSpeedTicker() {
        speedTickerJob?.cancel()
        speedTickerJob = null
    }
}
