package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOutputFrameRateMathTest {
    @Test
    fun measuresThirtyFramesPerSecondFromPresentationTimestamps() {
        val measured = VideoOutputFrameRateMath.averageFramesPerSecond(
            sampleCount = 301L,
            earliestPresentationTimeUs = 0L,
            latestPresentationTimeUs = 10_000_000L
        )
        assertEquals(30.0, measured!!, 0.0001)
    }

    @Test
    fun measuresTwentyFiveFramesPerSecondWithNonZeroTimestampOrigin() {
        val measured = VideoOutputFrameRateMath.averageFramesPerSecond(
            sampleCount = 251L,
            earliestPresentationTimeUs = 4_000_000L,
            latestPresentationTimeUs = 14_000_000L
        )
        assertEquals(25.0, measured!!, 0.0001)
    }

    @Test
    fun supportsNegativePresentationTimestampOrigin() {
        val measured = VideoOutputFrameRateMath.averageFramesPerSecond(
            sampleCount = 121L,
            earliestPresentationTimeUs = -500_000L,
            latestPresentationTimeUs = 3_500_000L
        )
        assertEquals(30.0, measured!!, 0.0001)
    }

    @Test
    fun rejectsTooFewSamplesInvalidSpanAndImplausibleRate() {
        assertNull(VideoOutputFrameRateMath.averageFramesPerSecond(1L, 0L, 1_000_000L))
        assertNull(VideoOutputFrameRateMath.averageFramesPerSecond(30L, 1_000L, 1_000L))
        assertNull(VideoOutputFrameRateMath.averageFramesPerSecond(30L, 2_000L, 1_000L))
        assertNull(VideoOutputFrameRateMath.averageFramesPerSecond(100_000L, 0L, 1L))
    }

    @Test
    fun flagsARealFixedFrameRateMismatch() {
        val stats = VideoOutputFrameRateStats(
            averageFramesPerSecond = 24.0,
            sampleCount = 240L,
            inspectedSpanUs = 9_958_333L,
            fullTrackInspected = true
        )
        val report = VideoOutputFrameRateMath.describe(stats, requestedFrameRate = 30)
        assertTrue(report.contains("FPS MISMATCH"))
        assertTrue(report.contains("requested 30"))
        assertTrue(report.contains("encoded 24.0 FPS"))
    }

    @Test
    fun toleratesSmallEncoderCadenceVariation() {
        val stats = VideoOutputFrameRateStats(
            averageFramesPerSecond = 29.8,
            sampleCount = 298L,
            inspectedSpanUs = 9_966_443L,
            fullTrackInspected = true
        )
        val report = VideoOutputFrameRateMath.describe(stats, requestedFrameRate = 30)
        assertFalse(report.contains("MISMATCH"))
        assertTrue(report.contains("29.8 FPS measured"))
    }

    @Test
    fun clearlyLabelsCappedFrameScansAsSamplesRatherThanWholeFileMeasurements() {
        val stats = VideoOutputFrameRateStats(
            averageFramesPerSecond = 59.9,
            sampleCount = VideoOutputFrameRateInspector.MAX_SAMPLES_TO_INSPECT,
            inspectedSpanUs = 4_175_000_000L,
            fullTrackInspected = false
        )
        val report = VideoOutputFrameRateMath.describe(stats, requestedFrameRate = 60)
        assertTrue(report.contains("59.9 FPS sampled"))
        assertTrue(report.contains("first 250000 video frames"))
    }
}
