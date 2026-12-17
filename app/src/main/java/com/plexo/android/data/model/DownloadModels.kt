package com.plexo.android.data.model

enum class ChunkStatus {
    PENDING,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    HEDGED_WINNER
}

data class DownloadChunk(
    val index: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long = 0L,
    val status: ChunkStatus = ChunkStatus.PENDING,
    val assignedInterface: NetworkInterfaceType? = null,
    val completedByInterface: NetworkInterfaceType? = null,
    val attempts: Int = 0,
    val lastError: String? = null
) {
    val totalBytes: Long
        get() = if (endByte >= startByte) (endByte - startByte + 1L) else 0L

    val progressFraction: Float
        get() = if (totalBytes <= 0L) 0f else (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

enum class DownloadStatus {
    IDLE,
    PROBING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class DownloadTaskState(
    val url: String = "",
    val fileName: String = "",
    val outputPath: String? = null,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val supportsRange: Boolean = false,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val wifiBytes: Long = 0L,
    val cellularBytes: Long = 0L,
    val wifiActiveWorkers: Int = 0,
    val cellularActiveWorkers: Int = 0,
    val combinedSpeedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val chunks: List<DownloadChunk> = emptyList(),
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes <= 0L) 0f else (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)

    val wifiShareFraction: Float
        get() = if (downloadedBytes <= 0L) 0f else (wifiBytes.toFloat() / downloadedBytes.toFloat()).coerceIn(0f, 1f)

    val cellularShareFraction: Float
        get() = if (downloadedBytes <= 0L) 0f else (cellularBytes.toFloat() / downloadedBytes.toFloat()).coerceIn(0f, 1f)
}
