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
        assertEquals(2, result.offsetX)
        assertEquals(-1, result.offsetY)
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
        assertEquals(-2, result.offsetX)
        assertEquals(2, result.offsetY)
    }

    @Test
    fun rejectsFlatOrAmbiguousThumbnails() {
        val flat = FloatArray(96 * 88) { 80f / 255f }
        val result = FusionHdrAlignment.estimateTranslation(
            flat, flat.copyOf(), 96, 88, searchRadius = 5, sampleStride = 3
        )
        assertFalse(result.reliable)
        assertEquals(0, result.offsetX)
        assertEquals(0, result.offsetY)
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
