package com.fusioncam

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File

/** Dimensions read from the finalized encoded MP4 track, not the requested camera setting. */
internal data class VideoDimensions(val width: Int, val height: Int) {
    fun describe(): String = "$width×$height"
}

internal object VideoOutputResolutionInspector {
    fun readFromFile(file: File): VideoDimensions? {
        if (!file.isFile || file.length() <= 0L) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            readDimensions(retriever)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun readFromUri(context: Context, uri: Uri): VideoDimensions? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            readDimensions(retriever)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }


    /**
     * Describes dimensions read from the finalized file. When the encoder
     * output differs from the capability-selected request, keep the real
     * dimensions visible and show the requested dimensions for comparison.
     */
    fun describeActualResolution(
        requested: VideoDimensions?,
        actual: VideoDimensions?
    ): String = when {
        actual == null -> "RESOLUTION UNVERIFIED"
        requested == null -> actual.describe()
        matches(requested, actual) -> actual.describe()
        else -> "${actual.describe()} (requested ${requested.describe()})"
    }

    fun matches(expected: VideoDimensions, actual: VideoDimensions): Boolean {
        if (expected.width <= 0 || expected.height <= 0 ||
            actual.width <= 0 || actual.height <= 0
        ) return false
        return (expected.width == actual.width && expected.height == actual.height) ||
            (expected.width == actual.height && expected.height == actual.width)
    }

    private fun readDimensions(retriever: MediaMetadataRetriever): VideoDimensions? {
        val width = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
        )?.toIntOrNull() ?: return null
        val height = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
        )?.toIntOrNull() ?: return null
        return VideoDimensions(width, height).takeIf { it.width > 0 && it.height > 0 }
    }
}
