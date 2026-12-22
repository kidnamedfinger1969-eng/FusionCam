package com.fusioncam

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Persists the user's storage destination choice.
 *
 * INTERNAL uses FusionCam's existing MediaStore destinations.
 * EXTERNAL uses a user-authorized removable-storage document tree.
 * Actual capture writers must use the selected destination before reporting
 * that a capture has been saved.
 */
internal object StorageDestination {
    const val MODE_INTERNAL = "internal"
    const val MODE_EXTERNAL = "external"

    private const val PREFS = "camera_settings"
    private const val KEY_MODE = "storage_destination"
    private const val KEY_TREE_URI = "external_storage_tree_uri"

    fun mode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, MODE_INTERNAL)
            ?.takeIf { it == MODE_EXTERNAL } ?: MODE_INTERNAL

    fun treeUri(context: Context): Uri? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TREE_URI, null) ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val hasPermission = context.contentResolver.persistedUriPermissions
            .any { it.uri == uri && it.isWritePermission }
        return uri.takeIf { hasPermission }
    }

    fun setInternal(context: Context) {
        // Switching back to internal storage should also revoke the app's
        // persisted access to the previously selected removable folder.
        releaseTreePermission(context, treeUri(context))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_TREE_URI)
            .putString(KEY_MODE, MODE_INTERNAL)
            .apply()
    }

    fun setExternal(context: Context, treeUri: Uri) {
        require(DocumentsContract.isTreeUri(treeUri)) {
            "A removable-storage folder must be selected."
        }
        val previousUri = treeUri(context)
        if (previousUri != treeUri) releaseTreePermission(context, previousUri)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, MODE_EXTERNAL)
            .putString(KEY_TREE_URI, treeUri.toString())
            .apply()
    }

    fun clearExternal(context: Context) = setInternal(context)

    private fun releaseTreePermission(context: Context, uri: Uri?) {
        if (uri == null) return
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, flags) }
    }

    /**
     * Publishes a completed temporary camera file into the selected SAF tree.
     * The source is deleted only after the destination stream has been written.
     */
    fun copyCaptureToExternal(
        context: Context,
        source: File,
        relativeFolder: String,
        displayName: String,
        mimeType: String
    ): Boolean {
        if (!source.isFile || source.length() <= 0L) return false
        val selectedTree = treeUri(context) ?: return false
        var createdTarget: DocumentFile? = null
        return try {
            val root = DocumentFile.fromTreeUri(context, selectedTree) ?: return false
            if (!root.canWrite()) return false
            var folder = root
            relativeFolder.split('/').filter { it.isNotBlank() }.forEach { segment ->
                folder = folder.findFile(segment)?.takeIf { it.isDirectory }
                    ?: folder.createDirectory(segment)
                    ?: throw IOException("Could not create folder $segment")
            }
            val target = createUniqueFile(folder, mimeType, displayName)
            createdTarget = target
            val copiedBytes = context.contentResolver.openOutputStream(target.uri, "w")
                ?.use { destination ->
                    source.inputStream().use { input -> input.copyTo(destination) }
                } ?: throw IOException("Could not open destination file")
            val reportedLength = target.length()
            if (!isVerifiedCaptureCopy(copiedBytes, source.length(), reportedLength)) {
                throw IOException("External copy verification failed")
            }
            if (!source.delete()) source.deleteOnExit()
            true
        } catch (_: Exception) {
            createdTarget?.let { runCatching { it.delete() } }
            false
        }
    }

    /**
     * Moves a matched RAW DNG + JPEG pair into the selected removable folder.
     * Both destination files are rolled back if either copy fails.
     */
    fun copyMediaPairToExternal(
        context: Context,
        dngUri: Uri,
        jpegUri: Uri
    ): Boolean {
        val selectedTree = treeUri(context) ?: return false
        val resolver = context.contentResolver
        val created = mutableListOf<DocumentFile>()
        val sources = listOf(
            Triple(dngUri, "Pictures/FusionCam/RAW", "image/x-adobe-dng"),
            Triple(jpegUri, "Pictures/FusionCam/RAW+JPEG", "image/jpeg")
        )
        return try {
            // Preflight the complete pair before creating anything on removable
            // storage. A missing or known-empty source must not leave a partial
            // destination tree even temporarily.
            sources.forEach { (sourceUri, _, _) ->
                val descriptor = resolver.openAssetFileDescriptor(sourceUri, "r")
                    ?: throw IOException("A RAW pair source is unavailable.")
                val reportedBytes = descriptor.use { it.length }
                val firstByte = resolver.openInputStream(sourceUri)?.use { it.read() }
                    ?: throw IOException("A RAW pair source cannot be opened.")
                if (!isAvailableCaptureSource(reportedBytes, firstByte)) {
                    throw IOException("A RAW pair source is empty.")
                }
            }
            val root = DocumentFile.fromTreeUri(context, selectedTree)
                ?: throw IOException("Selected storage folder is unavailable.")
            if (!root.canWrite()) throw IOException("Selected storage is not writable.")
            for ((sourceUri, relativeFolder, mimeType) in sources) {
                val displayName = resolver.query(
                    sourceUri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: throw IOException("Could not read capture filename.")
                var folder = root
                relativeFolder.split('/').filter { it.isNotBlank() }.forEach { segment ->
                    folder = folder.findFile(segment)?.takeIf { it.isDirectory }
                        ?: folder.createDirectory(segment)
                        ?: throw IOException("Could not create folder $segment")
                }
                val target = createUniqueFile(folder, mimeType, displayName)
                created += target
                val expectedBytes = resolver.openAssetFileDescriptor(sourceUri, "r")
                    ?.use { it.length } ?: -1L
                val input = resolver.openInputStream(sourceUri)
                    ?: throw IOException("Could not read completed capture.")
                val output = resolver.openOutputStream(target.uri, "w")
                    ?: throw IOException("Could not write completed capture.")
                val copiedBytes = input.use { source ->
                    output.use { destination -> source.copyTo(destination) }
                }
                if (!isVerifiedCaptureCopy(copiedBytes, expectedBytes, target.length())) {
                    throw IOException("External copy verification failed for $displayName")
                }
            }
            // Both external files are now complete and verified. Source deletion is
            // best-effort: SAF providers can reject deletion independently, and
            // rolling back the verified pair after deleting only one source could
            // destroy the user's only remaining copy of that first capture.
            sources.forEach { (sourceUri, _, _) ->
                runCatching { resolver.delete(sourceUri, null, null) }
            }
            true
        } catch (_: Exception) {
            created.forEach { runCatching { it.delete() } }
            false
        }
    }

    /**
     * Never deletes an existing user file to resolve a name collision. Keep the
     * original extension and choose the first available numbered filename.
     */
    private fun createUniqueFile(
        folder: DocumentFile,
        mimeType: String,
        requestedName: String
    ): DocumentFile {
        val candidate = nextAvailableCaptureName(requestedName) { name ->
            folder.findFile(name) != null
        }
        return folder.createFile(mimeType, candidate)
            ?: throw IOException("Could not create $candidate")
    }

    fun displayName(context: Context): String {
        if (mode(context) == MODE_INTERNAL) return "Internal storage"
        val uri = treeUri(context) ?: return "External storage unavailable"
        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return "External storage"
        val volume = documentId.substringBefore(':')
        return when {
            volume.equals("primary", ignoreCase = true) -> "External folder on internal storage"
            volume.equals("home", ignoreCase = true) -> "External folder"
            else -> "External storage ($volume)"
        }
    }
}

