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
    fun hdrChromaGuardRejectsSameLuminanceDifferentHueMotion() {
        val red = 0xffaa1e1e.toInt()
        val green = 0xff005400.toInt()
        fun luma(pixel: Int): Float =
            (((pixel ushr 16) and 0xff) * 0.2126f +
                ((pixel ushr 8) and 0xff) * 0.7152f +
                (pixel and 0xff) * 0.0722f) / 255f
        assertTrue(
            "Test samples should have nearly identical luminance.",
            abs(luma(red) - luma(green)) < 0.01f
        )
        assertTrue(
            "A same-luma red/green boundary must not be considered the same HDR scene sample.",
            !FusionHdrMath.chromaCompatibleForTest(red, green, 1f)
        )

        val fused = FusionHdrMath.fusePixelWithNormalization(
            centre = red,
            under = green,
            over = red,
            underNormalization = 1f,
            overNormalization = 1f
        )
        assertTrue("The moving green sample must not contaminate the red reference.",
            ((fused ushr 16) and 0xff) > 150)
        assertTrue("The green channel should stay close to the red reference.",
            ((fused ushr 8) and 0xff) < 45)
    }

    @Test
    fun hdrChromaGuardAcceptsExposureScaledSamplesOfTheSameColour() {
        val reference = 0xffaa1e1e.toInt()
        val darkerSameHue = 0xff781515.toInt()
        assertTrue(
            FusionHdrMath.chromaCompatibleForTest(reference, darkerSameHue, 2f)
        )
    }

    @Test
    fun hdrChromaGuardStillChecksUsableChannelsWhenOneHighlightChannelIsClipped() {
        val reference = 0xffff8040.toInt()
        val wrongHue = 0xffff4080.toInt()
        val nearSameHue = 0xffff7f3f.toInt()

        assertTrue(
            "The test pair should contain a clipped red channel.",
            ((reference ushr 16) and 0xff) >= 253 &&
                ((wrongHue ushr 16) and 0xff) >= 253
        )
        assertTrue(
            "Remaining green/blue channels still expose the hue mismatch.",
            !FusionHdrMath.chromaCompatibleForTest(reference, wrongHue, 1f)
        )
        assertTrue(
            "A small variation in the usable channels should remain compatible.",
            FusionHdrMath.chromaCompatibleForTest(reference, nearSameHue, 1f)
        )
    }

    @Test
    fun hdrChromaGuardSkipsNearBlackWhereChromaRatiosAreUnstable() {
        assertTrue(
            FusionHdrMath.chromaCompatibleForTest(
                0xff050505.toInt(),
                0xff101010.toInt(),
                1f
            )
        )
    }


    @Test
    fun hdrSpatialGuardDownweightsAlternateExposureWhenHorizontalOrVerticalEdgeMoves() {
        val centre = 0xff808080.toInt()
        val under = 0xff888888.toInt()
        val over = centre
        val flatUnder = 0xff888888.toInt()
        val alignedOver = centre
        val baseline = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f
        )
        val baselineChannel = (baseline ushr 16) and 0xff

        fun guarded(
            centreLeft: Int,
            centreRight: Int,
            centreAbove: Int,
            centreBelow: Int
        ): Int = FusionHdrMath.fusePixelWithNormalization(
            centre, under, alignedOver, 1f, 1f,
            centreLeft = centreLeft,
            centreRight = centreRight,
            centreAbove = centreAbove,
            centreBelow = centreBelow,
            underLeft = flatUnder,
            underRight = flatUnder,
            underAbove = flatUnder,
            underBelow = flatUnder,
            overLeft = centreLeft,
            overRight = centreRight,
            overAbove = centreAbove,
            overBelow = centreBelow
        )

        val horizontalMismatch = guarded(
            0xff202020.toInt(), 0xffe0e0e0.toInt(), centre, centre
        )
        val verticalMismatch = guarded(
            centre, centre, 0xff202020.toInt(), 0xffe0e0e0.toInt()
        )
        assertTrue(
            "A shifted horizontal edge should reduce the mismatched under-frame contribution.",
            ((horizontalMismatch ushr 16) and 0xff) < baselineChannel
        )
        assertTrue(
            "A shifted vertical edge should reduce the mismatched under-frame contribution.",
            ((verticalMismatch ushr 16) and 0xff) < baselineChannel
        )
    }

    @Test
    fun hdrSpatialGuardKeepsAlignedEdgesAndSkipsFlatNeighbourhoods() {
        val centre = 0xff808080.toInt()
        val under = 0xff888888.toInt()
        val over = centre
        val baseline = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f
        )
        val baselineChannel = (baseline ushr 16) and 0xff
        val left = 0xff303030.toInt()
        val right = 0xffd8d8d8.toInt()

        val aligned = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f,
            centreLeft = left,
            centreRight = right,
            centreAbove = centre,
            centreBelow = centre,
            underLeft = 0xff383838.toInt(),
            underRight = 0xffe0e0e0.toInt(),
            underAbove = under,
            underBelow = under,
            overLeft = left,
            overRight = right,
            overAbove = centre,
            overBelow = centre
        )
        val flat = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f,
            centreLeft = centre,
            centreRight = centre,
            centreAbove = centre,
            centreBelow = centre,
            underLeft = under,
            underRight = under,
            underAbove = under,
            underBelow = under,
            overLeft = over,
            overRight = over,
            overAbove = over,
            overBelow = over
        )
        assertTrue(
            "A consistently aligned edge should retain alternate-exposure averaging.",
            ((aligned ushr 16) and 0xff) >= baselineChannel - 1
        )
        assertEquals("Flat regions should keep the normal multi-frame average.", baseline, flat)
    }

    @Test
    fun hdrSpatialGuardDoesNotReduceClippedHighlightRecovery() {
        val centre = 0xffffffff.toInt()
        val under = 0xff909090.toInt()
        val over = centre
        val baseline = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f
        )
        val guarded = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f,
            centreLeft = 0xff202020.toInt(),
            centreRight = 0xffe0e0e0.toInt(),
            centreAbove = 0xff202020.toInt(),
            centreBelow = 0xffe0e0e0.toInt(),
            underLeft = under,
            underRight = under,
            underAbove = under,
            underBelow = under,
            overLeft = over,
            overRight = over,
            overAbove = over,
            overBelow = over
        )
        assertEquals(
            "Clipped centre highlights must continue to accept alternate-frame detail.",
            baseline,
            guarded
        )
    }

    @Test
    fun hdrWeightedColourAverageUsesLinearLightInsteadOfSrgbMidpoint() {
        val black = 0xff000000.toInt()
        val white = 0xffffffff.toInt()
        val midpoint = FusionHdrMath.weightedComponentForTest(
            centre = black,
            under = black,
            over = white,
            shift = 16,
            centreWeight = 0f,
            underWeight = 1f,
            overWeight = 1f
        )
        // Equal linear-light contributions encode to approximately sRGB 188,
        // not the too-dark sRGB arithmetic midpoint of 128.
        assertTrue("Expected a linear-light midpoint near 188, got $midpoint", midpoint in 187..189)
    }

    @Test
    fun hdrLinearLightBlendPreservesIdenticalInputChannels() {
        val pixel = 0xff494949.toInt()
        val result = FusionHdrMath.weightedComponentForTest(
            centre = pixel,
            under = pixel,
            over = pixel,
            shift = 16,
            centreWeight = 0.2f,
            underWeight = 0.3f,
            overWeight = 0.5f
        )
        assertTrue(kotlin.math.abs(result - 73) <= 1)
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

    @Test
    fun blockSkinOrLandscapeVoteDoesNotChangeNeutralHdrPixels() {
        val centre = 0xff808080.toInt()
        val under = 0xff707070.toInt()
        val over = 0xff909090.toInt()
        val general = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f
        )

        val skinLabelled = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f,
            AdaptivePhotoRegionClassifier.SKIN
        )
        val landscapeLabelled = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f,
            AdaptivePhotoRegionClassifier.LANDSCAPE
        )

        assertEquals(general, skinLabelled)
        assertEquals(general, landscapeLabelled)
    }

}
