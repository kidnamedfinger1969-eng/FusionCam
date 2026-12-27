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
        assertEquals(2f, result.offsetX, 0.2f)
        assertEquals(-1f, result.offsetY, 0.2f)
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
        assertEquals(-2f, result.offsetX, 0.2f)
        assertEquals(2f, result.offsetY, 0.2f)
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
        assertEquals(0f, result.offsetX, 0f)
        assertEquals(0f, result.offsetY, 0f)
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


    @Test
    fun refinesTranslationToSubpixelPrecisionForSmoothTexturedFrames() {
        val width = 128
        val height = 112
        val reference = smoothTexturedFrame(width, height)
        val candidate = fractionallyTranslated(
            reference, width, height, shiftX = 1.35f, shiftY = -0.65f
        )

        val result = NightModeAlignment.estimateTranslation(
            reference, candidate, width, height, searchRadius = 5, sampleStride = 2
        )

        assertTrue("Expected subpixel alignment to be reliable, got $result", result.reliable)
        assertEquals(1.35f, result.offsetX, 0.35f)
        assertEquals(-0.65f, result.offsetY, 0.35f)
    }

    private fun smoothTexturedFrame(width: Int, height: Int): ByteArray =
        ByteArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val value = 105.0 +
                43.0 * kotlin.math.sin(x * 0.075) +
                37.0 * kotlin.math.cos(y * 0.093) +
                22.0 * kotlin.math.sin((x + y) * 0.041) +
                13.0 * kotlin.math.cos((x * 0.7 - y) * 0.067)
            value.toInt().coerceIn(8, 245).toByte()
        }

    /**
     * A positive shift means a reference pixel at (x,y) is found at
     * candidate(x + shiftX, y + shiftY).
     */
    private fun fractionallyTranslated(
        reference: ByteArray,
        width: Int,
        height: Int,
        shiftX: Float,
        shiftY: Float
    ): ByteArray {
        fun sample(x: Float, y: Float): Float {
            if (x < 0f || y < 0f || x >= width - 1f || y >= height - 1f) return 48f
            val x0 = x.toInt()
            val y0 = y.toInt()
            val fx = x - x0
            val fy = y - y0
            val topLeft = reference[y0 * width + x0].toInt() and 0xff
            val topRight = reference[y0 * width + x0 + 1].toInt() and 0xff
            val bottomLeft = reference[(y0 + 1) * width + x0].toInt() and 0xff
            val bottomRight = reference[(y0 + 1) * width + x0 + 1].toInt() and 0xff
            val top = topLeft + (topRight - topLeft) * fx
            val bottom = bottomLeft + (bottomRight - bottomLeft) * fx
            return top + (bottom - top) * fy
        }

        return ByteArray(width * height) { index ->
            val x = index % width
            val y = index / width
            sample(x - shiftX, y - shiftY).toInt().coerceIn(0, 255).toByte()
        }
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
