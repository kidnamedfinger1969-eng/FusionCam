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


    private fun fullProfile(patch: IntArray): Int =
        ColorRegionAnalyzer.processingProfile(
            patch[4], patch[3], patch[5], patch[1], patch[7],
            patch[0], patch[2], patch[6], patch[8]
        )

    @Test
    fun fullProfileRecognisesRepeatedCheckerboardTexture() {
        val checker = IntArray(9) { index ->
            if (((index / 3) + (index % 3)) % 2 == 0) 0xff303030.toInt()
            else 0xffd0d0d0.toInt()
        }
        assertEquals(2, (fullProfile(checker) ushr 2) and 0x3)
    }

    @Test
    fun fullProfileRecognisesRepeatedTextureInBothStripeOrientations() {
        val verticalStripes = IntArray(9) { index ->
            val column = index % 3
            if (column == 1) 0xffd0d0d0.toInt() else 0xff303030.toInt()
        }
        val horizontalStripes = IntArray(9) { index ->
            val row = index / 3
            if (row == 1) 0xffd0d0d0.toInt() else 0xff303030.toInt()
        }
        assertEquals(2, (fullProfile(verticalStripes) ushr 2) and 0x3)
        assertEquals(2, (fullProfile(horizontalStripes) ushr 2) and 0x3)
    }

    @Test
    fun fullProfileRecognisesRepeatedDiagonalLuminanceTexture() {
        fun gray(value: Int) = (0xff shl 24) or (value shl 16) or (value shl 8) or value
        val diagonal = intArrayOf(
            gray(20), gray(70), gray(50),
            gray(90), gray(200), gray(110),
            gray(50), gray(130), gray(20)
        )
        val profile = fullProfile(diagonal)
        assertEquals(2, (profile ushr 2) and 0x3)
        assertEquals(0, profile and ColorRegionAnalyzer.CHROMA_TEXTURE_FLAG)
    }

    @Test
    fun fullProfileDoesNotPromoteOnlyOneRepeatedDiagonalToDetailedTexture() {
        fun gray(value: Int) = (0xff shl 24) or (value shl 16) or (value shl 8) or value
        val singleDiagonal = intArrayOf(
            gray(20), gray(70), gray(50),
            gray(90), gray(200), gray(110),
            gray(65), gray(130), gray(20)
        )
        assertTrue(((fullProfile(singleDiagonal) ushr 2) and 0x3) != 2)
    }

    @Test
    fun fullProfileRecognisesRepeatedDiagonalChromaticTexture() {
        val green = 0xff00b300.toInt()
        val magenta = 0xffff4dff.toInt()
        val orange = 0xffff6700.toInt()
        val cyan = 0xff0099ff.toInt()
        val yellow = 0xffffff00.toInt()
        val blue = 0xff0000ff.toInt()
        val white = 0xffffffff.toInt()
        val diagonal = intArrayOf(
            green, cyan, orange,
            yellow, magenta, blue,
            orange, white, green
        )
        val profile = fullProfile(diagonal)
        assertEquals(2, (profile ushr 2) and 0x3)
        assertTrue(profile and ColorRegionAnalyzer.CHROMA_TEXTURE_FLAG != 0)
    }

    @Test
    fun fullProfileDoesNotPromoteUnstructuredNoiseToDetailedTexture() {
        val noisy = intArrayOf(
            0xff444444.toInt(), 0xff454545.toInt(), 0xff2b2b2b.toInt(),
            0xff1b1b1b.toInt(), 0xff3e3e3e.toInt(), 0xff4b4b4b.toInt(),
            0xff232323.toInt(), 0xff141414.toInt(), 0xff4f4f4f.toInt()
        )
        assertTrue(((fullProfile(noisy) ushr 2) and 0x3) != 2)
    }

    @Test
    fun fullProfileDoesNotPromoteOneStrongEdgeToDetailedTexture() {
        val dark = 0xff303030.toInt()
        val light = 0xffd0d0d0.toInt()
        val singleEdge = intArrayOf(
            dark, light, light,
            dark, light, light,
            dark, light, light
        )
        assertTrue(((fullProfile(singleEdge) ushr 2) and 0x3) != 2)
    }

    @Test
    fun fullProfileRecognisesRepeatedChromaticTextureAtSimilarLuminance() {
        val green = 0xff00b300.toInt()
        val magenta = 0xffff4dff.toInt()
        val checker = IntArray(9) { index ->
            if (((index / 3) + (index % 3)) % 2 == 0) green else magenta
        }
        val profile = fullProfile(checker)
        assertEquals(2, (profile ushr 2) and 0x3)
        assertTrue(profile and ColorRegionAnalyzer.CHROMA_TEXTURE_FLAG != 0)
    }

    @Test
    fun fullProfileDoesNotPromoteIrregularChromaticNoise() {
        val green = 0xff00b300.toInt()
        val magenta = 0xffff4dff.toInt()
        val orange = 0xffff6700.toInt()
        val cyan = 0xff0099ff.toInt()
        val irregular = intArrayOf(
            green, magenta, orange,
            cyan, orange, green,
            magenta, cyan, orange
        )
        val profile = fullProfile(irregular)
        assertEquals(0, profile and ColorRegionAnalyzer.CHROMA_TEXTURE_FLAG)
        assertTrue(((profile ushr 2) and 0x3) != 2)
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
    fun nearbySkinToneVariationsStillSupportSkinRegionConfidence() {
        val centre = 0xffc98968.toInt()
        val lighter = 0xffe0ad8d.toInt()
        val darker = 0xff8b5945.toInt()
        val deep = 0xff644030.toInt()
        val profile = ColorRegionAnalyzer.processingProfile(
            centre, lighter, darker, deep, centre
        )
        assertEquals(1, profile and 0x3)
        assertTrue(((profile ushr 4) and 0xf) > 0)
    }

    @Test
    fun unrelatedWarmNeighbourDoesNotStrengthenSkinRegionConfidence() {
        val centre = 0xffc98968.toInt()
        val warmOrange = 0xffdc7823.toInt()
        val profile = ColorRegionAnalyzer.processingProfile(
            centre, warmOrange, warmOrange, warmOrange, warmOrange
        )
        assertEquals(0, profile and 0x3)
        assertEquals(0, (profile ushr 4) and 0xf)
    }

    @Test
    fun analyzeKeepsSkinConfidenceForNearbySkinToneVariations() {
        val centre = 0xffc98968.toInt()
        val lighter = 0xffe0ad8d.toInt()
        val darker = 0xff8b5945.toInt()
        val deep = 0xff644030.toInt()
        val reading = ColorRegionAnalyzer.analyze(
            centre, intArrayOf(lighter, darker, deep, centre)
        )
        assertEquals(ColorRegionAnalyzer.Region.SKIN_LIKE, reading.region)
        assertTrue(reading.regionConfidence > 0f)
    }

    @Test
    fun analyzeRejectsUnrelatedWarmNeighbours() {
        val centre = 0xffc98968.toInt()
        val warmOrange = 0xffdc7823.toInt()
        val reading = ColorRegionAnalyzer.analyze(
            centre, intArrayOf(warmOrange, warmOrange, warmOrange, warmOrange)
        )
        assertEquals(ColorRegionAnalyzer.Region.OTHER, reading.region)
        assertEquals(0f, reading.regionConfidence, 0f)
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
