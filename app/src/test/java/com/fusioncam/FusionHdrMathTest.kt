package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FusionHdrMathTest {
    @Test
    fun widensHdrBracketForScenesWithBothDeepShadowsAndClippedHighlights() {
        assertEquals(
            1.33f,
            FusionHdrMath.recommendedBracketOffsetEv(0.20, 0.06),
            0.001f
        )
        assertEquals(
            1.15f,
            FusionHdrMath.recommendedBracketOffsetEv(0.30, 0.01),
            0.001f
        )
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEv(0.05, 0.01),
            0.001f
        )
    }

    @Test
    fun invalidHdrSceneFractionsFallBackToConservativeBracket() {
        assertEquals(1f, FusionHdrMath.recommendedBracketOffsetEv(Double.NaN, 0.5), 0f)
        assertEquals(1f, FusionHdrMath.recommendedBracketOffsetEv(0.5, Double.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun createsCentreUnderAndOverBracketFromAdvertisedRange() {
        val bracket = FusionHdrMath.createBracket(0, -6, 6, 1f / 3f)
        assertNotNull(bracket)
        assertEquals(listOf(0, -3, 3), bracket!!.map { it.compensationIndex })
        assertEquals(listOf(0f, -1f, 1f), bracket.map { it.offsetEv })
    }

    @Test
    fun clampsBracketToCameraRangeAndKeepsBothSidesOfCentre() {
        val bracket = FusionHdrMath.createBracket(1, 0, 4, 0.5f)
        assertNotNull(bracket)
        assertEquals(listOf(1, 0, 3), bracket!!.map { it.compensationIndex })
        assertEquals(listOf(0f, -0.5f, 1f), bracket.map { it.offsetEv })
    }

    @Test
    fun doesNotOfferBracketWhenEitherExposureDirectionIsUnavailable() {
        assertNull(FusionHdrMath.createBracket(0, 0, 4, 0.5f))
        assertNull(FusionHdrMath.createBracket(0, -4, 0, 0.5f))
        assertNull(FusionHdrMath.createBracket(0, -4, 4, 0f))
    }

    @Test
    fun prefersAnUnclippedExposureForBrightHighlights() {
        val clipped = 0xffffffff.toInt()
        val detailed = 0xff808080.toInt()
        val result = FusionHdrMath.fusePixelForTest(clipped, detailed, clipped)
        val output = (result ushr 16) and 0xff
        assertTrue("Expected highlight detail from the darker frame; got $output", output in 90..175)
    }

    @Test
    fun liftsDeepShadowsUsingTheBrightExposure() {
        val clippedShadow = 0xff050505.toInt()
        val detailed = 0xff808080.toInt()
        val result = FusionHdrMath.fusePixelForTest(clippedShadow, clippedShadow, detailed)
        val output = (result ushr 16) and 0xff
        assertTrue("Expected shadow detail from the brighter frame; got $output", output in 90..175)
    }

    @Test
    fun keepsNeutralAreasNeutral() {
        val neutral = 0xff777777.toInt()
        val result = FusionHdrMath.fusePixelForTest(neutral, neutral, neutral)
        val red = (result ushr 16) and 0xff
        val green = (result ushr 8) and 0xff
        val blue = result and 0xff
        assertTrue(abs(red - green) <= 1)
        assertTrue(abs(green - blue) <= 1)
        assertTrue(abs(red - 119) <= 2)
    }

    @Test
    fun fusionAlwaysReturnsOpaqueByteRangeChannels() {
        val result = FusionHdrMath.fusePixelForTest(
            0xfffefefe.toInt(), 0xff000000.toInt(), 0xff808080.toInt()
        )
        assertEquals(0xff, result ushr 24)
        assertTrue(((result ushr 16) and 0xff) in 0..255)
        assertTrue(((result ushr 8) and 0xff) in 0..255)
        assertTrue((result and 0xff) in 0..255)
    }

    @Test
    fun regionalHdrFusionRetainsMoreCentreDetailForSkinAndFineTexture() {
        val centre = 0xff808080.toInt()
        assertEquals(
            0.70f,
            FusionHdrMath.regionalAlternateExposureWeightForTest(
                centre,
                AdaptivePhotoRegionClassifier.SKIN or
                    AdaptivePhotoRegionClassifier.FINE_TEXTURE
            ),
            0.001f
        )
        assertEquals(
            0.82f,
            FusionHdrMath.regionalAlternateExposureWeightForTest(
                centre, AdaptivePhotoRegionClassifier.SKIN
            ),
            0.001f
        )
        assertEquals(
            0.78f,
            FusionHdrMath.regionalAlternateExposureWeightForTest(
                centre, AdaptivePhotoRegionClassifier.FINE_TEXTURE
            ),
            0.001f
        )
        assertEquals(
            0.94f,
            FusionHdrMath.regionalAlternateExposureWeightForTest(
                centre, AdaptivePhotoRegionClassifier.LANDSCAPE
            ),
            0.001f
        )
    }

    @Test
    fun regionalHdrFusionDoesNotSuppressHighlightOrShadowRecovery() {
        val region = AdaptivePhotoRegionClassifier.SKIN or
            AdaptivePhotoRegionClassifier.FINE_TEXTURE
        assertEquals(
            1f,
            FusionHdrMath.regionalAlternateExposureWeightForTest(0xff050505.toInt(), region),
            0f
        )
        assertEquals(
            1f,
            FusionHdrMath.regionalAlternateExposureWeightForTest(0xffffffff.toInt(), region),
            0f
        )
    }
}
