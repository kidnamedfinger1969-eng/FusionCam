package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightModeAlignmentTest {

    @Test
    fun dropsAnUnreliableCandidateWhenEnoughAlignedFramesRemain() {
        val selected = NightModeAlignment.selectFramesWithReliableAlignment(
            listOf(true, true, false, true, true)
        )
        assertEquals(listOf(0, 1, 3, 4), selected)
    }

    @Test
    fun keepsTheReferenceAndRequiresAtLeastThreeReliableFrames() {
        assertEquals(
            listOf(0, 2, 4),
            NightModeAlignment.selectFramesWithReliableAlignment(
                listOf(true, false, true, false, true)
            )
        )
        assertEquals(
            null,
            NightModeAlignment.selectFramesWithReliableAlignment(
                listOf(true, true, false, false, false)
            )
        )
        assertEquals(
            null,
            NightModeAlignment.selectFramesWithReliableAlignment(
                listOf(false, true, true, true, true)
            )
        )
    }

    @Test
    fun rejectsAlignmentListsOutsideTheSupportedBurstSize() {
        assertEquals(
            null,
            NightModeAlignment.selectFramesWithReliableAlignment(listOf(true, true))
        )
        assertEquals(
            null,
            NightModeAlignment.selectFramesWithReliableAlignment(
                listOf(true, true, true, true, true, true, true, true)
            )
        )
    }

    @Test
    fun findsSmallGlobalTranslationInTexturedFrame() {
        val width = 96
        val height = 88
        val reference = texturedFrame(width, height)
        val candidate = translated(reference, width, height, shiftX = 2, shiftY = -1)

        val result = NightModeAlignment.estimateTranslation(
            reference, candidate, width, height, searchRadius = 5, sampleStride = 3
        )

        assertTrue("Expected a reliable estimate, got $result", result.reliable)
        assertEquals(2, result.offsetX)
        assertEquals(-1, result.offsetY)
        assertTrue(result.bestError < 0.05f)
        assertTrue(result.secondBestError > result.bestError)
    }

    @Test
    fun compensatesForModerateGlobalBrightnessChange() {
        val width = 96
        val height = 88
        val reference = texturedFrame(width, height)
        val translated = translated(reference, width, height, shiftX = -2, shiftY = 2)
        val brighter = ByteArray(translated.size) { index ->
            ((translated[index].toInt() and 0xff) * 1.16f)
                .toInt()
                .coerceIn(0, 255)
                .toByte()
        }

        val result = NightModeAlignment.estimateTranslation(
            reference, brighter, width, height, searchRadius = 5, sampleStride = 3
        )

        assertTrue("Expected exposure-normalized alignment, got $result", result.reliable)
        assertEquals(-2, result.offsetX)
        assertEquals(2, result.offsetY)
    }

    @Test
    fun rejectsFlatFramesAsAmbiguous() {
        val width = 96
        val height = 88
        val flat = ByteArray(width * height) { 80 }

        val result = NightModeAlignment.estimateTranslation(
            flat, flat.copyOf(), width, height, searchRadius = 5, sampleStride = 3
        )

        assertFalse(result.reliable)
        assertEquals(0, result.offsetX)
        assertEquals(0, result.offsetY)
    }

    @Test
    fun rejectsMalformedDimensionsAndInsufficientData() {
        val data = ByteArray(64 * 64) { (it % 251).toByte() }
        assertFalse(NightModeAlignment.estimateTranslation(data, data, 0, 64).reliable)
        assertFalse(NightModeAlignment.estimateTranslation(data, data, 64, 64, -1).reliable)
        assertFalse(NightModeAlignment.estimateTranslation(data, data, 64, 64, sampleStride = 0).reliable)
        assertFalse(NightModeAlignment.estimateTranslation(data, data, 64, 64, searchRadius = 32).reliable)
        assertFalse(NightModeAlignment.estimateTranslation(ByteArray(8), data, 64, 64).reliable)
    }

    private fun texturedFrame(width: Int, height: Int): ByteArray =
        ByteArray(width * height) { index ->
            val x = index % width
            val y = index / width
            (32 + ((x * 17 + y * 31 + (x * y) % 67) % 190)).toByte()
        }

    /**
     * Places each reference pixel at candidate(x + shiftX, y + shiftY).
     * The estimator therefore returns the same sampling offset.
     */
    private fun translated(
        reference: ByteArray,
        width: Int,
        height: Int,
        shiftX: Int,
        shiftY: Int
    ): ByteArray {
        val candidate = ByteArray(width * height) { 48 }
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
