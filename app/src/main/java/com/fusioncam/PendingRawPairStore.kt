package com.fusioncam

import android.content.Context
import android.net.Uri

internal data class PendingRawPair(val dngUri: Uri, val jpegUri: Uri)
internal data class EncodedPendingRawPair(val dngUri: String, val jpegUri: String)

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
        return encoded.mapNotNull(::decode).map {
            PendingRawPair(Uri.parse(it.dngUri), Uri.parse(it.jpegUri))
        }.sortedBy { it.dngUri.toString() }
    }

    fun add(context: Context, dngUri: Uri, jpegUri: Uri) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val entries = prefs.getStringSet(KEY_PAIRS, emptySet())?.toMutableSet() ?: mutableSetOf()
        encode(dngUri.toString(), jpegUri.toString())?.let { entries.add(it) }
        prefs.edit().putStringSet(KEY_PAIRS, entries).apply()
    }

    fun remove(context: Context, pair: PendingRawPair) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val entries = prefs.getStringSet(KEY_PAIRS, emptySet())?.toMutableSet() ?: return
        encode(pair.dngUri.toString(), pair.jpegUri.toString())?.let { entries.remove(it) }
        prefs.edit().putStringSet(KEY_PAIRS, entries).apply()
    }

    internal fun encode(dngUri: String, jpegUri: String): String? {
        if (dngUri.isBlank() || jpegUri.isBlank() ||
            dngUri.contains(SEPARATOR) || jpegUri.contains(SEPARATOR) ||
            !hasUriScheme(dngUri) || !hasUriScheme(jpegUri)
        ) return null
        return dngUri + SEPARATOR + jpegUri
    }

    internal fun decode(value: String): EncodedPendingRawPair? {
        val separator = value.indexOf(SEPARATOR)
        if (separator <= 0 || separator == value.lastIndex) return null
        val dng = value.substring(0, separator)
        val jpeg = value.substring(separator + 1)
        // Encoded records contain exactly one delimiter. A second delimiter
        // must not be accepted as part of an otherwise valid JPEG URI.
        if (jpeg.contains(SEPARATOR) || !hasUriScheme(dng) || !hasUriScheme(jpeg)) return null
        return EncodedPendingRawPair(dng, jpeg)
    }

    private fun hasUriScheme(value: String): Boolean {
        val colon = value.indexOf(':')
        return colon > 0 && value.substring(0, colon).matches(Regex("[A-Za-z][A-Za-z0-9+.-]*"))
    }
}
