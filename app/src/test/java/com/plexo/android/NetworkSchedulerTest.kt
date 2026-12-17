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
    fun weightedSplitMatchesRatio() {
        val scheduler = NetworkScheduler()
        val settings = AppSettings(balancingMode = BalancingMode.WEIGHTED, wifiWeightPercent = 70)
        val picks = (0 until 100).map { scheduler.pickInterface(bothUp(), settings) }
        val wifiCount = picks.count { it == NetworkInterfaceType.WIFI }
        val cellCount = picks.count { it == NetworkInterfaceType.CELLULAR }
        assertEquals(70, wifiCount)
        assertEquals(30, cellCount)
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
