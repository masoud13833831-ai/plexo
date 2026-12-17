package com.plexo.android

import com.plexo.android.core.downloader.DownloadDestinationHelper
import com.plexo.android.data.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadDestinationHelperTest {

    @Test
    fun defaultFolderIsDownloadsPlexo() {
        val defaults = AppSettings()
        assertEquals("", defaults.downloadFolderUri)
        assertEquals("Downloads/Plexo", defaults.downloadFolderLabel)
    }

    @Test
    fun derivesReadableLabelFromSafTreeUris() {
        assertEquals(
            "Download/Movies",
            DownloadDestinationHelper.deriveFolderLabelFromUri(
                "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FMovies"
            )
        )
        assertEquals(
            "PlexoFiles",
            DownloadDestinationHelper.deriveFolderLabelFromUri(
                "content://com.android.externalstorage.documents/tree/primary%3APlexoFiles"
            )
        )
        assertEquals(
            DownloadDestinationHelper.DEFAULT_FOLDER_LABEL,
            DownloadDestinationHelper.deriveFolderLabelFromUri("")
        )
    }

    @Test
    fun deduplicatesFileNamesCleanly() {
        val existing = setOf("video.mp4", "video (1).mp4")
        assertEquals("video (2).mp4", DownloadDestinationHelper.makeUniqueFileName("video.mp4", existing))
        assertEquals("archive.zip", DownloadDestinationHelper.makeUniqueFileName("archive.zip", existing))
        assertEquals("README (1)", DownloadDestinationHelper.makeUniqueFileName("README", setOf("README")))
    }
}
