package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSensorDisplayRendererTest {
    @Test
    fun returnsOpaqueArgbForEveryPixel() {
        val image = RawSensorDemosaicer.RgbImage(2, 1, floatArrayOf(
            0.1f, 0.2f, 0.3f,
            0.4f, 0.5f, 0.6f
        ))
        val result = RawSensorDisplayRenderer.renderArgb(image)
        assertEquals(2, result.size)
        assertTrue(result.all { it ushr 24 == 0xFF })
    }

    @Test
    fun brighterLinearInputProducesBrighterDisplayOutput() {
        fun pixel(value: Float) = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(value, value, value)
        )
        val dark = RawSensorDisplayRenderer.renderArgb(pixel(0.1f))[0] and 0xFF
        val bright = RawSensorDisplayRenderer.renderArgb(pixel(0.8f))[0] and 0xFF
        assertTrue(bright > dark)
    }

    @Test
    fun highlightValuesRollOffWithoutWrapping() {
        val image = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(1f, 4f, 20f)
        )
        val pixel = RawSensorDisplayRenderer.renderArgb(image)[0]
        val red = (pixel ushr 16) and 0xFF
        val green = (pixel ushr 8) and 0xFF
        val blue = pixel and 0xFF
        assertTrue(red in 1..255)
        assertTrue(green >= red)
        assertTrue(blue >= green)
        assertEquals(0xFF, pixel ushr 24)
    }

    @Test
    fun positiveExposureBrightensAndNegativeExposureDarkens() {
        val image = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.25f, 0.25f, 0.25f))
        val darker = RawSensorDisplayRenderer.renderArgb(image, -1f)[0] and 0xFF
        val normal = RawSensorDisplayRenderer.renderArgb(image)[0] and 0xFF
        val brighter = RawSensorDisplayRenderer.renderArgb(image, 1f)[0] and 0xFF
        assertTrue(darker < normal)
        assertTrue(normal < brighter)
    }

    @Test
    fun extremePositiveLinearValuesSaturateToWhiteInsteadOfWrappingToBlack() {
        val image = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        )
        val pixel = RawSensorDisplayRenderer.renderArgb(image)[0]
        assertEquals(0xFFFFFFFF.toInt(), pixel)
    }

    @Test
    fun nonFiniteSensorSamplesAreHandledWithoutProducingInvalidArgb() {
        val image = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        )
        assertEquals(0xFF00FF00.toInt(), RawSensorDisplayRenderer.renderArgb(image)[0])
    }

    @Test
    fun rejectsNonFiniteExposure() {
        val image = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.2f, 0.2f))
        try {
            RawSensorDisplayRenderer.renderArgb(image, Float.NaN)
            throw AssertionError("Expected invalid exposure to be rejected.")
        } catch (_: IllegalArgumentException) { }
    }
}
