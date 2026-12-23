package com.fusioncam

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import java.util.Locale

/** Container metadata read from the finalized encoded video, not requested settings. */
internal data class VideoOutputMetadata(
    val durationMs: Long?,
    val averageBitrateBitsPerSecond: Long?
) {
    fun describe(): String {
        val parts = mutableListOf<String>()
        averageBitrateBitsPerSecond?.takeIf { it > 0L }?.let {
            parts += String.format(Locale.US, "%.1f Mbps average", it / 1_000_000.0)
        }
        durationMs?.takeIf { it > 0L }?.let {
            parts += String.format(Locale.US, "%.1f s", it / 1000.0)
        }
        return parts.joinToString(" · ")
    }
}

/**
 * Reads the finalized MP4's reported average bitrate and duration.
 * These measurements help detect unexpected encoder output; bitrate alone is
 * not a measure of visual quality and is never presented as one.
 */
internal object VideoOutputMetadataInspector {
    fun readFromFile(file: File): VideoOutputMetadata? {
        if (!file.isFile || file.length() <= 0L) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            readMetadata(retriever)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun readFromUri(context: Context, uri: Uri): VideoOutputMetadata? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            readMetadata(retriever)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun readMetadata(retriever: MediaMetadataRetriever): VideoOutputMetadata? {
        val duration = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_DURATION
        )?.toLongOrNull()?.takeIf { it > 0L }
        val bitrate = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_BITRATE
        )?.toLongOrNull()?.takeIf { it > 0L }
        if (duration == null && bitrate == null) return null
        return VideoOutputMetadata(duration, bitrate)
    }
}
