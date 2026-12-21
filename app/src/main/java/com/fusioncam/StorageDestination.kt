package com.fusioncam

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException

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
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, MODE_INTERNAL)
            .apply()
    }

    fun setExternal(context: Context, treeUri: Uri) {
        require(DocumentsContract.isTreeUri(treeUri)) {
            "A removable-storage folder must be selected."
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, MODE_EXTERNAL)
            .putString(KEY_TREE_URI, treeUri.toString())
            .apply()
    }

    fun clearExternal(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_TREE_URI)
            .putString(KEY_MODE, MODE_INTERNAL)
            .apply()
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
        return try {
            val root = DocumentFile.fromTreeUri(context, selectedTree) ?: return false
            if (!root.canWrite()) return false
            var folder = root
            relativeFolder.split('/').filter { it.isNotBlank() }.forEach { segment ->
                folder = folder.findFile(segment)?.takeIf { it.isDirectory }
                    ?: folder.createDirectory(segment)
                    ?: throw IOException("Could not create folder $segment")
            }
            folder.findFile(displayName)?.delete()
            val target = folder.createFile(mimeType, displayName)
                ?: throw IOException("Could not create destination file")
            val output = context.contentResolver.openOutputStream(target.uri, "w")
                ?: throw IOException("Could not open destination file")
            output.use { destination ->
                source.inputStream().use { input -> input.copyTo(destination) }
            }
            if (!source.delete()) source.deleteOnExit()
            true
        } catch (_: Exception) {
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
                folder.findFile(displayName)?.delete()
                val target = folder.createFile(mimeType, displayName)
                    ?: throw IOException("Could not create $displayName")
                created += target
                val input = resolver.openInputStream(sourceUri)
                    ?: throw IOException("Could not read completed capture.")
                val output = resolver.openOutputStream(target.uri, "w")
                    ?: throw IOException("Could not write completed capture.")
                input.use { source -> output.use { destination -> source.copyTo(destination) } }
            }
            sources.forEach { (sourceUri, _, _) -> resolver.delete(sourceUri, null, null) }
            true
        } catch (_: Exception) {
            created.forEach { runCatching { it.delete() } }
            false
        }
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
