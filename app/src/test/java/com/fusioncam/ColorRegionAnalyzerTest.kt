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

    @Test
    fun rendererProfileIdentifiesSkinAndReducesDetailAggression() {
        val skin = 0xffc98968.toInt()
        val profile = ColorRegionAnalyzer.processingProfile(skin, skin, skin, skin, skin)
        assertEquals(1, profile and 0x3)
        assertEquals(0, (profile ushr 2) and 0x3)
    }

    @Test
    fun rendererProfileIdentifiesVegetationAndSky() {
        val green = 0xff397b35.toInt()
        val blue = 0xff579bdc.toInt()
        assertEquals(2, ColorRegionAnalyzer.processingProfile(green, green, green, green, green) and 0x3)
        assertEquals(3, ColorRegionAnalyzer.processingProfile(blue, blue, blue, blue, blue) and 0x3)
    }

    @Test
    fun rendererProfileFallsBackToNeutralForGrayAndDetectsTexture() {
        val gray = 0xff808080.toInt()
        val flat = ColorRegionAnalyzer.processingProfile(gray, gray, gray, gray, gray)
        assertEquals(0, flat and 0x3)
        assertEquals(0, (flat ushr 2) and 0x3)

        val detailed = ColorRegionAnalyzer.processingProfile(
            gray, 0xff101010.toInt(), 0xfff0f0f0.toInt(),
            0xff101010.toInt(), 0xfff0f0f0.toInt()
        )
        assertEquals(2, (detailed ushr 2) and 0x3)
    }


    @Test
    fun rendererProfileCarriesConfidenceOnlyForRecognizedRegions() {
        val skin = 0xffc98968.toInt()
        val gray = 0xff808080.toInt()
        val skinProfile = ColorRegionAnalyzer.processingProfile(skin, skin, skin, skin, skin)
        val grayProfile = ColorRegionAnalyzer.processingProfile(gray, gray, gray, gray, gray)
        assertTrue(((skinProfile ushr 4) and 0xf) > 0)
        assertEquals(0, (grayProfile ushr 4) and 0xf)
    }

    @Test
    fun isolatedSkinColourDoesNotActivateSkinProcessing() {
        val skin = 0xffc98968.toInt()
        val gray = 0xff888888.toInt()
        val profile = ColorRegionAnalyzer.processingProfile(skin, gray, gray, gray, gray)
        assertEquals(0, profile and 0x3)
        assertEquals(0, (profile ushr 4) and 0xf)
    }

    @Test
    fun isolatedVegetationAndSkyColoursDoNotActivateLandscapeProcessing() {
        val gray = 0xff888888.toInt()
        val green = 0xff397b35.toInt()
        val blue = 0xff579bdc.toInt()
        val greenProfile = ColorRegionAnalyzer.processingProfile(green, gray, gray, gray, gray)
        val blueProfile = ColorRegionAnalyzer.processingProfile(blue, gray, gray, gray, gray)
        assertEquals(0, greenProfile and 0x3)
        assertEquals(0, blueProfile and 0x3)
    }

    @Test
    fun regionalConfidenceIsLowerAtAColourBoundaryThanInsideAConsistentRegion() {
        val skin = 0xffc98968.toInt()
        val gray = 0xff888888.toInt()
        val coherent = ColorRegionAnalyzer.processingProfile(skin, skin, skin, skin, skin)
        val boundary = ColorRegionAnalyzer.processingProfile(skin, skin, gray, skin, gray)
        assertEquals(1, coherent and 0x3)
        assertEquals(1, boundary and 0x3)
        assertTrue(((boundary ushr 4) and 0xf) < ((coherent ushr 4) and 0xf))
    }
}
