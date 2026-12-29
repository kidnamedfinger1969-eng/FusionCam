package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EncodedVideoFrameRateAnalyzerTest {

    @Test
    fun measures120FpsFromEncodedPresentationTimestamps() {
        val analyzer = EncodedVideoFrameRateAnalyzer()
        repeat(120) { index ->
            analyzer.addSampleTimestampUs(index * 1_000_000L / 120L)
        }

        val result = analyzer.result(nominalFrameRate = 120)
        assertEquals(120L, result?.frameCount)
        assertEquals(120, result?.nominalFrameRate)
        assertEquals(120.0, result!!.averageFramesPerSecond, 0.1)
    }

    @Test
    fun distinguishes114FpsEncodedOutputFrom120FpsTarget() {
        val analyzer = EncodedVideoFrameRateAnalyzer()
        repeat(114) { index ->
            analyzer.addSampleTimestampUs(index * 1_000_000L / 114L)
        }

        val result = analyzer.result(nominalFrameRate = 120)
        assertEquals(114L, result?.frameCount)
        assertEquals(120, result?.nominalFrameRate)
        assertEquals(114.0, result!!.averageFramesPerSecond, 0.1)
    }

    @Test
    fun rejectsDuplicateOrRegressingPresentationTimestamps() {
        val duplicate = EncodedVideoFrameRateAnalyzer().apply {
            addSampleTimestampUs(0L)
            addSampleTimestampUs(8_333L)
            addSampleTimestampUs(8_333L)
            addSampleTimestampUs(16_666L)
        }
        val regressing = EncodedVideoFrameRateAnalyzer().apply {
            addSampleTimestampUs(0L)
            addSampleTimestampUs(16_666L)
            addSampleTimestampUs(8_333L)
            addSampleTimestampUs(24_999L)
        }

        assertNull(duplicate.result())
        assertNull(regressing.result())
    }

    @Test
    fun requiresAtLeastTwoValidSamples() {
        assertNull(EncodedVideoFrameRateAnalyzer().result())
        val oneFrame = EncodedVideoFrameRateAnalyzer().apply {
            addSampleTimestampUs(0L)
        }
        assertNull(oneFrame.result())
    }

    @Test
    fun supportsNegativePresentationTimestampOrigin() {
        val analyzer = EncodedVideoFrameRateAnalyzer()
        repeat(120) { index ->
            analyzer.addSampleTimestampUs(-500_000L + index * 1_000_000L / 120L)
        }

        val result = analyzer.result(nominalFrameRate = 120)
        assertEquals(120L, result?.frameCount)
        assertEquals(120, result?.nominalFrameRate)
        assertEquals(120.0, result!!.averageFramesPerSecond, 0.1)
    }

    @Test
    fun stillRejectsRegressingNegativePresentationTimestamps() {
        val analyzer = EncodedVideoFrameRateAnalyzer().apply {
            addSampleTimestampUs(-20_000L)
            addSampleTimestampUs(-10_000L)
            addSampleTimestampUs(-15_000L)
            addSampleTimestampUs(0L)
        }
        assertNull(analyzer.result())
    }
}
