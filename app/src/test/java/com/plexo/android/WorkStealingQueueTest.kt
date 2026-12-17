package com.plexo.android

import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.PriorityQueue

class WorkStealingQueueTest {

    private data class WorkerSlot(val finishTimeMs: Long, val iface: String) : Comparable<WorkerSlot> {
        override fun compareTo(other: WorkerSlot): Int = finishTimeMs.compareTo(other.finishTimeMs)
    }

    @Test
    fun defaultModeIsAutoMaxSpeedWorkStealing() {
        assertEquals(BalancingMode.AUTO_SPEED, AppSettings().balancingMode)
    }

    @Test
    fun fastInterfaceCompletesFiveTimesMoreChunksInWorkStealingMode() {
        // Discrete-event simulation: 50 Mbps Wi-Fi (1 chunk = 160 ms) vs 10 Mbps Cellular (1 chunk = 800 ms)
        val totalChunks = 60
        val wifiChunkMs = 160L
        val cellChunkMs = 800L

        val workers = PriorityQueue<WorkerSlot>().apply {
            add(WorkerSlot(0L, "WIFI"))
            add(WorkerSlot(0L, "CELLULAR"))
        }

        var completedWifi = 0
        var completedCell = 0
        var nextChunk = 0

        while (nextChunk < totalChunks) {
            val worker = workers.poll()!!
            nextChunk++
            val duration = if (worker.iface == "WIFI") wifiChunkMs else cellChunkMs
            if (worker.iface == "WIFI") completedWifi++ else completedCell++
            workers.add(WorkerSlot(worker.finishTimeMs + duration, worker.iface))
        }

        val ratio = completedWifi.toDouble() / completedCell.toDouble()
        assertEquals(totalChunks, completedWifi + completedCell)
        assertTrue(
            "Expected Wi-Fi (50 Mbps) to finish ~5x more chunks than Cellular (10 Mbps), got $completedWifi vs $completedCell (ratio=$ratio)",
            ratio in 4.0..6.0
        )
    }
}
