package com.plexo.android.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.plexo.android.core.downloader.RangeChunkPlanner
import com.plexo.android.data.model.BatchAddResult
import com.plexo.android.data.model.DownloadQueueItem
import com.plexo.android.data.model.DownloadStatus
import com.plexo.android.data.model.DownloadTaskState
import com.plexo.android.data.model.QueueItemStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

private val Context.queueDataStore: DataStore<Preferences> by preferencesDataStore(name = "plexo_queue")

/**
 * Pure-Kotlin ADM-style queue state machine & helper operations.
 * All methods are deterministic and side-effect-free so they can be
 * unit-tested directly without Android framework dependencies.
 */
object DownloadQueueOps {

    fun isValidHttpUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    fun parseBatchUrls(rawInput: String): List<String> =
        rawInput
            .lineSequence()
            .map { it.trim() }
            .filter { isValidHttpUrl(it) }
            .distinct()
            .toList()

    fun createItemsFromUrls(urls: List<String>, nowMs: Long): List<DownloadQueueItem> =
        urls.mapIndexed { idx, url ->
            DownloadQueueItem(
                id = UUID.randomUUID().toString(),
                url = url,
                fileName = RangeChunkPlanner.deriveFileName(url, null),
                status = QueueItemStatus.QUEUED,
                addedAtMs = nowMs + idx
            )
        }

    fun appendUniqueUrls(
        existing: List<DownloadQueueItem>,
        rawInput: String,
        nowMs: Long
    ): Pair<List<DownloadQueueItem>, BatchAddResult> {
        val nonEmptyLines = rawInput.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val existingUrls = existing.mapTo(mutableSetOf()) { it.url.trim() }
        val seenInBatch = mutableSetOf<String>()
        val accepted = mutableListOf<String>()
        var duplicates = 0
        var invalid = 0

        for (line in nonEmptyLines) {
            if (!isValidHttpUrl(line)) {
                invalid++
                continue
            }
            if (!seenInBatch.add(line) || existingUrls.contains(line)) {
                duplicates++
                continue
            }
            accepted += line
        }

        val newItems = createItemsFromUrls(accepted, nowMs)
        return (existing + newItems) to BatchAddResult(
            addedCount = newItems.size,
            skippedDuplicates = duplicates,
            invalidCount = invalid
        )
    }

    /**
     * Crash/process-death recovery: any item persisted as DOWNLOADING becomes PAUSED
     * so it is never permanently stuck in an unrunnable active state on restart.
     */
    fun recoverInterruptedItems(items: List<DownloadQueueItem>): List<DownloadQueueItem> =
        items.map { item ->
            if (item.status == QueueItemStatus.DOWNLOADING) {
                item.copy(
                    status = QueueItemStatus.PAUSED,
                    speedBytesPerSec = 0L,
                    etaSeconds = null
                )
            } else {
                item.copy(speedBytesPerSec = 0L, etaSeconds = null)
            }
        }

    fun moveUp(items: List<DownloadQueueItem>, id: String): List<DownloadQueueItem> {
        val idx = items.indexOfFirst { it.id == id }
        if (idx <= 0) return items
        return items.toMutableList().apply {
            val item = removeAt(idx)
            add(idx - 1, item)
        }
    }

    fun moveDown(items: List<DownloadQueueItem>, id: String): List<DownloadQueueItem> {
        val idx = items.indexOfFirst { it.id == id }
        if (idx == -1 || idx >= items.lastIndex) return items
        return items.toMutableList().apply {
            val item = removeAt(idx)
            add(idx + 1, item)
        }
    }

    fun removeItem(items: List<DownloadQueueItem>, id: String): List<DownloadQueueItem> =
        items.filterNot { it.id == id }

    fun markItemStarting(items: List<DownloadQueueItem>, id: String): List<DownloadQueueItem> =
        items.map { item ->
            when {
                item.id == id -> item.copy(
                    status = QueueItemStatus.DOWNLOADING,
                    errorMessage = null,
                    speedBytesPerSec = 0L
                )
                item.status == QueueItemStatus.DOWNLOADING -> item.copy(
                    status = QueueItemStatus.PAUSED,
                    speedBytesPerSec = 0L,
                    etaSeconds = null
                )
                else -> item
            }
        }

    fun markAllActivePaused(items: List<DownloadQueueItem>): List<DownloadQueueItem> =
        items.map { item ->
            if (item.status == QueueItemStatus.DOWNLOADING) {
                item.copy(
                    status = QueueItemStatus.PAUSED,
                    speedBytesPerSec = 0L,
                    etaSeconds = null
                )
            } else item
        }

    fun markItemForRetry(items: List<DownloadQueueItem>, id: String): List<DownloadQueueItem> =
        items.map { item ->
            if (item.id == id && item.status != QueueItemStatus.DOWNLOADING) {
                item.copy(
                    status = QueueItemStatus.QUEUED,
                    downloadedBytes = 0L,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    outputPath = null,
                    errorMessage = null
                )
            } else item
        }

