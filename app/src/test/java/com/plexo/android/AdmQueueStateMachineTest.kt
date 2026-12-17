package com.plexo.android

import com.plexo.android.data.model.DownloadStatus
import com.plexo.android.data.model.DownloadTaskState
import com.plexo.android.data.model.QueueItemStatus
import com.plexo.android.data.preferences.DownloadQueueOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdmQueueStateMachineTest {

    @Test
    fun batchAddRejectsMalformedAndDeduplicatesAgainstExisting() {
        val (initial, firstStats) = DownloadQueueOps.appendUniqueUrls(
            existing = emptyList(),
            rawInput = """
                https://example.com/a.zip
                http://
                not-a-url
                https://example.com/a.zip
                https://example.com/b.iso
            """.trimIndent(),
            nowMs = 1000L
        )
        assertEquals(2, firstStats.addedCount)
        assertEquals(1, firstStats.skippedDuplicates)
        assertEquals(2, firstStats.invalidCount)

        val (afterSecond, secondStats) = DownloadQueueOps.appendUniqueUrls(
            existing = initial,
            rawInput = "https://example.com/b.iso\nhttps://example.com/c.bin",
            nowMs = 2000L
        )
        assertEquals(3, afterSecond.size)
        assertEquals(1, secondStats.addedCount)
        assertEquals(1, secondStats.skippedDuplicates)
    }

    @Test
    fun crashRecoveryMovesDownloadingToPaused() {
        val items = DownloadQueueOps.createItemsFromUrls(
            listOf("https://example.com/a.zip", "https://example.com/b.zip"),
            nowMs = 1000L
        )
        val active = DownloadQueueOps.markItemStarting(items, items[0].id)
            .map { if (it.id == items[0].id) it.copy(downloadedBytes = 500L, totalBytes = 1000L, speedBytesPerSec = 100L) else it }

        val recovered = DownloadQueueOps.recoverInterruptedItems(active)
        assertEquals(QueueItemStatus.PAUSED, recovered[0].status)
        assertEquals(500L, recovered[0].downloadedBytes)
        assertEquals(0L, recovered[0].speedBytesPerSec)
        assertEquals(QueueItemStatus.QUEUED, recovered[1].status)
    }

    @Test
    fun singleLinkProgressNeverMutatesQueueItems() {
        val items = DownloadQueueOps.createItemsFromUrls(listOf("https://example.com/a.zip"), 1000L)
        val singleTask = DownloadTaskState(
            activeQueueItemId = null,
            url = "https://other.com/file.bin",
            status = DownloadStatus.DOWNLOADING,
            totalBytes = 1000L,
            downloadedBytes = 750L
        )
        val synced = DownloadQueueOps.syncProgress(items, singleTask)
        assertEquals(items, synced)
    }

    @Test
    fun progressSyncIsMonotonicAndNeverResetsOnPauseOrComplete() {
        val items = DownloadQueueOps.createItemsFromUrls(listOf("https://example.com/a.zip"), 1000L)
        val id = items[0].id
        val running = DownloadQueueOps.syncProgress(
            items,
            DownloadTaskState(
                activeQueueItemId = id,
                status = DownloadStatus.DOWNLOADING,
                totalBytes = 1000L,
                downloadedBytes = 600L,
                combinedSpeedBytesPerSec = 200L
            )
        )
        assertEquals(600L, running[0].downloadedBytes)

        // Simulated transient chunk requeue reporting lower bytes must not drop UI progress
        val dipped = DownloadQueueOps.syncProgress(
            running,
            DownloadTaskState(
                activeQueueItemId = id,
                status = DownloadStatus.PAUSED,
                totalBytes = 1000L,
                downloadedBytes = 400L
            )
        )
        assertEquals(QueueItemStatus.PAUSED, dipped[0].status)
        assertEquals(600L, dipped[0].downloadedBytes)
        assertEquals(0L, dipped[0].speedBytesPerSec)

        val done = DownloadQueueOps.syncProgress(
            dipped,
            DownloadTaskState(
                activeQueueItemId = id,
                status = DownloadStatus.COMPLETED,
                totalBytes = 1000L,
                downloadedBytes = 1000L,
                outputPath = "content://tree/file"
            )
        )
        assertEquals(QueueItemStatus.COMPLETED, done[0].status)
        assertEquals(1f, done[0].progressFraction, 0.0001f)
        assertEquals("content://tree/file", done[0].outputPath)
    }

    @Test
    fun autoAdvanceRespectsQueueRunningAndSingleIsolation() {
        val singleDone = DownloadTaskState(activeQueueItemId = null, status = DownloadStatus.COMPLETED)
        val queueDone = DownloadTaskState(activeQueueItemId = "q1", status = DownloadStatus.COMPLETED)
        val queueCancelled = DownloadTaskState(activeQueueItemId = "q1", status = DownloadStatus.CANCELLED)

        assertFalse(DownloadQueueOps.shouldAutoAdvance(singleDone, isQueueRunning = true, autoStartNext = true))
        assertTrue(DownloadQueueOps.shouldAutoAdvance(queueDone, isQueueRunning = true, autoStartNext = true))
        assertFalse(DownloadQueueOps.shouldAutoAdvance(queueDone, isQueueRunning = false, autoStartNext = true))
        assertFalse(DownloadQueueOps.shouldAutoAdvance(queueDone, isQueueRunning = true, autoStartNext = false))
        assertFalse(DownloadQueueOps.shouldAutoAdvance(queueCancelled, isQueueRunning = true, autoStartNext = true))
    }

    @Test
    fun reorderPreservesNextQueuedSelection() {
        val items = DownloadQueueOps.createItemsFromUrls(
            listOf("https://example.com/1.bin", "https://example.com/2.bin", "https://example.com/3.bin"),
            1000L
        )
        val moved = DownloadQueueOps.moveUp(items, items[2].id)
        val movedToTop = DownloadQueueOps.moveUp(moved, items[2].id)
        assertEquals(items[2].id, DownloadQueueOps.nextQueuedItem(movedToTop)?.id)
    }
}
