package com.plexo.android

import com.plexo.android.core.network.NetworkScheduler
import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.DualNetworkState
import com.plexo.android.data.model.NetworkInterfaceSnapshot
import com.plexo.android.data.model.NetworkInterfaceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkSchedulerTest {

    private fun bothUp(
        wifiBps: Long = 0L,
        cellBps: Long = 0L,
        wifiLatency: Long = 0L,
        cellLatency: Long = 0L
    ) = DualNetworkState(
        wifi = NetworkInterfaceSnapshot(
            type = NetworkInterfaceType.WIFI,
            isAvailable = true,
            isValidated = true,
            currentBytesPerSec = wifiBps,
            latencyMs = wifiLatency
        ),
        cellular = NetworkInterfaceSnapshot(
            type = NetworkInterfaceType.CELLULAR,
            isAvailable = true,
            isValidated = true,
            currentBytesPerSec = cellBps,
            latencyMs = cellLatency
        )
    )

    @Test
    fun roundRobinAlternatesEvenly() {
        val scheduler = NetworkScheduler()
        val settings = AppSettings(balancingMode = BalancingMode.ROUND_ROBIN)
        val picks = (0 until 6).map { scheduler.pickInterface(bothUp(), settings) }
        assertEquals(
            listOf(
                NetworkInterfaceType.WIFI,
                NetworkInterfaceType.CELLULAR,
                NetworkInterfaceType.WIFI,
                NetworkInterfaceType.CELLULAR,
                NetworkInterfaceType.WIFI,
                NetworkInterfaceType.CELLULAR
            ),
            picks
        )
    }

    @Test
    fun weightedSplitMatchesMultipleRatiosExactly() {
        val scheduler = NetworkScheduler()
        for (wifiPct in listOf(50, 20, 80, 90, 70)) {
            scheduler.reset()
            val settings = AppSettings(balancingMode = BalancingMode.WEIGHTED, wifiWeightPercent = wifiPct)
            val picks = (0 until 100).map { scheduler.pickInterface(bothUp(), settings) }
            val wifiCount = picks.count { it == NetworkInterfaceType.WIFI }
            val cellCount = picks.count { it == NetworkInterfaceType.CELLULAR }
            assertEquals("Expected $wifiPct% Wi-Fi", wifiPct, wifiCount)
            assertEquals("Expected ${100 - wifiPct}% Cellular", 100 - wifiPct, cellCount)
        }
    }

    @Test
    fun liveRatioChangeAfterResetTakesEffectImmediately() {
        val scheduler = NetworkScheduler()
        // Run initial 70/30 batch
        val initial = AppSettings(balancingMode = BalancingMode.WEIGHTED, wifiWeightPercent = 70)
        repeat(10) { scheduler.pickInterface(bothUp(), initial) }

        // Switch immediately to 20/80 and reset accumulator (matching PlexoViewModel & ParallelDownloadEngine)
        scheduler.reset()
        val updated = AppSettings(balancingMode = BalancingMode.WEIGHTED, wifiWeightPercent = 20)
        val picks = (0 until 100).map { scheduler.pickInterface(bothUp(), updated) }
        assertEquals(20, picks.count { it == NetworkInterfaceType.WIFI })
        assertEquals(80, picks.count { it == NetworkInterfaceType.CELLULAR })
    }

    @Test
    fun autoSpeedFavorsFasterInterface() {
        val scheduler = NetworkScheduler()
        val state = bothUp(wifiBps = 5_000_000L, cellBps = 1_000_000L, wifiLatency = 20L, cellLatency = 80L)
        val settings = AppSettings(balancingMode = BalancingMode.AUTO_SPEED)
        val picks = (0 until 50).map { scheduler.pickInterface(state, settings) }
        val wifiCount = picks.count { it == NetworkInterfaceType.WIFI }
        assertTrue("Expected Wi-Fi to receive majority of picks, got $wifiCount", wifiCount > 30)
    }

    @Test
    fun wifiOnlyFallsBackWhenAutoFailoverEnabled() {
        val scheduler = NetworkScheduler()
        val cellOnlyState = DualNetworkState(
            wifi = NetworkInterfaceSnapshot(NetworkInterfaceType.WIFI, isAvailable = false),
            cellular = NetworkInterfaceSnapshot(NetworkInterfaceType.CELLULAR, isAvailable = true)
        )
        assertEquals(
            NetworkInterfaceType.CELLULAR,
            scheduler.pickInterface(cellOnlyState, AppSettings(balancingMode = BalancingMode.WIFI_ONLY, autoFailover = true))
        )
        assertNull(
            scheduler.pickInterface(cellOnlyState, AppSettings(balancingMode = BalancingMode.WIFI_ONLY, autoFailover = false))
        )
    }

    @Test
    fun returnsNullWhenBothUnavailable() {
        val scheduler = NetworkScheduler()
        val none = DualNetworkState()
        assertNull(scheduler.pickInterface(none, AppSettings()))
    }
}
