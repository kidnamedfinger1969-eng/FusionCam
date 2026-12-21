package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class RawSensorColorCorrectorTest {
    @Test
    fun identityTransformPreservesLinearRgb() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.4f, 0.8f))
        val output = RawSensorColorCorrector.apply(input, listOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        ))
        assertEquals(0.2f, output.redAt(0, 0), 0.0001f)
        assertEquals(0.4f, output.greenAt(0, 0), 0.0001f)
        assertEquals(0.8f, output.blueAt(0, 0), 0.0001f)
    }

    @Test
    fun appliesRowMajorMatrixToRgbVector() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(1f, 2f, 3f))
        val output = RawSensorColorCorrector.apply(input, listOf(
            1f, 0.5f, 0f,
            0f, 1f, 0.25f,
            0.2f, 0f, 1f
        ))
        assertEquals(2f, output.redAt(0, 0), 0.0001f)
        assertEquals(2.75f, output.greenAt(0, 0), 0.0001f)
        assertEquals(3.2f, output.blueAt(0, 0), 0.0001f)
    }

    @Test
    fun preservesValuesAboveOneForLaterToneMapping() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.8f, 0.5f, 0.5f))
        val output = RawSensorColorCorrector.apply(input, listOf(
            2f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        ))
        assertEquals(1.6f, output.redAt(0, 0), 0.0001f)
    }

    @Test
    fun leavesImageUnchangedWhenMetadataIsMissingOrInvalid() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.3f, 0.4f))
        assertSame(input, RawSensorColorCorrector.applyIfAvailable(input, null))
    }

    @Test
    fun rejectsWrongMatrixSizeAndNonFiniteValues() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.3f, 0.4f))
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorColorCorrector.apply(input, listOf(1f, 0f, 0f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorColorCorrector.apply(input, listOf(
                1f, 0f, 0f, 0f, Float.NaN, 0f, 0f, 0f, 1f
            ))
        }
    }
}
