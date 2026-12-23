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
        val movingFrame = ByteArray(24 * 18) { 35 }
        for (index in 0 until movingFrame.size / 4) {
            movingFrame[index] = 235.toByte()
        }
        val movingDarkScene = analyzer.analyze(movingFrame)

        assertEquals(OfflineSceneKind.LOW_LIGHT_MOTION, movingDarkScene.sceneKind)
        assertTrue(movingDarkScene.motionScore > 0.22)
        assertTrue(movingDarkScene.recommendedExposureEv <= 0.35f)
    }

    @Test
    fun globalBrightnessShiftIsNotMistakenForSubjectMotion() {
        val analyzer = OfflineSceneAnalyzer()
        val original = ByteArray(24 * 18) { index ->
            (35 + (index % 24) * 6).toByte()
        }
        analyzer.analyze(original)

        val brighter = ByteArray(original.size) { index ->
            ((original[index].toInt() and 0xFF) + 45).toByte()
        }
        val reading = analyzer.analyze(brighter)

        assertTrue(
            "A uniform exposure/lighting change should not look like subject motion",
            reading.motionScore < 0.01
        )
    }

    @Test
    fun localizedMovingSubjectStillProducesMotionSignal() {
        val analyzer = OfflineSceneAnalyzer()
        val stationaryScene = ByteArray(24 * 18) { 35 }
        analyzer.analyze(stationaryScene)

        val subjectMoved = stationaryScene.copyOf()
        for (index in 0 until subjectMoved.size / 4) {
            subjectMoved[index] = 235.toByte()
        }
        val reading = analyzer.analyze(subjectMoved)

        assertEquals(OfflineSceneKind.LOW_LIGHT_MOTION, reading.sceneKind)
        assertTrue(reading.motionScore > 0.22)
    }

    @Test
    fun backlitDarkCentreReceivesSubjectBiasedPositiveExposure() {
        val samples = ByteArray(24 * 18) { 245.toByte() }
        for (row in 5..12) {
            for (column in 7..16) {
                samples[row * 24 + column] = 40
            }
        }

        val reading = OfflineSceneAnalyzer().analyze(samples)

        assertEquals(OfflineSceneKind.BACKLIT, reading.sceneKind)
        assertTrue(reading.highlightFraction > 0.75)
        // Subject metering lifts the centre, while highlight protection keeps
        // the requested compensation deliberately below the unprotected value.
        assertTrue(reading.recommendedExposureEv > 0.3f)
        assertTrue(reading.recommendedExposureEv < 1.0f)
    }

    @Test
    fun brightCentreAgainstDarkEdgesIsNotClassifiedAsBacklit() {
        val samples = ByteArray(24 * 18) { 35 }
        for (row in 5..12) {
            for (column in 7..16) {
                samples[row * 24 + column] = 210.toByte()
            }
        }

        val reading = OfflineSceneAnalyzer().analyze(samples)

        assertTrue(reading.sceneKind != OfflineSceneKind.BACKLIT)
    }

    @Test
    fun motionSceneAdaptsExposureRecommendationFasterThanStaticScene() {
        val firstFrame = ByteArray(24 * 18) { 118 }
        val changedFrame = ByteArray(24 * 18) { 35 }
        for (index in 0 until changedFrame.size / 4) {
            changedFrame[index] = 235.toByte()
        }

        val movingAnalyzer = OfflineSceneAnalyzer()
        movingAnalyzer.analyze(firstFrame)
        val movingReading = movingAnalyzer.analyze(changedFrame)

        val targetEv = (
            kotlin.math.ln(118.0 / 85.0) / kotlin.math.ln(2.0) * 0.68 - 0.4
        ).toFloat()
        val slowFilteredEv = targetEv * 0.28f

        assertTrue(movingReading.motionScore >= 0.22)
        assertTrue(
            "Motion should move the recommendation farther toward its target than the static filter",
            movingReading.recommendedExposureEv < slowFilteredEv
        )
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
