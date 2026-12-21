package com.fusioncam

import android.content.Context
import android.net.Uri

internal data class PendingRawPair(val dngUri: Uri, val jpegUri: Uri)

/**
 * Persists failed external RAW-pair copies so they can be retried after the
 * app is closed or the phone restarts. Entries are removed only after both
 * external files have been copied and verified.
 */
internal object PendingRawPairStore {
    private const val PREFS = "pending_raw_pairs"
    private const val KEY_PAIRS = "pairs"
    private const val SEPARATOR = "\n"

    fun all(context: Context): List<PendingRawPair> {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_PAIRS, emptySet())?.toSet().orEmpty()
        return encoded.mapNotNull(::decode).sortedBy { it.dngUri.toString() }
    }

    fun add(context: Context, dngUri: Uri, jpegUri: Uri) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val entries = prefs.getStringSet(KEY_PAIRS, emptySet())?.toMutableSet() ?: mutableSetOf()
        encode(dngUri, jpegUri)?.let { entries.add(it) }
        prefs.edit().putStringSet(KEY_PAIRS, entries).apply()
    }

    fun remove(context: Context, pair: PendingRawPair) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val entries = prefs.getStringSet(KEY_PAIRS, emptySet())?.toMutableSet() ?: return
        encode(pair.dngUri, pair.jpegUri)?.let { entries.remove(it) }
        prefs.edit().putStringSet(KEY_PAIRS, entries).apply()
    }

    internal fun encode(dngUri: Uri, jpegUri: Uri): String? {
        val dng = dngUri.toString()
        val jpeg = jpegUri.toString()
        if (dng.isBlank() || jpeg.isBlank() || dng.contains(SEPARATOR) || jpeg.contains(SEPARATOR)) return null
        return dng + SEPARATOR + jpeg
    }

    internal fun decode(value: String): PendingRawPair? {
        val separator = value.indexOf(SEPARATOR)
        if (separator <= 0 || separator == value.lastIndex) return null
        val dng = Uri.parse(value.substring(0, separator))
        val jpeg = Uri.parse(value.substring(separator + 1))
        if (dng.scheme.isNullOrBlank() || jpeg.scheme.isNullOrBlank()) return null
        return PendingRawPair(dng, jpeg)
    }
}
