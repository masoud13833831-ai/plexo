package com.plexo.android.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.plexo.android.core.downloader.RangeChunkPlanner
import com.plexo.android.data.model.DownloadQueueItem
import com.plexo.android.data.model.QueueItemStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.queueDataStore: DataStore<Preferences> by preferencesDataStore(name = "plexo_queue")

/**
 * Pure-Kotlin helper operations for parsing batch URLs, reordering queue items,
 * selecting the next auto-advance item, and filtering completed items.
 */
object DownloadQueueOps {

    fun parseBatchUrls(rawInput: String): List<String> =
        rawInput
            .lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            .distinct()
            .toList()

    fun createItemsFromUrls(urls: List<String>, nowMs: Long): List<DownloadQueueItem> =
        urls.map { url ->
            DownloadQueueItem(
                id = UUID.randomUUID().toString(),
                url = url,
                fileName = RangeChunkPlanner.deriveFileName(url, null),
                status = QueueItemStatus.QUEUED,
                addedAtMs = nowMs
            )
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

    fun nextQueuedItem(items: List<DownloadQueueItem>): DownloadQueueItem? =
        items.firstOrNull { it.status == QueueItemStatus.QUEUED }

    fun clearCompleted(items: List<DownloadQueueItem>): List<DownloadQueueItem> =
        items.filterNot { it.status == QueueItemStatus.COMPLETED }
}

/**
 * DataStore + org.json persistent repository for the multi-file download queue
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
        return runCatching {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val rawStatus = obj.optString("status", QueueItemStatus.QUEUED.name)
                    val parsedStatus = runCatching { QueueItemStatus.valueOf(rawStatus) }
                        .getOrDefault(QueueItemStatus.QUEUED)
                    // Downloads that were active when process died come back as PAUSED so user can resume cleanly
                    val restoredStatus = if (parsedStatus == QueueItemStatus.DOWNLOADING) {
                        QueueItemStatus.PAUSED
                    } else parsedStatus

                    add(
                        DownloadQueueItem(
                            id = obj.getString("id"),
                            url = obj.getString("url"),
                            fileName = obj.optString("fileName", ""),
                            outputPath = if (obj.isNull("outputPath")) null else obj.optString("outputPath"),
                            totalBytes = obj.optLong("totalBytes", -1L),
                            downloadedBytes = obj.optLong("downloadedBytes", 0L),
                            status = restoredStatus,
                            errorMessage = if (obj.isNull("errorMessage")) null else obj.optString("errorMessage"),
                            addedAtMs = obj.optLong("addedAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
