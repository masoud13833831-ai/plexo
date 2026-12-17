package com.plexo.android.core.downloader

import android.content.Context
import android.os.Environment
import com.plexo.android.core.network.DualNetworkController
import com.plexo.android.core.network.NetworkScheduler
import com.plexo.android.data.model.AppSettings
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
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Multi-network parallel HTTP/HTTPS downloader.
 *
 * Pulls chunks from a shared queue across Wi-Fi and Cellular sockets bound directly
 * to their Android Network handles via DualNetworkController.openBoundConnection(...).
 *
 * Features ported from Plexo:
 * - Dynamic shared chunk queue (faster interface naturally pulls more chunks)
 * - Graceful single-stream fallback when Range requests aren't supported
 * - Automatic retry on the alternate interface if a chunk fails or a link drops
 * - Tail-racing (hedging) slow chunks on idle workers near completion
 * - Pause / Resume (preserving already-completed chunks) and Cancel
 */
class ParallelDownloadEngine(
    private val context: Context,
    private val networkController: DualNetworkController,
    private val scheduler: NetworkScheduler,
    private val scope: CoroutineScope
) {
    private val _taskState = MutableStateFlow(DownloadTaskState())
    val taskState: StateFlow<DownloadTaskState> = _taskState.asStateFlow()

    private var downloadJob: Job? = null
    private var speedTickerJob: Job? = null

    private val isPaused = AtomicBoolean(false)
    private val completedChunks = ConcurrentHashMap.newKeySet<Int>()
    private val activeHedgeChunks = ConcurrentHashMap<Int, Boolean>()

    private val wifiBytes = AtomicLong(0L)
    private val cellBytes = AtomicLong(0L)
    private val intervalBytes = AtomicLong(0L)

    fun startOrResume(url: String, settings: AppSettings) {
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
                        initialChunks = current.chunks,
                        supportsRange = current.supportsRange,
                        totalBytes = current.totalBytes,
                        settings = settings
                    )
                } else {
                    startFreshDownload(trimmed, settings)
                }
            } catch (_: CancellationException) {
                if (isPaused.get()) {
                    _taskState.update { it.copy(status = DownloadStatus.PAUSED, combinedSpeedBytesPerSec = 0L) }
                } else {
                    _taskState.update { it.copy(status = DownloadStatus.CANCELLED, combinedSpeedBytesPerSec = 0L) }
                }
            } catch (e: Exception) {
                _taskState.update {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        combinedSpeedBytesPerSec = 0L,
                        errorMessage = e.message ?: "Download failed"
                    )
                }
            } finally {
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
        _taskState.value = DownloadTaskState(status = DownloadStatus.CANCELLED)
    }

    private suspend fun startFreshDownload(urlString: String, settings: AppSettings) {
        completedChunks.clear()
        activeHedgeChunks.clear()
        wifiBytes.set(0L)
        cellBytes.set(0L)
        intervalBytes.set(0L)

        _taskState.value = DownloadTaskState(
            url = urlString,
            status = DownloadStatus.PROBING
        )

        val probe = probeServer(urlString, settings)
        val fileName = RangeChunkPlanner.deriveFileName(urlString, probe.contentDisposition)
        val downloadsDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        downloadsDir.mkdirs()
        val outputFile = File(downloadsDir, fileName)

        val chunks = RangeChunkPlanner.planChunks(
            contentLength = probe.contentLength,
            supportsRange = probe.supportsRange,
            preferredChunkSizeBytes = settings.chunkSizeKb * 1024L,
            maxParallelStreams = settings.parallelStreams
        )

        // Pre-allocate file size when known for clean positional FileChannel writes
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
            initialChunks = chunks,
            supportsRange = probe.supportsRange,
            totalBytes = probe.contentLength,
            settings = settings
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

        // Try HEAD first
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

        // Fallback: GET with Range: bytes=0-0 (handles servers that reject HEAD)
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
        initialChunks: List<DownloadChunk>,
        supportsRange: Boolean,
        totalBytes: Long,
        settings: AppSettings
    ) {
        _taskState.update { it.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null) }
        startSpeedTicker()

        val workerCount = if (supportsRange) settings.parallelStreams.coerceIn(1, 16) else 1
        val raf = RandomAccessFile(targetFile, "rw")
        val channel: FileChannel = raf.channel

        try {
            coroutineScope {
                val jobs = (0 until workerCount).map {
                    async(Dispatchers.IO) {
                        workerLoop(url, channel, supportsRange, settings)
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
                        etaSeconds = 0L
                    )
                }
            } else {
                val firstErr = _taskState.value.chunks.firstOrNull { it.status == ChunkStatus.FAILED }?.lastError
                _taskState.update {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        combinedSpeedBytesPerSec = 0L,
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
        settings: AppSettings
    ) {
        while (scope.isActive && !isPaused.get()) {
            val nextWork = claimNextChunk(enableTailRacing = settings.enableTailRacing) ?: break
            val (chunk, isHedge) = nextWork
            val maxAttempts = 4
            var attempt = 0
            var lastFailedIface: NetworkInterfaceType? = null
            var succeeded = false

            while (attempt < maxAttempts && !succeeded && !isPaused.get()) {
                if (completedChunks.contains(chunk.index)) {
                    succeeded = true
                    break
                }

                val iface = scheduler.pickInterface(
                    state = networkController.state.value,
                    settings = settings,
                    exclude = if (attempt > 0 && settings.autoFailover) lastFailedIface else null
                ) ?: scheduler.pickInterface(
                    state = networkController.state.value,
                    settings = settings,
                    exclude = null
                )

                if (iface == null) {
                    delay(400L)
                    attempt++
                    continue
                }

                updateChunk(chunk.index) {
                    it.copy(
                        status = if (completedChunks.contains(chunk.index)) it.status else ChunkStatus.DOWNLOADING,
                        assignedInterface = iface,
                        attempts = it.attempts + 1
                    )
                }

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
                    succeeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastFailedIface = iface
                    attempt++
                    if (attempt >= maxAttempts && !completedChunks.contains(chunk.index)) {
                        updateChunk(chunk.index) {
                            it.copy(status = ChunkStatus.FAILED, lastError = e.message)
                        }
                    } else {
                        delay(300L * attempt)
                    }
                }
            }

            if (isHedge) {
                activeHedgeChunks.remove(chunk.index)
            }
        }
    }

    @Synchronized
    private fun claimNextChunk(enableTailRacing: Boolean): Pair<DownloadChunk, Boolean>? {
        val currentChunks = _taskState.value.chunks
        val pending = currentChunks.firstOrNull {
            it.status == ChunkStatus.PENDING && !completedChunks.contains(it.index)
        }
        if (pending != null) {
            updateChunk(pending.index) { it.copy(status = ChunkStatus.DOWNLOADING) }
            return pending to false
        }

        if (enableTailRacing) {
            val hedgeCandidate = RangeChunkPlanner.findHedgingCandidate(currentChunks)
            if (hedgeCandidate != null && activeHedgeChunks.putIfAbsent(hedgeCandidate.index, true) == null) {
                return hedgeCandidate to true
            }
        }
        return null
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
                        // Another worker (or hedged race) finished this chunk first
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
                        cellularBytes = cellBytes.get()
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
