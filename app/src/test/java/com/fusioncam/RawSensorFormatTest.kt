package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSensorFormatTest {
    private fun validFormat() = RawSensorFormat(
        pixelArrayWidth = 4_032,
        pixelArrayHeight = 3_024,
        activeArrayLeft = 8,
        activeArrayTop = 8,
        activeArrayRight = 4_024,
        activeArrayBottom = 3_016,
        colorFilterArrangement = 0,
        blackLevelOffsets = listOf(64, 64, 64, 64),
        whiteLevel = 4_095,
        rawOutputWidth = 4_032,
        rawOutputHeight = 3_024
    )

    @Test
    fun acceptsConsistentSensorGeometryAndCalibration() {
        assertTrue(validFormat().isStructurallyValid())
    }

    @Test
    fun acceptsMissingOptionalCalibration() {
        assertTrue(
            validFormat().copy(
                activeArrayLeft = null,
                activeArrayTop = null,
                activeArrayRight = null,
                activeArrayBottom = null,
                blackLevelOffsets = null,
                whiteLevel = null
            ).isStructurallyValid()
        )
    }

    @Test
    fun rejectsNonPositiveRawOutputDimensions() {
        assertFalse(validFormat().copy(rawOutputWidth = 0).isStructurallyValid())
        assertFalse(validFormat().copy(rawOutputHeight = -1).isStructurallyValid())
    }

    @Test
    fun rejectsPartialOrInvalidPixelArrayDimensions() {
        assertFalse(validFormat().copy(pixelArrayHeight = null).isStructurallyValid())
        assertFalse(validFormat().copy(pixelArrayWidth = 0).isStructurallyValid())
    }

    @Test
    fun rejectsRawOutputLargerThanPhysicalPixelArray() {
        assertFalse(validFormat().copy(rawOutputWidth = 4_033).isStructurallyValid())
        assertFalse(validFormat().copy(rawOutputHeight = 3_025).isStructurallyValid())
        // Smaller RAW stream sizes are valid for binned/cropped modes.
        assertTrue(validFormat().copy(rawOutputWidth = 2_016, rawOutputHeight = 1_512).isStructurallyValid())
    }

    @Test
    fun rejectsPartialOrOutOfBoundsActiveArray() {
        assertFalse(validFormat().copy(activeArrayRight = null).isStructurallyValid())
        assertFalse(validFormat().copy(activeArrayRight = 4_100).isStructurallyValid())
        assertFalse(validFormat().copy(activeArrayLeft = -1).isStructurallyValid())
        assertFalse(validFormat().copy(activeArrayBottom = 8).isStructurallyValid())
    }

    @Test
    fun rejectsInvalidBlackAndWhiteCalibrationLevels() {
        assertFalse(validFormat().copy(blackLevelOffsets = listOf(1, 2, 3)).isStructurallyValid())
        assertFalse(validFormat().copy(blackLevelOffsets = listOf(1, 2, -1, 4)).isStructurallyValid())
        assertFalse(validFormat().copy(whiteLevel = 0).isStructurallyValid())
    }

    @Test
    fun rawSampleMemoryEstimateRoundsUpAndUsesSixteenBitSamples() {
        assertEquals(1L, estimateRawSampleMemoryMiB(1, 1))
        assertEquals(24L, estimateRawSampleMemoryMiB(4_032, 3_024))
        assertEquals(1L, estimateRawSampleMemoryMiB(512, 512))
        assertEquals(2L, estimateRawSampleMemoryMiB(512, 512 + 1))
    }

    @Test
    fun rawSampleMemoryEstimateRejectsInvalidDimensions() {
        assertNull(estimateRawSampleMemoryMiB(0, 3_024))
        assertNull(estimateRawSampleMemoryMiB(4_032, -1))
    }
}
