package com.plexo.android.core.downloader

import com.plexo.android.data.model.ChunkStatus
import com.plexo.android.data.model.DownloadChunk
import kotlin.math.ceil
import kotlin.math.max
import java.net.URLDecoder
import kotlin.math.min

/**
 * Pure-Kotlin planner for Plexo's shared HTTP Range chunk queue.
 *
 * Mirrors Plexo's desktop engine:
 * - Splits large Range-capable files into chunks pulled by fast/idle workers.
 * - Falls back gracefully to a single stream when Range isn't supported or file is small.
 * - Supports tail-racing ("hedging") slow chunks on idle interfaces near completion.
 */
object RangeChunkPlanner {

    private const val MIN_RANGE_SPLIT_BYTES = 256L * 1024L // 256 KB
    private const val MAX_CHUNKS = 256

    fun planChunks(
        contentLength: Long,
        supportsRange: Boolean,
        preferredChunkSizeBytes: Long,
        maxParallelStreams: Int
    ): List<DownloadChunk> {
        if (!supportsRange || contentLength <= 0L || contentLength < MIN_RANGE_SPLIT_BYTES || maxParallelStreams <= 1) {
            val end = if (contentLength > 0L) contentLength - 1L else -1L
            return listOf(
                DownloadChunk(
                    index = 0,
                    startByte = 0L,
                    endByte = end
                )
            )
        }

        val safePreferred = max(MIN_RANGE_SPLIT_BYTES, preferredChunkSizeBytes)
        // Ensure we have enough chunks to keep all streams busy without creating thousands of tiny requests
        val minChunkForStreams = ceil(contentLength.toDouble() / (maxParallelStreams * 4.0)).toLong()
        val effectiveChunkSize = max(
            MIN_RANGE_SPLIT_BYTES,
            min(safePreferred, max(MIN_RANGE_SPLIT_BYTES, minChunkForStreams))
        )

        val rawChunkCount = ceil(contentLength.toDouble() / effectiveChunkSize.toDouble()).toInt()
        val chunkCount = rawChunkCount.coerceIn(1, MAX_CHUNKS)
        val actualChunkSize = ceil(contentLength.toDouble() / chunkCount.toDouble()).toLong()

        val chunks = ArrayList<DownloadChunk>(chunkCount)
        var start = 0L
        var index = 0
        while (start < contentLength) {
            val end = min(contentLength - 1L, start + actualChunkSize - 1L)
            chunks += DownloadChunk(
                index = index,
                startByte = start,
                endByte = end
            )
            start = end + 1L
            index++
        }
        return chunks
    }

    /**
     * Picks the best slow in-progress chunk to race (hedge) on an idle worker
     * once no PENDING chunks remain. Returns null when hedging wouldn't help.
     */
    fun findHedgingCandidate(chunks: List<DownloadChunk>): DownloadChunk? {
        val hasPending = chunks.any { it.status == ChunkStatus.PENDING }
        if (hasPending) return null

        return chunks
            .filter { it.status == ChunkStatus.DOWNLOADING && it.totalBytes > 0L && it.progressFraction < 0.85f }
            .minByOrNull { it.progressFraction }
    }

    /**
     * Extracts total content length from an HTTP Content-Range header such as "bytes 0-0/10485760".
     */
    fun parseTotalLengthFromContentRange(headerValue: String?): Long {
        if (headerValue.isNullOrBlank()) return -1L
        val slashIdx = headerValue.lastIndexOf('/')
        if (slashIdx == -1 || slashIdx == headerValue.length - 1) return -1L
        val totalPart = headerValue.substring(slashIdx + 1).trim()
        if (totalPart == "*") return -1L
        return totalPart.toLongOrNull() ?: -1L
    }

    fun deriveFileName(url: String, contentDisposition: String?): String {
        if (!contentDisposition.isNullOrBlank()) {
            val regex = Regex("""filename\*?=(?:UTF-8'')?["']?([^"';]+)["']?""", RegexOption.IGNORE_CASE)
            val match = regex.find(contentDisposition)
            val candidate = match?.groupValues?.getOrNull(1)?.trim()
            if (!candidate.isNullOrBlank()) {
                val decoded = runCatching { URLDecoder.decode(candidate, "UTF-8") }.getOrDefault(candidate)
                return sanitizeFileName(decoded)
            }
        }
        val cleanUrl = url.substringBefore('?').substringBefore('#').trimEnd('/')
        val segment = cleanUrl.substringAfterLast('/', "").trim()
        if (segment.isBlank() || segment.contains("://") || segment.equals("http:", true) || segment.equals("https:", true)) {
            return "plexo_download.bin"
        }
        val decoded = runCatching { URLDecoder.decode(segment, "UTF-8") }.getOrDefault(segment)
        return sanitizeFileName(decoded)
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("""[\\/:*?"<>|]"""), "_").take(120).ifBlank { "plexo_download.bin" }
}
