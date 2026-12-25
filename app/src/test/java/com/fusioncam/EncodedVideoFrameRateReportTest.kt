package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class EncodedVideoFrameRateReportTest {
    @Test
    fun reportsMeasuredRateForAutomaticModeWithoutAssumingThirtyFps() {
        val stats = EncodedVideoFrameRateStats(
            frameCount = 300,
            durationUs = 10_010_000L,
            averageFramesPerSecond = 29.97
        )
        assertEquals(
            "ENCODED ~30.0 FPS",
            EncodedVideoFrameRateReport.describe(stats, requestedFrameRate = null)
        )
    }

    @Test
    fun acceptsNormalTimestampRoundingForRequestedFixedRate() {
        val stats = EncodedVideoFrameRateStats(
            frameCount = 300,
            durationUs = 9_976_000L,
            averageFramesPerSecond = 29.97
        )
        assertEquals(
            "ENCODED ~30.0 FPS",
            EncodedVideoFrameRateReport.describe(stats, requestedFrameRate = 30)
        )
    }

    @Test
    fun identifiesEncodedRateThatMissesTheRequestedFixedRate() {
        val stats = EncodedVideoFrameRateStats(
            frameCount = 240,
            durationUs = 9_960_000L,
            averageFramesPerSecond = 24.0
        )
        assertEquals(
            "FPS MISMATCH · requested 30 · encoded 24.0 FPS",
            EncodedVideoFrameRateReport.describe(stats, requestedFrameRate = 30)
        )
    }

    @Test
    fun labelsUnavailableOrInvalidMeasurementsAsUnverified() {
        assertEquals(
            "FPS UNVERIFIED",
            EncodedVideoFrameRateReport.describe(null, requestedFrameRate = 30)
        )
        val invalid = EncodedVideoFrameRateStats(
            frameCount = 0,
            durationUs = 0,
            averageFramesPerSecond = Double.NaN
        )
        assertEquals(
            "FPS UNVERIFIED",
            EncodedVideoFrameRateReport.describe(invalid, requestedFrameRate = null)
        )
    }

    @Test
    fun ignoresNonPositiveRequestedRateInsteadOfReportingFalseMismatch() {
        val stats = EncodedVideoFrameRateStats(
            frameCount = 300,
            durationUs = 10_010_000L,
            averageFramesPerSecond = 29.97
        )
        assertEquals(
            "ENCODED ~30.0 FPS",
            EncodedVideoFrameRateReport.describe(stats, requestedFrameRate = 0)
        )
    }
}
