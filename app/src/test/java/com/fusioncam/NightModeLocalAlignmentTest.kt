package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NightModeLocalAlignmentTest {

    @Test
    fun locallyTranslatedRegionReceivesLowerTemporalConfidence() {
        val width = 192
        val height = 128
        val reference = texturedFrame(width, height)
        val candidate = ByteArray(width * height)
        val split = width / 2

        for (y in 0 until height) {
            for (x in 0 until width) {
                val sourceX = if (x >= split + 2) x - 2 else x
                candidate[y * width + x] = reference[y * width + sourceX]
            }
        }

        val confidence = NightModeLocalAlignment.estimateMotionConfidence(
            reference = reference,
            candidate = candidate,
            width = width,
            height = height,
            globalOffsetX = 0f,
            globalOffsetY = 0f,
            cellSize = 32,
            searchRadius = 2,
            sampleStride = 2
        )

        val staticRegion = confidence.confidenceAtForTest(32, height / 2)
        val movingRegion = confidence.confidenceAtForTest(160, height / 2)
        assertTrue("Static region should retain high confidence: $staticRegion", staticRegion > 0.75f)
        assertTrue("Locally displaced region should be attenuated: $movingRegion", movingRegion < 0.45f)
        assertTrue(movingRegion >= 0.05f)
    }

    @Test
    fun flatPatchesRemainNeutralRatherThanBeingGuessedAsMotion() {
        val width = 128
        val height = 96
        val flat = ByteArray(width * height) { 84 }
        val confidence = NightModeLocalAlignment.estimateMotionConfidence(
            flat, flat.copyOf(), width, height, 0f, 0f,
            cellSize = 32, searchRadius = 2, sampleStride = 2
        )

        assertEquals(1f, confidence.confidenceAtForTest(width / 2, height / 2), 0f)
    }

    @Test
    fun outputRowConfidenceIsBoundedAndSmoothAcrossBlockEdges() {
        val confidence = NightModeLocalMotionConfidence.create(
            width = 4,
            height = 2,
            gridWidth = 2,
            gridHeight = 1,
            values = floatArrayOf(1f, 0.1f)
        )
        val row = FloatArray(9)

        confidence.fillOutputRow(0, row.size, 1, row)

        assertEquals(1f, row.first(), 0f)
        assertEquals(0.1f, row.last(), 0.001f)
        for (index in 1 until row.size) {
            assertTrue("Confidence should interpolate monotonically.", row[index] <= row[index - 1])
        }
        assertTrue(row.all { it in 0.05f..1f })
    }

    private fun texturedFrame(width: Int, height: Int): ByteArray =
        ByteArray(width * height) { index ->
            val x = index % width
            val y = index / width
            (32 + ((x * 17 + y * 31 + (x * y) % 67) % 190)).toByte()
        }
}