    /**
     * Syncs live progress from ParallelDownloadEngine onto the matching queue item ONLY.
     * Single-link tasks (activeQueueItemId == null) are strictly ignored.
     * Downloaded bytes are kept monotonic during active download so chunk requeues never flicker to 0%.
     */
    fun syncProgress(items: List<DownloadQueueItem>, task: DownloadTaskState): List<DownloadQueueItem> {
        val itemId = task.activeQueueItemId ?: return items
        return items.map { item ->
            if (item.id != itemId) return@map item
            val safeTotal = if (task.totalBytes > 0L) task.totalBytes else item.totalBytes
            val safeDownloaded = when (task.status) {
                DownloadStatus.PROBING -> item.downloadedBytes
                DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED -> maxOf(item.downloadedBytes, task.downloadedBytes)
                DownloadStatus.COMPLETED -> if (safeTotal > 0L) safeTotal else maxOf(item.downloadedBytes, task.downloadedBytes)
                else -> maxOf(item.downloadedBytes, task.downloadedBytes)
            }
            val mappedStatus = when (task.status) {
                DownloadStatus.PROBING, DownloadStatus.DOWNLOADING -> QueueItemStatus.DOWNLOADING
                DownloadStatus.PAUSED -> QueueItemStatus.PAUSED
                DownloadStatus.COMPLETED -> QueueItemStatus.COMPLETED
                DownloadStatus.FAILED -> QueueItemStatus.FAILED
                DownloadStatus.CANCELLED -> QueueItemStatus.PAUSED
                DownloadStatus.IDLE -> item.status
            }
            item.copy(
                fileName = task.fileName.ifBlank { item.fileName },
                outputPath = task.outputPath ?: item.outputPath,
                totalBytes = safeTotal,
                downloadedBytes = safeDownloaded,
                speedBytesPerSec = if (mappedStatus == QueueItemStatus.DOWNLOADING) task.combinedSpeedBytesPerSec else 0L,
                etaSeconds = if (mappedStatus == QueueItemStatus.DOWNLOADING) task.etaSeconds else null,
                status = mappedStatus,
                errorMessage = when (mappedStatus) {
                    QueueItemStatus.COMPLETED -> task.errorMessage // keeps amber SAF fallback warning if present
                    QueueItemStatus.FAILED -> task.errorMessage ?: item.errorMessage ?: "Download failed"
                    else -> null
                }
            )
        }
    }

    fun shouldAutoAdvance(
        terminal: DownloadTaskState,
        isQueueRunning: Boolean,
        autoStartNext: Boolean
    ): Boolean {
        if (!terminal.isQueueTask) return false
        if (!isQueueRunning || !autoStartNext) return false
        return terminal.status == DownloadStatus.COMPLETED || terminal.status == DownloadStatus.FAILED
    }

    fun nextQueuedItem(items: List<DownloadQueueItem>): DownloadQueueItem? =
        items.firstOrNull { it.status == QueueItemStatus.QUEUED }

    fun nextStartableItem(items: List<DownloadQueueItem>): DownloadQueueItem? =
        items.firstOrNull { it.status == QueueItemStatus.QUEUED }
            ?: items.firstOrNull { it.status == QueueItemStatus.PAUSED }

    fun clearCompleted(items: List<DownloadQueueItem>): List<DownloadQueueItem> =
        items.filterNot { it.status == QueueItemStatus.COMPLETED }
}

/**
 * DataStore + org.json persistent repository for the multi-file ADM-style download queue
 * (uses Android's built-in org.json so no extra Gradle dependency is needed).
 */
class DownloadQueueRepository(private val context: Context) {

    private object Keys {
        val QUEUE_JSON = stringPreferencesKey("download_queue_json")
    }

    val queueFlow: Flow<List<DownloadQueueItem>> = context.queueDataStore.data.map { prefs ->
        decode(prefs[Keys.QUEUE_JSON])
    }

    suspend fun saveQueue(items: List<DownloadQueueItem>) {
        context.queueDataStore.edit { prefs ->
            prefs[Keys.QUEUE_JSON] = encode(items)
        }
    }

    internal fun encode(items: List<DownloadQueueItem>): String {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject().apply {
                put("id", item.id)
                put("url", item.url)
                put("fileName", item.fileName)
                put("outputPath", item.outputPath ?: JSONObject.NULL)
                put("totalBytes", item.totalBytes)
                put("downloadedBytes", item.downloadedBytes)
                put("status", item.status.name)
                put("errorMessage", item.errorMessage ?: JSONObject.NULL)
                put("addedAtMs", item.addedAtMs)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    internal fun decode(json: String?): List<DownloadQueueItem> {
        if (json.isNullOrBlank()) return emptyList()
        val parsed = runCatching {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id", "").trim()
                    val url = obj.optString("url", "").trim()
                    if (id.isEmpty() || !DownloadQueueOps.isValidHttpUrl(url)) continue
                    val rawStatus = obj.optString("status", QueueItemStatus.QUEUED.name)
                    val parsedStatus = runCatching { QueueItemStatus.valueOf(rawStatus) }
                        .getOrDefault(QueueItemStatus.QUEUED)

                    add(
                        DownloadQueueItem(
                            id = id,
                            url = url,
                            fileName = obj.optString("fileName", "").ifBlank {
                                RangeChunkPlanner.deriveFileName(url, null)
                            },
                            outputPath = if (obj.isNull("outputPath")) null else obj.optString("outputPath"),
                            totalBytes = obj.optLong("totalBytes", -1L),
                            downloadedBytes = obj.optLong("downloadedBytes", 0L).coerceAtLeast(0L),
                            status = parsedStatus,
                            errorMessage = if (obj.isNull("errorMessage")) null else obj.optString("errorMessage"),
                            addedAtMs = obj.optLong("addedAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        return DownloadQueueOps.recoverInterruptedItems(parsed)
    }
}
