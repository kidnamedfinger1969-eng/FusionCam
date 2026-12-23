package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSceneAnalyzerTest {
    @Test
    fun darkSceneRequestsPositiveExposureCompensation() {
        val reading = OfflineSceneAnalyzer().analyze(ByteArray(24 * 18) { 34 })

        assertEquals(OfflineSceneKind.LOW_LIGHT, reading.sceneKind)
        assertTrue(reading.recommendedExposureEv > 0.8f)
    }

    @Test
    fun brightSceneRequestsNegativeExposureCompensation() {
        val reading = OfflineSceneAnalyzer().analyze(ByteArray(24 * 18) { 225.toByte() })

        assertEquals(OfflineSceneKind.BRIGHT, reading.sceneKind)
        assertTrue(reading.recommendedExposureEv < -0.4f)
    }

    @Test
    fun clippedHighlightsReceiveAdditionalProtection() {
        val analyzer = OfflineSceneAnalyzer()
        val ordinaryBright = analyzer.analyze(ByteArray(24 * 18) { 205.toByte() })
        val clipped = OfflineSceneAnalyzer().analyze(ByteArray(24 * 18) { 250.toByte() })

        assertTrue(clipped.highlightFraction > 0.9)
        assertTrue(clipped.recommendedExposureEv < ordinaryBright.recommendedExposureEv)
    }

    @Test
    fun motionLimitsPositiveCompensationInLowLight() {
        val analyzer = OfflineSceneAnalyzer()
        analyzer.analyze(ByteArray(24 * 18) { 120 })
        val movingDarkScene = analyzer.analyze(ByteArray(24 * 18) { 35 })

        assertEquals(OfflineSceneKind.LOW_LIGHT_MOTION, movingDarkScene.sceneKind)
        assertTrue(movingDarkScene.motionScore > 0.22)
        assertTrue(movingDarkScene.recommendedExposureEv <= 0.35f)
    }

    @Test
    fun midtoneSceneStaysNearZero() {
        val reading = OfflineSceneAnalyzer().analyze(ByteArray(24 * 18) { 118 })

        assertEquals(OfflineSceneKind.BALANCED, reading.sceneKind)
        assertEquals(0f, reading.recommendedExposureEv, 0.001f)
    }

    @Test
    fun resetClearsMotionAndExposureHistory() {
        val analyzer = OfflineSceneAnalyzer()
        analyzer.analyze(ByteArray(24 * 18) { 25 })
        analyzer.reset()
        val reading = analyzer.analyze(ByteArray(24 * 18) { 25 })

        assertEquals(0.0, reading.motionScore, 0.0)
        assertTrue(reading.recommendedExposureEv > 0.8f)
    }
}
