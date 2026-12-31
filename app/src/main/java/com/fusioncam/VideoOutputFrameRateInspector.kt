package com.fusioncam

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import kotlin.math.abs

/**
 * Measures average presentation cadence from the finalized encoded video track.
 * It counts encoded video samples and their presentation timestamps; it does not
 * reuse the requested CameraX frame rate or the encoder's target setting.
 */
internal data class VideoOutputFrameRateStats(
    val averageFramesPerSecond: Double,
    val sampleCount: Long,
    val inspectedSpanUs: Long,
    val fullTrackInspected: Boolean
)

internal object VideoOutputFrameRateMath {
    fun averageFramesPerSecond(
        sampleCount: Long,
        earliestPresentationTimeUs: Long,
        latestPresentationTimeUs: Long
    ): Double? {
        if (sampleCount < 2L || latestPresentationTimeUs <= earliestPresentationTimeUs) return null
        val spanUs = latestPresentationTimeUs.toDouble() - earliestPresentationTimeUs.toDouble()
        if (!spanUs.isFinite() || spanUs <= 0.0) return null
        val fps = (sampleCount - 1L).toDouble() * 1_000_000.0 / spanUs
        return fps.takeIf { it.isFinite() && it in 0.1..1_000.0 }
    }

    fun describe(
        stats: VideoOutputFrameRateStats,
        requestedFrameRate: Int
    ): String {
        val measured = String.format(java.util.Locale.US, "%.1f", stats.averageFramesPerSecond)
        val requestedMismatch = requestedFrameRate > 0 &&
            abs(stats.averageFramesPerSecond - requestedFrameRate.toDouble()) >
            maxOf(1.0, requestedFrameRate * 0.04)
        return when {
            requestedMismatch ->
                "FPS MISMATCH · requested $requestedFrameRate, encoded $measured FPS" +
                    if (stats.fullTrackInspected) "" else " · partial track sample"
            stats.fullTrackInspected -> "$measured FPS measured"
            else -> "$measured FPS sampled · first ${stats.sampleCount} video frames"
        }
    }
}

/**
 * Bounded scan of the video track's presentation timestamps. MediaExtractor
 * exposes sample PTS without requiring the compressed frame payload to be
 * decoded. A long recording is capped so post-record verification stays finite.
 */
internal object VideoOutputFrameRateInspector {
    const val MAX_SAMPLES_TO_INSPECT = 250_000L

    fun readFromFile(file: File): VideoOutputFrameRateStats? {
        if (!file.isFile || file.length() <= 0L) return null
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            inspectSelectedVideoTrack(extractor)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    fun readFromUri(context: Context, uri: Uri): VideoOutputFrameRateStats? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            inspectSelectedVideoTrack(extractor)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun inspectSelectedVideoTrack(
        extractor: MediaExtractor
    ): VideoOutputFrameRateStats? {
        val videoTrackIndex = (0 until extractor.trackCount).firstOrNull { index ->
            runCatching {
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("video/") == true
            }.getOrDefault(false)
        } ?: return null
        extractor.selectTrack(videoTrackIndex)

        var sampleCount = 0L
        var earliestPtsUs = Long.MAX_VALUE
        var latestPtsUs = Long.MIN_VALUE
        var fullTrackInspected = false

        while (sampleCount < MAX_SAMPLES_TO_INSPECT) {
            val currentTrackIndex = extractor.sampleTrackIndex
            if (currentTrackIndex < 0) {
                fullTrackInspected = true
                break
            }
            // A negative PTS can be valid for a stream with preroll/edit offsets;
            // the selected-track index, not timestamp sign, marks end-of-track.
            val presentationTimeUs = extractor.sampleTime
            sampleCount++
            if (presentationTimeUs < earliestPtsUs) earliestPtsUs = presentationTimeUs
            if (presentationTimeUs > latestPtsUs) latestPtsUs = presentationTimeUs
            if (!extractor.advance()) {
                fullTrackInspected = true
                break
            }
        }

        if (!fullTrackInspected && extractor.sampleTrackIndex < 0) {
            fullTrackInspected = true
        }
        val spanUs = if (latestPtsUs > earliestPtsUs) latestPtsUs - earliestPtsUs else 0L
        val average = VideoOutputFrameRateMath.averageFramesPerSecond(
            sampleCount, earliestPtsUs, latestPtsUs
        ) ?: return null
        return VideoOutputFrameRateStats(
            averageFramesPerSecond = average,
            sampleCount = sampleCount,
            inspectedSpanUs = spanUs,
            fullTrackInspected = fullTrackInspected
        )
    }
}
