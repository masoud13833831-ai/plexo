package com.plexo.android.core.downloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLDecoder

data class SaveResult(
    val locationUriOrPath: String,
    val displayLocation: String,
    val fallbackWarning: String? = null
)

/**
 * Scoped-storage-safe delivery helper for finished downloads.
 *
 * Uses pure Android framework APIs (DocumentsContract + ContentResolver + MediaStore.Downloads)
 * so ZERO extra Gradle dependency (like androidx.documentfile) is required.
 */
object DownloadDestinationHelper {

    const val DEFAULT_FOLDER_LABEL = "Downloads/Plexo"

    fun deriveFolderLabelFromUri(treeUriString: String): String {
        if (treeUriString.isBlank()) return DEFAULT_FOLDER_LABEL
        val decoded = runCatching { URLDecoder.decode(treeUriString, Charsets.UTF_8.name()) }
            .getOrDefault(treeUriString)
        val afterTree = decoded.substringAfter("/tree/", decoded)
        val clean = if (':' in afterTree) {
            afterTree.substringAfter(':')
        } else {
            afterTree.substringAfterLast('/')
        }.trim('/')
        return clean.ifBlank { DEFAULT_FOLDER_LABEL }
    }

    fun makeUniqueFileName(desiredName: String, existingNames: Set<String>): String {
        if (desiredName !in existingNames) return desiredName
        val dotIdx = desiredName.lastIndexOf('.')
        val base = if (dotIdx > 0) desiredName.substring(0, dotIdx) else desiredName
        val ext = if (dotIdx > 0) desiredName.substring(dotIdx) else ""
        var counter = 1
        while (true) {
            val candidate = "$base ($counter)$ext"
            if (candidate !in existingNames) return candidate
            counter++
        }
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isBlank()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (ext) {
                "apk" -> "application/vnd.android.package-archive"
                "zip" -> "application/zip"
                "pdf" -> "application/pdf"
                "mp4" -> "video/mp4"
                "mp3" -> "audio/mpeg"
                else -> "application/octet-stream"
            }
    }

    /**
     * Streams a completed temp staging file into:
     * 1. The user's selected SAF folder (if [treeUriString] is non-blank), OR
     * 2. Public `Downloads/Plexo` via `MediaStore.Downloads` (API 29+) / public dir (API 26-28), OR
     * 3. App-private Downloads fallback if SAF permission was revoked or target deleted.
     */
    fun saveToDestination(
        context: Context,
        stagedFile: File,
        desiredFileName: String,
        treeUriString: String,
        folderLabel: String
    ): SaveResult {
        val mime = guessMimeType(desiredFileName)

        // 1. Custom SAF folder (pure DocumentsContract, zero extra dependency)
        if (treeUriString.isNotBlank()) {
            val safResult = runCatching {
                val treeUri = Uri.parse(treeUriString)
                val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                val createdUri = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentDocUri,
                    mime,
                    desiredFileName
                ) ?: error("Unable to create document in selected folder")

                context.contentResolver.openOutputStream(createdUri)?.use { out ->
                    FileInputStream(stagedFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: error("Unable to open output stream for selected folder")

                stagedFile.delete()
                SaveResult(
                    locationUriOrPath = createdUri.toString(),
                    displayLocation = folderLabel.ifBlank { deriveFolderLabelFromUri(treeUriString) }
                )
            }
            if (safResult.isSuccess) return safResult.getOrThrow()
            // Fall through to app-private fallback with clear warning (never lose finished download)
            return saveToAppPrivateFallback(
                context = context,
                stagedFile = stagedFile,
                desiredFileName = desiredFileName,
                warning = "Selected folder unavailable (permission revoked or deleted). Saved to app Downloads."
            )
        }

        // 2. Default public Downloads/Plexo
        val defaultResult = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, desiredFileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Plexo")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore insert failed")
                resolver.openOutputStream(itemUri)?.use { out ->
                    FileInputStream(stagedFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: error("MediaStore output stream failed")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(itemUri, doneValues, null, null)
                stagedFile.delete()
                SaveResult(
                    locationUriOrPath = itemUri.toString(),
                    displayLocation = DEFAULT_FOLDER_LABEL
                )
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Plexo"
                )
                dir.mkdirs()
                val existing = dir.list()?.toSet() ?: emptySet()
                val finalName = makeUniqueFileName(desiredFileName, existing)
                val destFile = File(dir, finalName)
                FileInputStream(stagedFile).use { input ->
                    FileOutputStream(destFile).use { out ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                }
                stagedFile.delete()
                SaveResult(
                    locationUriOrPath = destFile.absolutePath,
                    displayLocation = DEFAULT_FOLDER_LABEL
                )
            }
        }
        if (defaultResult.isSuccess) return defaultResult.getOrThrow()

        // 3. Safe app-private fallback
        return saveToAppPrivateFallback(
            context = context,
            stagedFile = stagedFile,
            desiredFileName = desiredFileName,
            warning = "Saved to app-private Downloads folder (public Downloads unavailable)."
        )
    }

    private fun saveToAppPrivateFallback(
        context: Context,
        stagedFile: File,
        desiredFileName: String,
        warning: String
    ): SaveResult {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        dir.mkdirs()
        val existing = dir.list()?.toSet() ?: emptySet()
        val finalName = makeUniqueFileName(desiredFileName, existing)
        val destFile = File(dir, finalName)
        FileInputStream(stagedFile).use { input ->
            FileOutputStream(destFile).use { out ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        }
        stagedFile.delete()
        return SaveResult(
            locationUriOrPath = destFile.absolutePath,
            displayLocation = "App Downloads",
            fallbackWarning = warning
        )
    }
}
