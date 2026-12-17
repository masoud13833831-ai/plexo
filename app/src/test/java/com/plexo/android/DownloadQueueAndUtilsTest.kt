package com.plexo.android

import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.DownloadQueueItem
import com.plexo.android.data.model.QueueItemStatus
import com.plexo.android.data.model.SpeedUnit
import com.plexo.android.data.model.formatEta
import com.plexo.android.data.model.formatSpeed
import com.plexo.android.data.model.shouldTriggerCellularCap
import com.plexo.android.data.preferences.DownloadQueueOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQueueAndUtilsTest {

    @Test
    fun defaultsToMbPerSec() {
        assertEquals(SpeedUnit.MB_PER_SEC, AppSettings().speedUnit)
    }

    @Test
    fun formatsSpeedInMbPerSecAndMbps() {
        val fiveMiBPerSec = 5L * 1024L * 1024L
        assertEquals("5.00 MB/s", formatSpeed(fiveMiBPerSec, SpeedUnit.MB_PER_SEC))
        assertEquals("41.94 Mbps", formatSpeed(fiveMiBPerSec, SpeedUnit.MBPS))
        assertEquals("512 KB/s", formatSpeed(512L * 1024L, SpeedUnit.MB_PER_SEC))
        assertEquals("0 KB/s", formatSpeed(0L, SpeedUnit.MB_PER_SEC))
        assertEquals("0 Kbps", formatSpeed(0L, SpeedUnit.MBPS))
    }

    @Test
    fun formatsEtaCorrectly() {
        assertEquals("01:24", formatEta(84L))
        assertEquals("1:02:05", formatEta(3725L))
        assertEquals("--", formatEta(null))
        assertEquals("--", formatEta(-5L))
    }

    @Test
    fun parsesBatchUrlsDeduplicatesAndFiltersInvalid() {
        val raw = """
            https://example.com/a.zip
            not-a-url
            http://example.com/b.iso
            https://example.com/a.zip
            ftp://example.com/skip.bin
        """.trimIndent()
        val parsed = DownloadQueueOps.parseBatchUrls(raw)
        assertEquals(listOf("https://example.com/a.zip", "http://example.com/b.iso"), parsed)
    }

    @Test
    fun reordersClearsAndAdvancesQueue() {
        val items = listOf(
            DownloadQueueItem(id = "1", url = "https://a/1", status = QueueItemStatus.COMPLETED),
            DownloadQueueItem(id = "2", url = "https://a/2", status = QueueItemStatus.QUEUED),
            DownloadQueueItem(id = "3", url = "https://a/3", status = QueueItemStatus.QUEUED)
        )

        val movedUp = DownloadQueueOps.moveUp(items, "3")
        assertEquals(listOf("1", "3", "2"), movedUp.map { it.id })

        val movedDown = DownloadQueueOps.moveDown(movedUp, "3")
        assertEquals(listOf("1", "2", "3"), movedDown.map { it.id })

        assertEquals("2", DownloadQueueOps.nextQueuedItem(items)?.id)

        val cleared = DownloadQueueOps.clearCompleted(items)
        assertEquals(listOf("2", "3"), cleared.map { it.id })
        assertNull(DownloadQueueOps.nextQueuedItem(items.filter { it.status == QueueItemStatus.COMPLETED }))
    }

    @Test
    fun cellularDataCapTriggersAccurately() {
        val oneGb = 1024L * 1024L * 1024L
        assertFalse(shouldTriggerCellularCap(oneGb, capMb = 0L))
        assertFalse(shouldTriggerCellularCap(500L * 1024L * 1024L, capMb = 1024L))
        assertTrue(shouldTriggerCellularCap(oneGb, capMb = 1024L))
        assertTrue(shouldTriggerCellularCap(oneGb + 1L, capMb = 1024L))
    }
}
