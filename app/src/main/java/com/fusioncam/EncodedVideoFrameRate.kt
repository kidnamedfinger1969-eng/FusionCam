package com.fusioncam

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.util.Locale
import kotlin.math.abs

/**
 * Frame-rate measurement taken from encoded MP4 presentation timestamps.
 * This is distinct from the requested MediaRecorder target and from camera
 * sensor callback cadence.
 */
internal data class EncodedVideoFrameRateStats(
    val frameCount: Long,
    val durationUs: Long,
    val averageFramesPerSecond: Double,
    val nominalFrameRate: Int? = null
)

/** Incremental, allocation-bounded analysis of one video's sample timestamps. */
internal class EncodedVideoFrameRateAnalyzer {
    private var firstTimestampUs: Long? = null
    private var lastTimestampUs: Long? = null
    private var frameCount = 0L
    private var hasInvalidTimestampOrder = false

    fun addSampleTimestampUs(timestampUs: Long) {
        // MediaExtractor uses -1 as its end-of-stream sentinel. Other negative
        // presentation timestamps can be valid when an MP4 has a composition offset.
        if (timestampUs == -1L) return
        val previous = lastTimestampUs
        if (previous != null && timestampUs <= previous) {
            hasInvalidTimestampOrder = true
            return
        }
        if (firstTimestampUs == null) firstTimestampUs = timestampUs
        lastTimestampUs = timestampUs
        frameCount++
    }

    fun result(nominalFrameRate: Int? = null): EncodedVideoFrameRateStats? {
        if (hasInvalidTimestampOrder || frameCount < 2L) return null
        val first = firstTimestampUs ?: return null
        val last = lastTimestampUs ?: return null
        // Guard subtraction before calculating the duration. Extreme/corrupt
        // timestamp spans must be reported as unverified, not overflow into a
        // plausible-looking positive frame rate.
        if (first < 0L && last > Long.MAX_VALUE + first) return null
        val duration = last - first
        if (duration <= 0L) return null
        val fps = (frameCount - 1L).toDouble() * 1_000_000.0 / duration.toDouble()
        if (!fps.isFinite() || fps <= 0.0) return null
        return EncodedVideoFrameRateStats(
            frameCount = frameCount,
            durationUs = duration,
            averageFramesPerSecond = fps,
            nominalFrameRate = nominalFrameRate?.takeIf { it > 0 }
        )
    }
}

/**
 * Reads encoded video sample presentation timestamps from a finalized MP4.
 * Failure to inspect never discards an otherwise valid recording; callers
 * should label its encoded frame rate as unverified instead of assuming 120.
 */
internal object EncodedVideoFileInspector {
    fun inspect(file: File): EncodedVideoFrameRateStats? {
        if (!file.isFile || file.length() <= 0L) return null
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            inspectVideoTrack(extractor)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    fun inspect(context: Context, uri: Uri): EncodedVideoFrameRateStats? {
        if (uri == Uri.EMPTY) return null
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            inspectVideoTrack(extractor)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun inspectVideoTrack(extractor: MediaExtractor): EncodedVideoFrameRateStats? {
        val videoTrack = (0 until extractor.trackCount).firstOrNull { index ->
            runCatching {
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("video/") == true
            }.getOrDefault(false)
        } ?: return null

        val format = extractor.getTrackFormat(videoTrack)
        val nominalRate = if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrNull()
        } else null

        val analyzer = EncodedVideoFrameRateAnalyzer()
        extractor.selectTrack(videoTrack)
        while (extractor.sampleTrackIndex >= 0) {
            analyzer.addSampleTimestampUs(extractor.sampleTime)
            if (!extractor.advance()) break
        }
        return analyzer.result(nominalRate)
    }
}

/**
 * Human-readable verification for the frame rate actually encoded into an MP4.
 * A mismatch is reported only when the measured average is outside a modest
 * tolerance; AUTO mode reports the measured rate without comparing it to a target.
 */
internal object EncodedVideoFrameRateReport {
    fun describe(
        stats: EncodedVideoFrameRateStats?,
        requestedFrameRate: Int?
    ): String {
        val measured = stats?.averageFramesPerSecond
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: return "FPS UNVERIFIED"
        val measuredLabel = String.format(Locale.US, "%.1f", measured)
        val requested = requestedFrameRate?.takeIf { it > 0 }
        val tolerance = requested?.let { maxOf(1.0, it * 0.05) }
        return if (requested != null && tolerance != null &&
            abs(measured - requested.toDouble()) > tolerance
        ) {
            "FPS MISMATCH · requested $requested · encoded $measuredLabel FPS"
        } else {
            "ENCODED ~$measuredLabel FPS"
        }
    }
}
