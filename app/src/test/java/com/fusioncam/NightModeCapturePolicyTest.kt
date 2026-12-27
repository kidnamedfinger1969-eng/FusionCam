package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightModeCapturePolicyTest {
    @Test
    fun abortsForFreshMotionAtOrAboveThreshold() {
        assertTrue(NightModeCapturePolicy.shouldAbortForMotion(0.48, 0L))
        assertTrue(NightModeCapturePolicy.shouldAbortForMotion(0.72, 800L))
        assertTrue(
            NightModeCapturePolicy.shouldAbortForMotion(
                0.48,
                NightModeCapturePolicy.MAX_SCENE_READING_AGE_MS
            )
        )
    }

    @Test
    fun allowsStillOrLowMotionScenes() {
        assertFalse(NightModeCapturePolicy.shouldAbortForMotion(0f, 0L))
        assertFalse(NightModeCapturePolicy.shouldAbortForMotion(0.479, 500L))
    }

    @Test
    fun ignoresMissingOrNonFiniteMotionScores() {
        assertFalse(NightModeCapturePolicy.shouldAbortForMotion(null, 100L))
        assertFalse(NightModeCapturePolicy.shouldAbortForMotion(Double.NaN, 100L))
        assertFalse(NightModeCapturePolicy.shouldAbortForMotion(Double.POSITIVE_INFINITY, 100L))
        assertFalse(NightModeCapturePolicy.shouldAbortForMotion(Double.NEGATIVE_INFINITY, 100L))
    }

    @Test
    fun ignoresStaleOrFutureDatedSceneReadings() {
        assertFalse(
            NightModeCapturePolicy.shouldAbortForMotion(
                0.9f,
                NightModeCapturePolicy.MAX_SCENE_READING_AGE_MS + 1L
            )
        )
        assertFalse(NightModeCapturePolicy.shouldAbortForMotion(0.9f, -1L))
    }
}
