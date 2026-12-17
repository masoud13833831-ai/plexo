package com.plexo.android

import com.plexo.android.core.downloader.RangeChunkPlanner
import com.plexo.android.data.model.ChunkStatus
import com.plexo.android.data.model.DownloadChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RangeChunkPlannerTest {

    @Test
    fun fallsBackToSingleChunkWhenRangeUnsupported() {
        val chunks = RangeChunkPlanner.planChunks(
            contentLength = 10L * 1024L * 1024L,
            supportsRange = false,
            preferredChunkSizeBytes = 1024L * 1024L,
            maxParallelStreams = 6
        )
        assertEquals(1, chunks.size)
        assertEquals(0L, chunks.first().startByte)
        assertEquals(10L * 1024L * 1024L - 1L, chunks.first().endByte)
    }

    @Test
    fun plannedChunksCoverEntireFileContiguously() {
        val total = 10_000_000L
        val chunks = RangeChunkPlanner.planChunks(
            contentLength = total,
            supportsRange = true,
            preferredChunkSizeBytes = 1024L * 1024L,
            maxParallelStreams = 4
        )
        assertEquals(0L, chunks.first().startByte)
        assertEquals(total - 1L, chunks.last().endByte)
        for (i in 1 until chunks.size) {
            assertEquals(chunks[i - 1].endByte + 1L, chunks[i].startByte)
        }
        assertEquals(total, chunks.sumOf { it.totalBytes })
    }

    @Test
    fun findsSlowestInProgressChunkForTailRacing() {
        val chunks = listOf(
            DownloadChunk(index = 0, startByte = 0, endByte = 99, downloadedBytes = 100, status = ChunkStatus.COMPLETED),
            DownloadChunk(index = 1, startByte = 100, endByte = 199, downloadedBytes = 90, status = ChunkStatus.DOWNLOADING),
            DownloadChunk(index = 2, startByte = 200, endByte = 299, downloadedBytes = 25, status = ChunkStatus.DOWNLOADING)
        )
        val candidate = RangeChunkPlanner.findHedgingCandidate(chunks)
        assertNotNull(candidate)
        assertEquals(2, candidate?.index)
    }

    @Test
    fun skipsHedgingWhilePendingChunksRemain() {
        val chunks = listOf(
            DownloadChunk(index = 0, startByte = 0, endByte = 99, downloadedBytes = 10, status = ChunkStatus.DOWNLOADING),
            DownloadChunk(index = 1, startByte = 100, endByte = 199, downloadedBytes = 0, status = ChunkStatus.PENDING)
        )
        assertNull(RangeChunkPlanner.findHedgingCandidate(chunks))
    }

    @Test
    fun parsesContentRangeAndDerivesFileName() {
        assertEquals(10485760L, RangeChunkPlanner.parseTotalLengthFromContentRange("bytes 0-0/10485760"))
        assertEquals(-1L, RangeChunkPlanner.parseTotalLengthFromContentRange("bytes 0-0/*"))
        assertEquals("ubuntu.iso", RangeChunkPlanner.deriveFileName("https://example.com/path/ubuntu.iso?token=123", null))
        assertEquals(
            "report.pdf",
            RangeChunkPlanner.deriveFileName("https://example.com/dl", "attachment; filename=\"report.pdf\"")
        )
    }
}
