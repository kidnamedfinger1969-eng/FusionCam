package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlashExposureMathTest {
    private fun scene(
        average: Double = 100.0,
        highlights: Double = 0.01,
        motion: Double = 0.05,
        kind: OfflineSceneKind = OfflineSceneKind.BALANCED
    ) = OfflineSceneReading(
        averageLuminance = average,
        shadowFraction = 0.1,
        highlightFraction = highlights,
        motionScore = motion,
        recommendedExposureEv = 0f,
        sceneKind = kind
    )

    @Test
    fun lowLightSceneUsesSlightlyStrongerFlashProtection() {
        assertEquals(
            FlashExposureMath.LOW_LIGHT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(scene(average = 50.0), 300L),
            0f
        )
    }

    @Test
    fun clippedHighlightsUseTheStrongestBoundedFlashProtection() {
        assertEquals(
            FlashExposureMath.HIGHLIGHT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(scene(highlights = 0.14), 300L),
            0f
        )
    }

    @Test
    fun movingScenesUseSlightlyStrongerFlashProtection() {
        assertEquals(
            FlashExposureMath.LOW_LIGHT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(scene(motion = 0.3), 300L),
            0f
        )
    }

    @Test
    fun backlitScenesKeepTheBaseBiasForSubjectFill() {
        assertEquals(
            FlashExposureMath.DEFAULT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(
                scene(average = 90.0, highlights = 0.2, kind = OfflineSceneKind.BACKLIT),
                300L
            ),
            0f
        )
    }

    @Test
    fun balancedScenesKeepTheExistingFlashBias() {
        assertEquals(
            FlashExposureMath.DEFAULT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(scene(), 300L),
            0f
        )
    }

    @Test
    fun staleMissingOrMalformedReadingsKeepTheExistingFlashBias() {
        val valid = scene(average = 50.0, highlights = 0.2)
        assertEquals(
            FlashExposureMath.DEFAULT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(valid, 1_201L),
            0f
        )
        assertEquals(
            FlashExposureMath.DEFAULT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(valid, -1L),
            0f
        )
        assertEquals(
            FlashExposureMath.DEFAULT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(null, 0L),
            0f
        )
        assertEquals(
            FlashExposureMath.DEFAULT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(valid.copy(motionScore = Double.NaN), 300L),
            0f
        )
        assertEquals(
            FlashExposureMath.DEFAULT_FLASH_BIAS_EV,
            FlashExposureMath.recommendedFlashBiasEv(valid.copy(highlightFraction = Double.POSITIVE_INFINITY), 300L),
            0f
        )
    }

    @Test
    fun adaptiveFlashBiasStillFitsOnlyWhenTheCompleteOffsetIsAvailable() {
        assertEquals(
            -3,
            FlashExposureMath.compensatedIndex(
                baseIndex = 0,
                lower = -12,
                upper = 12,
                stepEv = 1f / 3f,
                biasEv = FlashExposureMath.HIGHLIGHT_FLASH_BIAS_EV
            )
        )
        assertNull(
            FlashExposureMath.compensatedIndex(
                baseIndex = -2,
                lower = -4,
                upper = 4,
                stepEv = 1f / 3f,
                biasEv = FlashExposureMath.HIGHLIGHT_FLASH_BIAS_EV
            )
        )
    }

    @Test
    fun flashDirectorDoesNotCarryPositiveAmbientExposureIntoFlashCapture() {
        assertEquals(0f, FlashExposureMath.directorExposureEv(1.0f, true), 0f)
    }

    @Test
    fun flashDirectorRetainsNegativeHighlightProtection() {
        assertEquals(-0.6f, FlashExposureMath.directorExposureEv(-0.6f, true), 0f)
    }

    @Test
    fun nonFlashDirectorKeepsItsSceneRecommendation() {
        assertEquals(0.8f, FlashExposureMath.directorExposureEv(0.8f, false), 0f)
    }

    @Test
    fun invalidDirectorExposureFallsBackToNeutral() {
        assertEquals(0f, FlashExposureMath.directorExposureEv(Float.NaN, true), 0f)
    }

    @Test
    fun appliesApproximatelyPointSevenEvOfRearFlashBias() {
        // A common Camera2 step is approximately one third EV.
        assertEquals(
            -2,
            FlashExposureMath.compensatedIndex(
                baseIndex = 0,
                lower = -12,
                upper = 12,
                stepEv = 1f / 3f
            )
        )
    }

    @Test
    fun preservesUsersBaseExposureWhenFlashBiasIsCalculated() {
        assertEquals(
            1,
            FlashExposureMath.compensatedIndex(
                baseIndex = 3,
                lower = -12,
                upper = 12,
                stepEv = 1f / 3f
            )
        )
    }

    @Test
    fun doesNotExceedLowerExposureCompensationLimit() {
        assertNull(
            FlashExposureMath.compensatedIndex(
                baseIndex = -4,
                lower = -4,
                upper = 4,
                stepEv = 1f / 3f
            )
        )
    }

    @Test
    fun declinesUnsupportedExposureCompensationSteps() {
        assertNull(
            FlashExposureMath.compensatedIndex(
                baseIndex = 0,
                lower = -4,
                upper = 4,
                stepEv = 0f
            )
        )
    }

    @Test
    fun preservesBaseIndexWhenFlashBiasWouldFallBelowDeviceRange() {
        assertNull(
            FlashExposureMath.compensatedIndex(
                baseIndex = -3,
                lower = -4,
                upper = 4,
                stepEv = 1f,
                biasEv = -2f
            )
        )
    }

    @Test
    fun clampsBaseIndexBeforeApplyingFlashBias() {
        assertEquals(
            2,
            FlashExposureMath.compensatedIndex(
                baseIndex = 9,
                lower = -4,
                upper = 4,
                stepEv = 1f,
                biasEv = -2f
            )
        )
    }

    @Test
    fun rejectsInvalidExposureRangesAndNonFiniteSteps() {
        assertNull(FlashExposureMath.compensatedIndex(0, 2, -2, 0.5f))
        assertNull(FlashExposureMath.compensatedIndex(0, -4, 4, Float.NaN))
        assertNull(FlashExposureMath.compensatedIndex(0, -4, 4, Float.POSITIVE_INFINITY))
    }

    @Test
    fun rejectsNonFiniteAmbientRecommendations() {
        assertEquals(0f, FlashExposureMath.directorExposureEv(Float.POSITIVE_INFINITY, false), 0f)
        assertEquals(0f, FlashExposureMath.directorExposureEv(Float.NEGATIVE_INFINITY, true), 0f)
    }

    @Test
    fun declinesNonNegativeBias() {
        assertNull(
            FlashExposureMath.compensatedIndex(
                baseIndex = 0,
                lower = -4,
                upper = 4,
                stepEv = 1f / 3f,
                biasEv = 0f
            )
        )
    }
}