/**
 * Returns a collision-free capture filename without ever replacing an existing
 * file. The extension remains intact so media scanners and gallery apps can
 * continue to identify the file type.
 */
internal fun nextAvailableCaptureName(
    requestedName: String,
    nameExists: (String) -> Boolean
): String {
    val dot = requestedName.lastIndexOf('.')
    val base = if (dot > 0) requestedName.substring(0, dot) else requestedName
    val extension = if (dot > 0) requestedName.substring(dot) else ""
    var candidate = requestedName
    var suffix = 1
    while (nameExists(candidate)) {
        candidate = "$base ($suffix)$extension"
        suffix++
    }
    return candidate
}


/**
 * A successful stream open is not proof that a media file was copied.
 * Reject empty transfers and enforce the source length when known. SAF
 * providers commonly report zero when destination length is unsupported,
 * so only a positive reported destination length can be compared reliably.
 */
internal fun isVerifiedCaptureCopy(
    copiedBytes: Long,
    expectedBytes: Long,
    reportedDestinationBytes: Long
): Boolean {
    if (copiedBytes <= 0L) return false
    if (expectedBytes >= 0L && copiedBytes != expectedBytes) return false
    return reportedDestinationBytes <= 0L || reportedDestinationBytes == copiedBytes
}


/** A negative provider length means unknown; zero means definitely empty. */
internal fun isAvailableCaptureSource(reportedBytes: Long, firstByte: Int): Boolean =
    reportedBytes != 0L && firstByte >= 0


/** Millisecond precision prevents rapid captures from reusing the same display name. */
internal fun formatCaptureTimestamp(
    timestampMillis: Long,
    timeZone: TimeZone = TimeZone.getDefault()
): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).apply {
    this.timeZone = timeZone
}.format(Date(timestampMillis))
