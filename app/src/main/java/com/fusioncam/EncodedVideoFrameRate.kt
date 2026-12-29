package com.fusioncam

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File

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
        // Negative presentation timestamps can be valid for MP4 tracks with
        // preroll/edit offsets. The extractor checks sampleTrackIndex for EOS
        // before forwarding a sample timestamp to this analyzer.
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
            analyzer.result(nominalRate)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }
}
