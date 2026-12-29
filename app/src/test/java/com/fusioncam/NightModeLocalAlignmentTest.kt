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

    @Test
    fun confidenceSamplesArePositionedAtActualGridCellCentres() {
        val confidence = NightModeLocalMotionConfidence.create(
            width = 100,
            height = 80,
            gridWidth = 2,
            gridHeight = 2,
            values = floatArrayOf(0.1f, 0.3f, 0.7f, 0.9f)
        )

        assertEquals(0.1f, confidence.confidenceAtForTest(25, 20), 0.001f)
        assertEquals(0.3f, confidence.confidenceAtForTest(75, 20), 0.001f)
        assertEquals(0.7f, confidence.confidenceAtForTest(25, 60), 0.001f)
        assertEquals(0.9f, confidence.confidenceAtForTest(75, 60), 0.001f)
        assertEquals(0.5f, confidence.confidenceAtForTest(50, 40), 0.001f)
    }

    @Test
    fun confidenceOutsideOuterCellCentresUsesNearestEdgeValue() {
        val confidence = NightModeLocalMotionConfidence.create(
            width = 100,
            height = 80,
            gridWidth = 2,
            gridHeight = 2,
            values = floatArrayOf(0.1f, 0.3f, 0.7f, 0.9f)
        )

        assertEquals(0.1f, confidence.confidenceAtForTest(0, 0), 0.001f)
        assertEquals(0.3f, confidence.confidenceAtForTest(99, 0), 0.001f)
        assertEquals(0.7f, confidence.confidenceAtForTest(0, 79), 0.001f)
        assertEquals(0.9f, confidence.confidenceAtForTest(99, 79), 0.001f)
    }

    @Test
    fun outputRowUsesCellCentresWhenOutputResolutionDiffers() {
        val confidence = NightModeLocalMotionConfidence.create(
            width = 100,
            height = 20,
            gridWidth = 2,
            gridHeight = 1,
            values = floatArrayOf(0.1f, 0.9f)
        )
        val row = FloatArray(201)

        confidence.fillOutputRow(0, row.size, 1, row)

        assertEquals(0.1f, row[50], 0.01f)
        assertEquals(0.5f, row[100], 0.01f)
        assertEquals(0.9f, row[152], 0.01f)
    }

    @Test
    fun outputRowsUseCellCentresWhenVerticalResolutionDiffers() {
        val confidence = NightModeLocalMotionConfidence.create(
            width = 20,
            height = 100,
            gridWidth = 1,
            gridHeight = 2,
            values = floatArrayOf(0.1f, 0.9f)
        )
        val row = FloatArray(1)

        confidence.fillOutputRow(50, 1, 201, row)
        assertEquals(0.1f, row[0], 0.01f)

        confidence.fillOutputRow(101, 1, 201, row)
        assertEquals(0.5f, row[0], 0.01f)

        confidence.fillOutputRow(152, 1, 201, row)
        assertEquals(0.9f, row[0], 0.01f)
    }

    private fun texturedFrame(width: Int, height: Int): ByteArray =
        ByteArray(width * height) { index ->
            val x = index % width
            val y = index / width
            (32 + ((x * 17 + y * 31 + (x * y) % 67) % 190)).toByte()
        }
}
