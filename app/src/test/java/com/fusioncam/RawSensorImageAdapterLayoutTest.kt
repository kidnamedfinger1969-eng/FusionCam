package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSensorImageAdapterLayoutTest {
    @Test
    fun acceptsPackedRowsWhenFinalRowHasNoTrailingPadding() {
        // 3 pixels × 2 bytes in each row; the final row ends at byte 12.
        assertTrue(
            isValidRawPlaneLayout(
                width = 3,
                height = 2,
                rowStride = 6,
                pixelStride = 2,
                bufferBytes = 12
            )
        )
    }

    @Test
    fun acceptsPaddedRowsAndPixelStrideLargerThanSampleWidth() {
        assertTrue(
            isValidRawPlaneLayout(
                width = 3,
                height = 2,
                rowStride = 12,
                pixelStride = 4,
                bufferBytes = 22
            )
        )
    }

    @Test
    fun rejectsRowStrideThatCannotContainEverySample() {
        assertFalse(
            isValidRawPlaneLayout(
                width = 3,
                height = 2,
                rowStride = 5,
                pixelStride = 2,
                bufferBytes = 12
            )
        )
    }

    @Test
    fun rejectsBufferTruncatedBeforeLastSample() {
        assertFalse(
            isValidRawPlaneLayout(
                width = 3,
                height = 2,
                rowStride = 8,
                pixelStride = 2,
                bufferBytes = 13
            )
        )
    }

    @Test
    fun rejectsInvalidDimensionsAndStrides() {
        assertFalse(isValidRawPlaneLayout(0, 2, 4, 2, 8))
        assertFalse(isValidRawPlaneLayout(2, -1, 4, 2, 8))
        assertFalse(isValidRawPlaneLayout(2, 2, 4, 1, 8))
        assertFalse(isValidRawPlaneLayout(2, 2, 0, 2, 8))
        assertFalse(isValidRawPlaneLayout(2, 2, 4, 2, -1))
    }

    @Test
    fun usesWideArithmeticForLargeDimensions() {
        assertFalse(
            isValidRawPlaneLayout(
                width = Int.MAX_VALUE,
                height = Int.MAX_VALUE,
                rowStride = Int.MAX_VALUE,
                pixelStride = Int.MAX_VALUE,
                bufferBytes = Int.MAX_VALUE
            )
        )
    }
}
