package com.fusioncam

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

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
