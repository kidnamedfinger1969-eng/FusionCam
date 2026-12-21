package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class RawSensorWhiteBalancerTest {
    @Test
    fun normalizesCamera2RedGreenAndBlueGainsAgainstAverageGreen() {
        val input = RawSensorDemosaicer.RgbImage(
            width = 2,
            height = 1,
            pixels = floatArrayOf(0.25f, 0.4f, 0.1f, 0.5f, 0.6f, 0.2f)
        )
        val result = RawSensorWhiteBalancer.apply(
            input,
            listOf(4f, 2f, 2f, 1f)
        )

        assertNotSame(input, result)
        assertEquals(0.5f, result.redAt(0, 0), 0.0001f)
        assertEquals(0.4f, result.greenAt(0, 0), 0.0001f)
        assertEquals(0.05f, result.blueAt(0, 0), 0.0001f)
        assertEquals(1f, result.redAt(1, 0), 0.0001f)
        assertEquals(0.6f, result.greenAt(1, 0), 0.0001f)
        assertEquals(0.1f, result.blueAt(1, 0), 0.0001f)
    }

    @Test
    fun averagesUnequalGreenEvenAndGreenOddGains() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.5f, 0.5f, 0.5f))
        val result = RawSensorWhiteBalancer.apply(input, listOf(3f, 1f, 3f, 6f))
        assertEquals(0.75f, result.redAt(0, 0), 0.0001f)
        assertEquals(0.5f, result.greenAt(0, 0), 0.0001f)
        assertEquals(1.5f, result.blueAt(0, 0), 0.0001f)
    }

    @Test
    fun preservesHighlightHeadroomInsteadOfClipping() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.8f, 0.5f, 0.5f))
        val result = RawSensorWhiteBalancer.apply(input, listOf(4f, 1f, 1f, 1f))
        assertEquals(3.2f, result.redAt(0, 0), 0.0001f)
    }

    @Test
    fun leavesImageUnchangedWhenFrameHasNoUsableWhiteBalanceMetadata() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.3f, 0.4f))
        assertSame(input, RawSensorWhiteBalancer.applyIfAvailable(input, null))
    }

    @Test
    fun rejectsMissingOrInvalidCamera2Gains() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.3f, 0.4f))
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorWhiteBalancer.apply(input, listOf(1f, 1f, 1f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorWhiteBalancer.apply(input, listOf(1f, 0f, 1f, 1f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorWhiteBalancer.apply(input, listOf(1f, Float.NaN, 1f, 1f))
        }
    }
    @Test
    fun ignoresNonFiniteNonPositiveAndOverflowingOptionalMetadata() {
        val input = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.3f, 0.4f))
        val malformed = listOf(
            listOf(1f, Float.NaN, 1f, 1f),
            listOf(1f, Float.POSITIVE_INFINITY, 1f, 1f),
            listOf(1f, 0f, 1f, 1f),
            listOf(Float.MAX_VALUE, Float.MIN_VALUE, Float.MIN_VALUE, 1f),
            listOf(1f, Float.MAX_VALUE, Float.MAX_VALUE, 1f)
        )

        malformed.forEach { gains ->
            val metadata = RawCaptureMetadata(
                sensorTimestampNs = 1L,
                exposureTimeNs = null,
                sensitivityIso = null,
                frameDurationNs = null,
                rollingShutterSkewNs = null,
                aperture = null,
                focalLengthMm = null,
                aeState = null,
                afState = null,
                awbState = null,
                colorCorrectionGains = gains
            )
            assertSame(input, RawSensorWhiteBalancer.applyIfAvailable(input, metadata))
        }
    }

}
