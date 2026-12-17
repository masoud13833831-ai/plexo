package com.plexo.android.core.network

import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.BalancingMode
import com.plexo.android.data.model.DualNetworkState
import com.plexo.android.data.model.NetworkInterfaceType
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max

/**
 * Thread-safe scheduler deciding whether the next socket/chunk should use
 * Wi-Fi or Cellular, mirroring Plexo's multi-network balancing approach.
 *
 * Uses smooth weighted round-robin (SWRR) for WEIGHTED and AUTO_SPEED modes
 * so connections are interleaved cleanly rather than bursty.
 */
class NetworkScheduler {

    private val lock = ReentrantLock()
    private val roundRobinCursor = AtomicInteger(0)

    private var currentWifiWeight = 0
    private var currentCellWeight = 0

    fun pickInterface(
        state: DualNetworkState,
        settings: AppSettings,
        exclude: NetworkInterfaceType? = null
    ): NetworkInterfaceType? {
        val wifiReady = state.wifi.isUsable && exclude != NetworkInterfaceType.WIFI
        val cellReady = state.cellular.isUsable && exclude != NetworkInterfaceType.CELLULAR

        if (!wifiReady && !cellReady) return null

        return when (settings.balancingMode) {
            BalancingMode.WIFI_ONLY -> {
                if (wifiReady) NetworkInterfaceType.WIFI
                else if (settings.autoFailover && cellReady) NetworkInterfaceType.CELLULAR
                else null
            }

            BalancingMode.CELLULAR_ONLY -> {
                if (cellReady) NetworkInterfaceType.CELLULAR
                else if (settings.autoFailover && wifiReady) NetworkInterfaceType.WIFI
                else null
            }

            BalancingMode.ROUND_ROBIN -> {
                if (wifiReady && !cellReady) return NetworkInterfaceType.WIFI
                if (cellReady && !wifiReady) return NetworkInterfaceType.CELLULAR
                val idx = roundRobinCursor.getAndIncrement() and Int.MAX_VALUE
                if (idx % 2 == 0) NetworkInterfaceType.WIFI else NetworkInterfaceType.CELLULAR
            }

            BalancingMode.WEIGHTED -> {
                if (wifiReady && !cellReady) return NetworkInterfaceType.WIFI
                if (cellReady && !wifiReady) return NetworkInterfaceType.CELLULAR
                pickSmoothWeighted(
                    wifiWeight = settings.wifiWeightPercent.coerceAtLeast(0),
                    cellWeight = settings.cellularWeightPercent.coerceAtLeast(0)
                )
            }

            BalancingMode.AUTO_SPEED -> {
                if (wifiReady && !cellReady) return NetworkInterfaceType.WIFI
                if (cellReady && !wifiReady) return NetworkInterfaceType.CELLULAR
                val (wWeight, cWeight) = computeAutoWeights(state)
                pickSmoothWeighted(wWeight, cWeight)
            }
        }
    }

    /**
     * Computes dynamic integer weights from measured live speed (or OS link estimates
     * during warm-up), adding a small floor so slower links still get probed and
     * don't starve permanently.
     */
    internal fun computeAutoWeights(state: DualNetworkState): Pair<Int, Int> {
        val wifiLive = state.wifi.currentBytesPerSec
        val cellLive = state.cellular.currentBytesPerSec

        val wifiScore = if (wifiLive > 0 || cellLive > 0) {
            max(10.0, wifiLive / 1024.0)
        } else {
            max(10.0, state.wifi.estimatedDownKbps.toDouble())
        }

        val cellScore = if (wifiLive > 0 || cellLive > 0) {
            max(10.0, cellLive / 1024.0)
        } else {
            max(10.0, state.cellular.estimatedDownKbps.toDouble())
        }

        // Apply gentle latency penalty when RTT has been measured
        val wifiPenalty = if (state.wifi.latencyMs > 0) 1.0 / (1.0 + state.wifi.latencyMs / 300.0) else 1.0
        val cellPenalty = if (state.cellular.latencyMs > 0) 1.0 / (1.0 + state.cellular.latencyMs / 300.0) else 1.0

        val wAdj = max(1, (wifiScore * wifiPenalty).toInt())
        val cAdj = max(1, (cellScore * cellPenalty).toInt())
        val total = wAdj + cAdj
        val wNorm = ((wAdj * 100.0) / total).toInt().coerceIn(10, 90)
        return wNorm to (100 - wNorm)
    }

    private fun pickSmoothWeighted(wifiWeight: Int, cellWeight: Int): NetworkInterfaceType =
        lock.withLock {
            val w = wifiWeight.coerceAtLeast(0)
            val c = cellWeight.coerceAtLeast(0)
            val total = w + c
            if (total == 0) {
                val idx = roundRobinCursor.getAndIncrement() and Int.MAX_VALUE
                return@withLock if (idx % 2 == 0) NetworkInterfaceType.WIFI else NetworkInterfaceType.CELLULAR
            }

            currentWifiWeight += w
            currentCellWeight += c

            if (currentWifiWeight >= currentCellWeight) {
                currentWifiWeight -= total
                NetworkInterfaceType.WIFI
            } else {
                currentCellWeight -= total
                NetworkInterfaceType.CELLULAR
            }
        }

    fun reset() = lock.withLock {
        currentWifiWeight = 0
        currentCellWeight = 0
        roundRobinCursor.set(0)
    }
}
