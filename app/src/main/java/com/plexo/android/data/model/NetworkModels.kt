package com.plexo.android.data.model

enum class NetworkInterfaceType(val label: String) {
    WIFI("Wi-Fi"),
    CELLULAR("Cellular")
}

enum class BalancingMode(val label: String, val shortLabel: String) {
    AUTO_SPEED("Auto Max-Speed (Work-Stealing)", "Max-Speed"),
    WEIGHTED("Weighted Split", "Weighted"),
    ROUND_ROBIN("Round-Robin", "Round-Robin"),
    WIFI_ONLY("Wi-Fi Only", "Wi-Fi"),
    CELLULAR_ONLY("Cellular Only", "Cellular")
}

enum class SpeedUnit(val label: String) {
    MB_PER_SEC("MB/s"),
    MBPS("Mbps")
}

data class NetworkInterfaceSnapshot(
    val type: NetworkInterfaceType,
    val isAvailable: Boolean = false,
    val isValidated: Boolean = false,
    val isEnabledByUser: Boolean = true,
    val ipAddress: String? = null,
    val interfaceName: String? = null,
    val estimatedDownKbps: Int = 0,
    val estimatedUpKbps: Int = 0,
    val totalBytesTransferred: Long = 0L,
    val currentBytesPerSec: Long = 0L,
    val peakBytesPerSec: Long = 0L,
    val latencyMs: Long = 0L,
    val activeConnections: Int = 0
) {
    val isUsable: Boolean
        get() = isAvailable && isEnabledByUser

    val speedMbps: Double
        get() = (currentBytesPerSec * 8.0) / 1_000_000.0
}

data class DualNetworkState(
    val wifi: NetworkInterfaceSnapshot = NetworkInterfaceSnapshot(NetworkInterfaceType.WIFI),
    val cellular: NetworkInterfaceSnapshot = NetworkInterfaceSnapshot(NetworkInterfaceType.CELLULAR),
    val speedHistoryBytesPerSec: List<Long> = emptyList(),
    val wifiSpeedHistoryBytesPerSec: List<Long> = emptyList(),
    val cellularSpeedHistoryBytesPerSec: List<Long> = emptyList(),
    val cellularCapReached: Boolean = false
) {
    val combinedBytesPerSec: Long
        get() = (if (wifi.isUsable) wifi.currentBytesPerSec else 0L) +
            (if (cellular.isUsable) cellular.currentBytesPerSec else 0L)

    val combinedSpeedMbps: Double
        get() = (combinedBytesPerSec * 8.0) / 1_000_000.0

    val wifiLiveShareFraction: Float
        get() {
            val total = combinedBytesPerSec
            if (total <= 0L) return 0f
            val w = if (wifi.isUsable) wifi.currentBytesPerSec else 0L
            return (w.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }

    val cellularLiveShareFraction: Float
        get() {
            val total = combinedBytesPerSec
            if (total <= 0L) return 0f
            val c = if (cellular.isUsable) cellular.currentBytesPerSec else 0L
            return (c.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }

    val activeInterfaceCount: Int
        get() = listOf(wifi, cellular).count { it.isUsable }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format("%.2f GB", gb)
}

fun formatSpeed(bytesPerSec: Long, unit: SpeedUnit = SpeedUnit.MB_PER_SEC): String {
    if (bytesPerSec <= 0L) {
        return if (unit == SpeedUnit.MB_PER_SEC) "0 KB/s" else "0 Kbps"
    }
    return when (unit) {
        SpeedUnit.MB_PER_SEC -> {
            val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
            if (mbPerSec >= 1.0) String.format("%.2f MB/s", mbPerSec)
            else String.format("%.0f KB/s", bytesPerSec / 1024.0)
        }
        SpeedUnit.MBPS -> {
            val bitsPerSec = bytesPerSec * 8.0
            val mbps = bitsPerSec / 1_000_000.0
            if (mbps >= 1.0) String.format("%.2f Mbps", mbps)
            else String.format("%.0f Kbps", bitsPerSec / 1_000.0)
        }
    }
}

fun formatEta(seconds: Long?): String {
    if (seconds == null || seconds < 0L) return "--"
    val h = seconds / 3600L
    val m = (seconds % 3600L) / 60L
    val s = seconds % 60L
    return if (h > 0L) {
        String.format("%d:%02d:%02d", h, m, s)
    } else {
        String.format("%02d:%02d", m, s)
    }
}

fun shouldTriggerCellularCap(cellUsedBytes: Long, capMb: Long): Boolean {
    if (capMb <= 0L) return false
    return cellUsedBytes >= capMb * 1024L * 1024L
}
