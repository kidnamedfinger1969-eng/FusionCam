package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionHdrAlignmentTest {
    @Test
    fun findsGlobalTranslationInTexturedThumbnail() {
        val width = 96
        val height = 88
        val reference = texturedFrame(width, height)
        val candidate = translated(reference, width, height, shiftX = 2, shiftY = -1)

        val result = FusionHdrAlignment.estimateTranslation(
            reference, candidate, width, height, searchRadius = 5, sampleStride = 3
        )

        assertTrue("Expected a reliable HDR alignment, got $result", result.reliable)
        assertEquals(2f, result.offsetX, 0.2f)
        assertEquals(-1f, result.offsetY, 0.2f)
        assertTrue(result.bestError < 0.05f)
        assertTrue(result.secondBestError > result.bestError)
    }

    @Test
    fun compensatesForGlobalBrightnessChangeWhileAligning() {
        val width = 96
        val height = 88
        val reference = texturedFrame(width, height)
        val shifted = translated(reference, width, height, shiftX = -2, shiftY = 2)
        val brighter = FloatArray(shifted.size) { index ->
            (shifted[index] * 1.16f).coerceAtMost(1f)
        }

        val result = FusionHdrAlignment.estimateTranslation(
            reference, brighter, width, height, searchRadius = 5, sampleStride = 3
        )

        assertTrue("Expected exposure-normalized alignment, got $result", result.reliable)
        assertEquals(-2f, result.offsetX, 0.2f)
        assertEquals(2f, result.offsetY, 0.2f)
    }

    @Test
    fun refinesFractionalGlobalTranslationForSmoothTexturedThumbnails() {
        val width = 128
        val height = 112
        val reference = smoothTexturedFrame(width, height)
        val candidate = fractionallyTranslated(
            reference, width, height, shiftX = 1.35f, shiftY = -0.65f
        )
        val result = FusionHdrAlignment.estimateTranslation(
            reference, candidate, width, height, searchRadius = 5, sampleStride = 2
        )
        assertTrue("Expected reliable subpixel HDR alignment, got $result", result.reliable)
        assertEquals(1.35f, result.offsetX, 0.35f)
        assertEquals(-0.65f, result.offsetY, 0.35f)
    }

    @Test
    fun rejectsFlatOrAmbiguousThumbnails() {
        val flat = FloatArray(96 * 88) { 80f / 255f }
        val result = FusionHdrAlignment.estimateTranslation(
            flat, flat.copyOf(), 96, 88, searchRadius = 5, sampleStride = 3
        )
        assertFalse(result.reliable)
        assertEquals(0f, result.offsetX, 0f)
        assertEquals(0f, result.offsetY, 0f)
    }

    @Test
    fun rejectsInvalidDimensionsAndInsufficientLumaData() {
        val data = FloatArray(64 * 64) { (it % 251) / 255f }
        assertFalse(FusionHdrAlignment.estimateTranslation(data, data, 0, 64).reliable)
        assertFalse(FusionHdrAlignment.estimateTranslation(data, data, 64, 64, -1).reliable)
        assertFalse(FusionHdrAlignment.estimateTranslation(data, data, 64, 64, sampleStride = 0).reliable)
        assertFalse(FusionHdrAlignment.estimateTranslation(data, data, 64, 64, searchRadius = 32).reliable)
        assertFalse(FusionHdrAlignment.estimateTranslation(FloatArray(8), data, 64, 64).reliable)
    }

    @Test
    fun rejectsMalformedLuminanceSamplesUsedByTheAlignmentSearch() {
        val width = 64
        val height = 64
        val valid = texturedFrame(width, height)
        // Defaults use radius 7 and stride 8, so (15, 15) is the first
        // sampled reference/candidate coordinate.
        val sampledIndex = 15 * width + 15

        val nanReference = valid.copyOf().apply { this[sampledIndex] = Float.NaN }
        val infiniteCandidate = valid.copyOf().apply { this[sampledIndex] = Float.POSITIVE_INFINITY }
        val negativeReference = valid.copyOf().apply { this[sampledIndex] = -0.01f }
        val overRangeCandidate = valid.copyOf().apply { this[sampledIndex] = 1.01f }

        assertFalse(FusionHdrAlignment.estimateTranslation(nanReference, valid, width, height).reliable)
        assertFalse(FusionHdrAlignment.estimateTranslation(valid, infiniteCandidate, width, height).reliable)
        assertFalse(FusionHdrAlignment.estimateTranslation(negativeReference, valid, width, height).reliable)
        assertFalse(FusionHdrAlignment.estimateTranslation(valid, overRangeCandidate, width, height).reliable)
    }

    private fun smoothTexturedFrame(width: Int, height: Int): FloatArray =
        FloatArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val value = 105.0 +
                43.0 * kotlin.math.sin(x * 0.075) +
                37.0 * kotlin.math.cos(y * 0.093) +
                22.0 * kotlin.math.sin((x + y) * 0.041) +
                13.0 * kotlin.math.cos((x * 0.7 - y) * 0.067)
            (value.coerceIn(8.0, 245.0) / 255.0).toFloat()
        }

    private fun fractionallyTranslated(
        reference: FloatArray,
        width: Int,
        height: Int,
        shiftX: Float,
        shiftY: Float
    ): FloatArray {
        fun sample(x: Float, y: Float): Float {
            if (x < 0f || y < 0f || x >= width - 1f || y >= height - 1f) {
                return 48f / 255f
            }
            val x0 = x.toInt()
            val y0 = y.toInt()
            val fx = x - x0
            val fy = y - y0
            val topLeft = reference[y0 * width + x0]
            val topRight = reference[y0 * width + x0 + 1]
            val bottomLeft = reference[(y0 + 1) * width + x0]
            val bottomRight = reference[(y0 + 1) * width + x0 + 1]
            val top = topLeft + (topRight - topLeft) * fx
            val bottom = bottomLeft + (bottomRight - bottomLeft) * fx
            return top + (bottom - top) * fy
        }
        return FloatArray(width * height) { index ->
            val x = index % width
            val y = index / width
            sample(x - shiftX, y - shiftY)
        }
    }

    private fun texturedFrame(width: Int, height: Int): FloatArray =
        FloatArray(width * height) { index ->
            val x = index % width
            val y = index / width
            (32 + ((x * 17 + y * 31 + (x * y) % 67) % 190)) / 255f
        }

    /**
     * Places each reference sample at candidate(x + shiftX, y + shiftY).
     * The estimator therefore returns the same sampling offset.
     */
    private fun translated(
        reference: FloatArray,
        width: Int,
        height: Int,
        shiftX: Int,
        shiftY: Int
    ): FloatArray {
        val candidate = FloatArray(width * height) { 48f / 255f }
        for (y in 0 until height) {
            for (x in 0 until width) {
                val targetX = x + shiftX
                val targetY = y + shiftY
                if (targetX in 0 until width && targetY in 0 until height) {
                    candidate[targetY * width + targetX] = reference[y * width + x]
                }
            }
        }
        return candidate
    }
}
