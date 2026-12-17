package com.plexo.android.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.plexo.android.data.model.DualNetworkState
import com.plexo.android.data.model.NetworkInterfaceType
import com.plexo.android.data.model.SpeedUnit
import com.plexo.android.data.model.formatBytes
import com.plexo.android.data.model.formatSpeed
import com.plexo.android.data.model.shouldTriggerCellularCap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Keeps both Wi-Fi and Cellular networks active simultaneously on non-root Android
 * using ConnectivityManager.requestNetwork(...) with explicit transport capabilities.
 */
class DualNetworkController(
    context: Context,
    private val scope: CoroutineScope
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val networks = ConcurrentHashMap<NetworkInterfaceType, Network>()
    private val monitoringStarted = AtomicBoolean(false)
    private var samplerJob: Job? = null

    @Volatile
    private var cellularCapMb: Long = 0L

    private val wifiTotalBytes = AtomicLong(0L)
    private val cellTotalBytes = AtomicLong(0L)
    private val wifiIntervalBytes = AtomicLong(0L)
    private val cellIntervalBytes = AtomicLong(0L)
    private val wifiActiveConns = AtomicInteger(0)
    private val cellActiveConns = AtomicInteger(0)
    private val wifiPeakBps = AtomicLong(0L)
    private val cellPeakBps = AtomicLong(0L)
    private val wifiLatencyMs = AtomicLong(0L)
    private val cellLatencyMs = AtomicLong(0L)

    private val _state = MutableStateFlow(DualNetworkState())
    val state: StateFlow<DualNetworkState> = _state.asStateFlow()

    private val wifiCallback = createNetworkCallback(NetworkInterfaceType.WIFI)
    private val cellularCallback = createNetworkCallback(NetworkInterfaceType.CELLULAR)

    fun updateCellularDataCapMb(capMb: Long) {
        cellularCapMb = capMb.coerceAtLeast(0L)
        checkAndEnforceCellularCap()
    }

    fun startMonitoring() {
        if (!monitoringStarted.compareAndSet(false, true)) return

        val wifiRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val cellularRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        runCatching { connectivityManager.requestNetwork(wifiRequest, wifiCallback) }
        runCatching { connectivityManager.requestNetwork(cellularRequest, cellularCallback) }

        samplerJob = scope.launch(Dispatchers.Default) {
            val sampleIntervalMs = 500L
            while (isActive) {
                delay(sampleIntervalMs)
                val wifiBps = (wifiIntervalBytes.getAndSet(0L) * 1000L) / sampleIntervalMs
                val cellBps = (cellIntervalBytes.getAndSet(0L) * 1000L) / sampleIntervalMs
                wifiPeakBps.accumulateAndGet(wifiBps, ::max)
                cellPeakBps.accumulateAndGet(cellBps, ::max)

                checkAndEnforceCellularCap()

                _state.update { current ->
                    val updatedWifi = current.wifi.copy(
                        currentBytesPerSec = wifiBps,
                        totalBytesTransferred = wifiTotalBytes.get(),
                        peakBytesPerSec = wifiPeakBps.get(),
                        activeConnections = wifiActiveConns.get(),
                        latencyMs = wifiLatencyMs.get()
                    )
                    val updatedCell = current.cellular.copy(
                        currentBytesPerSec = cellBps,
                        totalBytesTransferred = cellTotalBytes.get(),
                        peakBytesPerSec = cellPeakBps.get(),
                        activeConnections = cellActiveConns.get(),
                        latencyMs = cellLatencyMs.get()
                    )
                    val effectiveWifi = if (updatedWifi.isUsable) wifiBps else 0L
                    val effectiveCell = if (updatedCell.isUsable) cellBps else 0L
                    val combined = effectiveWifi + effectiveCell

                    current.copy(
                        wifi = updatedWifi,
                        cellular = updatedCell,
                        speedHistoryBytesPerSec = (current.speedHistoryBytesPerSec + combined).takeLast(40),
                        wifiSpeedHistoryBytesPerSec = (current.wifiSpeedHistoryBytesPerSec + effectiveWifi).takeLast(40),
                        cellularSpeedHistoryBytesPerSec = (current.cellularSpeedHistoryBytesPerSec + effectiveCell).takeLast(40)
                    )
                }
            }
        }
    }

    private fun checkAndEnforceCellularCap() {
        val capMb = cellularCapMb
        val used = cellTotalBytes.get()
        if (shouldTriggerCellularCap(used, capMb)) {
            _state.update { current ->
                if (current.cellularCapReached) current
                else current.copy(
                    cellular = current.cellular.copy(isEnabledByUser = false),
                    cellularCapReached = true
                )
            }
        } else {
            _state.update { current ->
                if (!current.cellularCapReached) current
                else current.copy(cellularCapReached = false)
            }
        }
    }

    fun stopMonitoring() {
        if (!monitoringStarted.compareAndSet(true, false)) return
        samplerJob?.cancel()
        samplerJob = null
        runCatching { connectivityManager.unregisterNetworkCallback(wifiCallback) }
        runCatching { connectivityManager.unregisterNetworkCallback(cellularCallback) }
        networks.clear()
    }

    fun setInterfaceEnabled(type: NetworkInterfaceType, enabled: Boolean) {
        _state.update { current ->
            when (type) {
                NetworkInterfaceType.WIFI -> current.copy(wifi = current.wifi.copy(isEnabledByUser = enabled))
                NetworkInterfaceType.CELLULAR -> current.copy(
                    cellular = current.cellular.copy(isEnabledByUser = enabled),
                    cellularCapReached = if (enabled) false else current.cellularCapReached
                )
            }
        }
    }

    fun recordBytes(type: NetworkInterfaceType, bytes: Long) {
        if (bytes <= 0L) return
        when (type) {
            NetworkInterfaceType.WIFI -> {
                wifiTotalBytes.addAndGet(bytes)
                wifiIntervalBytes.addAndGet(bytes)
            }
            NetworkInterfaceType.CELLULAR -> {
                cellTotalBytes.addAndGet(bytes)
                cellIntervalBytes.addAndGet(bytes)
                if (shouldTriggerCellularCap(cellTotalBytes.get(), cellularCapMb)) {
                    checkAndEnforceCellularCap()
                }
            }
        }
    }

    fun incrementActiveConnections(type: NetworkInterfaceType) {
        when (type) {
            NetworkInterfaceType.WIFI -> wifiActiveConns.incrementAndGet()
            NetworkInterfaceType.CELLULAR -> cellActiveConns.incrementAndGet()
        }
    }

    fun decrementActiveConnections(type: NetworkInterfaceType) {
        when (type) {
            NetworkInterfaceType.WIFI -> wifiActiveConns.updateAndGet { max(0, it - 1) }
            NetworkInterfaceType.CELLULAR -> cellActiveConns.updateAndGet { max(0, it - 1) }
        }
    }

    fun resetCounters() {
        wifiTotalBytes.set(0L)
        cellTotalBytes.set(0L)
        wifiIntervalBytes.set(0L)
        cellIntervalBytes.set(0L)
        wifiPeakBps.set(0L)
        cellPeakBps.set(0L)
        _state.update {
            it.copy(
                speedHistoryBytesPerSec = emptyList(),
                wifiSpeedHistoryBytesPerSec = emptyList(),
                cellularSpeedHistoryBytesPerSec = emptyList(),
                cellularCapReached = false
            )
        }
    }

    fun formatSessionStatsExport(unit: SpeedUnit): String {
        val s = _state.value
        val total = s.wifi.totalBytesTransferred + s.cellular.totalBytesTransferred
        return buildString {
            appendLine("Plexo Android — Session Stats")
            appendLine("Total transferred: ${formatBytes(total)}")
            appendLine("Wi-Fi transferred: ${formatBytes(s.wifi.totalBytesTransferred)} (Peak: ${formatSpeed(s.wifi.peakBytesPerSec, unit)})")
            appendLine("Cellular transferred: ${formatBytes(s.cellular.totalBytesTransferred)} (Peak: ${formatSpeed(s.cellular.peakBytesPerSec, unit)})")
            if (cellularCapMb > 0L) {
                appendLine("Cellular data cap: $cellularCapMb MB (Reached: ${s.cellularCapReached})")
            }
        }
    }

    fun getNetworkHandle(type: NetworkInterfaceType): Network? = networks[type]

    @Throws(IOException::class)
    fun openBoundSocket(
        type: NetworkInterfaceType,
        host: String,
        port: Int,
        connectTimeoutMs: Int = 8_000
    ): Socket {
        val network = networks[type]
            ?: throw IOException("${type.label} network is not currently available")

        val startMs = System.currentTimeMillis()
        val socket = network.socketFactory.createSocket()
        return try {
            network.bindSocket(socket)
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            val rtt = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            updateLatency(type, rtt)
            socket
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
    }

    @Throws(IOException::class)
    fun openBoundConnection(type: NetworkInterfaceType, url: URL): URLConnection {
        val network = networks[type]
            ?: throw IOException("${type.label} network is not currently available")
        return network.openConnection(url)
    }

    private fun updateLatency(type: NetworkInterfaceType, sampleMs: Long) {
        val target = if (type == NetworkInterfaceType.WIFI) wifiLatencyMs else cellLatencyMs
        target.updateAndGet { prev ->
            if (prev == 0L) sampleMs else ((prev * 7L) + (sampleMs * 3L)) / 10L
        }
    }

    private fun createNetworkCallback(type: NetworkInterfaceType) =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networks[type] = network
                val caps = connectivityManager.getNetworkCapabilities(network)
                val linkProps = connectivityManager.getLinkProperties(network)
                updateSnapshot(type, isAvailable = true, caps = caps, linkProps = linkProps)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                networks[type] = network
                val linkProps = connectivityManager.getLinkProperties(network)
                updateSnapshot(type, isAvailable = true, caps = networkCapabilities, linkProps = linkProps)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                networks[type] = network
                val caps = connectivityManager.getNetworkCapabilities(network)
                updateSnapshot(type, isAvailable = true, caps = caps, linkProps = linkProperties)
            }

            override fun onLost(network: Network) {
                if (networks[type] == network) {
                    networks.remove(type)
                }
                updateSnapshot(type, isAvailable = false, caps = null, linkProps = null)
            }
        }

    private fun updateSnapshot(
        type: NetworkInterfaceType,
        isAvailable: Boolean,
        caps: NetworkCapabilities?,
        linkProps: LinkProperties?
    ) {
        val ipv4 = linkProps?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address }
            ?.address
            ?.hostAddress
        val anyIp = ipv4 ?: linkProps?.linkAddresses?.firstOrNull()?.address?.hostAddress
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

        _state.update { current ->
            val target = if (type == NetworkInterfaceType.WIFI) current.wifi else current.cellular
            val updated = target.copy(
                isAvailable = isAvailable,
                isValidated = validated,
                ipAddress = anyIp,
                interfaceName = linkProps?.interfaceName,
                estimatedDownKbps = caps?.linkDownstreamBandwidthKbps ?: 0,
                estimatedUpKbps = caps?.linkUpstreamBandwidthKbps ?: 0
            )
            when (type) {
                NetworkInterfaceType.WIFI -> current.copy(wifi = updated)
                NetworkInterfaceType.CELLULAR -> current.copy(cellular = updated)
            }
        }
    }
}
