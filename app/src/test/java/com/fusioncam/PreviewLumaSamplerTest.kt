package com.fusioncam

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewLumaSamplerTest {
    @Test
    fun samplesOnlyPixelsInsideCameraCropRectangle() {
        val width = 48
        val height = 36
        val rowStride = 56
        val buffer = ByteBuffer.allocate(rowStride * height)

        for (y in 0 until height) {
            for (x in 0 until width) {
                buffer.put(y * rowStride + x, 20.toByte())
            }
        }
        for (y in 9 until 27) {
            for (x in 12 until 36) {
                buffer.put(y * rowStride + x, 190.toByte())
            }
        }

        val samples = PreviewLumaSampler.sample(
            buffer = buffer,
            imageWidth = width,
            imageHeight = height,
            rowStride = rowStride,
            pixelStride = 1,
            cropLeft = 12,
            cropTop = 9,
            cropRight = 36,
            cropBottom = 27
        )

        assertNotNull(samples)
        assertTrue(samples!!.all { (it.toInt() and 0xFF) == 190 })
    }

    @Test
    fun honorsPixelStrideAndPaddedRows() {
        val width = 48
        val height = 36
        val rowStride = 104
        val pixelStride = 2
        val buffer = ByteBuffer.allocate(rowStride * height)

        for (y in 0 until height) {
            for (x in 0 until width) {
                buffer.put(y * rowStride + x * pixelStride, (x + y).toByte())
            }
        }

        val samples = PreviewLumaSampler.sample(
            buffer = buffer,
            imageWidth = width,
            imageHeight = height,
            rowStride = rowStride,
            pixelStride = pixelStride
        )

        assertNotNull(samples)
        assertEquals(2, samples!![0].toInt() and 0xFF)
        assertEquals(82, samples.last().toInt() and 0xFF)
    }

    @Test
    fun rejectsEmptyCropRectangle() {
        val buffer = ByteBuffer.allocate(48 * 36)

        val samples = PreviewLumaSampler.sample(
            buffer = buffer,
            imageWidth = 48,
            imageHeight = 36,
            rowStride = 48,
            pixelStride = 1,
            cropLeft = 20,
            cropRight = 10
        )

        assertNull(samples)
    }
}
