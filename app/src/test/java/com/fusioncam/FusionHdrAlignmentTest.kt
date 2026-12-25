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
}
