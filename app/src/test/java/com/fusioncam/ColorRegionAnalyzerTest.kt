package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorRegionAnalyzerTest {
    @Test
    fun detectsSkinLikeColourAcrossSeveralLuminanceLevels() {
        val samples = listOf(0xffc98968.toInt(), 0xff8b5945.toInt(), 0xffe0ad8d.toInt())
        samples.forEach { pixel ->
            val reading = ColorRegionAnalyzer.analyze(pixel, intArrayOf(pixel, pixel, pixel, pixel))
            assertEquals(ColorRegionAnalyzer.Region.SKIN_LIKE, reading.region)
            assertTrue(reading.regionConfidence >= 0.18f)
        }
    }

    @Test
    fun detectsGreenDominantVegetationCandidate() {
        val pixel = 0xff397b35.toInt()
        val reading = ColorRegionAnalyzer.analyze(pixel, intArrayOf(pixel, pixel, pixel, pixel))
        assertEquals(ColorRegionAnalyzer.Region.VEGETATION_LIKE, reading.region)
    }

    @Test
    fun detectsBlueDominantSkyCandidate() {
        val pixel = 0xff579bdc.toInt()
        val reading = ColorRegionAnalyzer.analyze(pixel, intArrayOf(pixel, pixel, pixel, pixel))
        assertEquals(ColorRegionAnalyzer.Region.SKY_LIKE, reading.region)
    }

    @Test
    fun neutralGrayIsNotForcedIntoAColourRegion() {
        val pixel = 0xff888888.toInt()
        val reading = ColorRegionAnalyzer.analyze(pixel, intArrayOf(pixel, pixel, pixel, pixel))
        assertEquals(ColorRegionAnalyzer.Region.OTHER, reading.region)
    }

    @Test
    fun flatNeighbourhoodIsSmoothAndHighContrastNeighbourhoodIsDetailed() {
        val center = 0xff808080.toInt()
        val flat = ColorRegionAnalyzer.analyze(center, intArrayOf(center, center, center, center))
        val edges = ColorRegionAnalyzer.analyze(
            center,
            intArrayOf(0xff101010.toInt(), 0xfff0f0f0.toInt(), 0xff101010.toInt(), 0xfff0f0f0.toInt())
        )
        assertEquals(ColorRegionAnalyzer.Texture.SMOOTH, flat.texture)
        assertEquals(ColorRegionAnalyzer.Texture.DETAILED, edges.texture)
        assertTrue(edges.edgeStrength > flat.edgeStrength)
    }
}
