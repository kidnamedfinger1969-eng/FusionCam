package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlashExposureMathTest {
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
