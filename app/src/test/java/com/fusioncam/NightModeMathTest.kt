package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightModeMathTest {
    @Test
    fun regionCuesDownweightNightModeTemporalContributions() {
        val general = NightModeMath.regionTemporalConfidenceWeightForTest(0)
        val skin = NightModeMath.regionTemporalConfidenceWeightForTest(
            AdaptivePhotoRegionClassifier.SKIN
        )
        val texture = NightModeMath.regionTemporalConfidenceWeightForTest(
            AdaptivePhotoRegionClassifier.FINE_TEXTURE
        )
        val skinTexture = NightModeMath.regionTemporalConfidenceWeightForTest(
            AdaptivePhotoRegionClassifier.SKIN or
                AdaptivePhotoRegionClassifier.FINE_TEXTURE
        )
        val landscape = NightModeMath.regionTemporalConfidenceWeightForTest(
            AdaptivePhotoRegionClassifier.LANDSCAPE
        )

        assertEquals(1f, general, 0.001f)
        assertTrue(skinTexture < skin)
        assertTrue(skinTexture < texture)
        assertTrue(texture < landscape)
        assertTrue(landscape < general)
    }

    @Test
    fun nightFusionKeepsFineRegionCloserToReferenceThanGeneralRegion() {
        // Use an actual skin-range reference: the per-pixel colour guard must
        // reject the skin label on neutral or unrelated pixels.
        val reference = 0xffd2a587.toInt()
        val samples = intArrayOf(
            reference,
            0xffdcaf91.toInt(),
            0xffe2b597.toInt(),
            0xffdeb193.toInt(),
            0xffe0b395.toInt()
        )
        assertTrue(AdaptivePhotoRegionClassifier.isSkinLikeForTest(reference))
        assertTrue(
            (AdaptivePhotoRegionClassifier.refineMaskForPixel(
                reference,
                AdaptivePhotoRegionClassifier.SKIN or
                    AdaptivePhotoRegionClassifier.FINE_TEXTURE
            ) and AdaptivePhotoRegionClassifier.SKIN) != 0
        )

        val general = NightModeMath.fuseAlignedPixel(samples, sampleCount = 5)
        val skinTexture = NightModeMath.fuseAlignedPixel(
            samples,
            sampleCount = 5,
            regionMask = AdaptivePhotoRegionClassifier.SKIN or
                AdaptivePhotoRegionClassifier.FINE_TEXTURE
        )
        fun luminance(pixel: Int): Float =
            ((pixel ushr 16 and 0xff) * 0.2126f +
                (pixel ushr 8 and 0xff) * 0.7152f +
                (pixel and 0xff) * 0.0722f)

        val generalLuma = luminance(general)
        val protectedLuma = luminance(skinTexture)
        val referenceLuma = luminance(reference)

        assertTrue("General areas should benefit from temporal averaging.", generalLuma > referenceLuma)
        assertTrue("Skin/detail regions should retain more of the reference detail.", protectedLuma < generalLuma)
        assertTrue("Protected regions should still receive some noise averaging.", protectedLuma > referenceLuma)
    }

    @Test
    fun averagesThreeConsistentDarkFramesInLinearLight() {
        val reference = 0xff404040.toInt()
        val result = NightModeMath.fuseAlignedPixel(
            intArrayOf(reference, 0xff3c3c3c.toInt(), 0xff444444.toInt()),
            sampleCount = 3
        )
        val output = (result ushr 16) and 0xff
        assertTrue(output in 62..66)
        assertTrue(kotlin.math.abs(output - 64) <= 2)
        assertEquals(0xff, result ushr 24)
    }

    @Test
    fun bilinearInterpolationKeepsExactIntegerSamplesUnchanged() {
        val pixel = 0xff3579bdu.toInt()
        assertEquals(
            pixel,
            NightModeMath.interpolateBilinearArgb(
                pixel, 0xffffffff.toInt(), 0xff000000.toInt(), 0xff123456.toInt(), 0f, 0f
            )
        )
        assertEquals(
            pixel,
            NightModeMath.interpolateBilinearArgb(pixel, pixel, pixel, pixel, 0.37f, 0.82f)
        )
    }

    @Test
    fun bilinearInterpolationBlendsFourNeighboursAtHalfPixel() {
        val result = NightModeMath.interpolateBilinearArgb(
            0xff000000.toInt(),
            0xff646464.toInt(),
            0xffc8c8c8.toInt(),
            0xffffffff.toInt(),
            0.5f,
            0.5f
        )
        assertEquals(139, (result ushr 16) and 0xff)
        assertEquals(139, (result ushr 8) and 0xff)
        assertEquals(139, result and 0xff)
        assertEquals(0xff, result ushr 24)
    }

    @Test
    fun bilinearLumaInterpolationUsesTheSameFractionalCoordinates() {
        val result = NightModeMath.interpolateBilinearLumaPixel(
            0xff0a0a0a.toInt(),
            0xff1e1e1e.toInt(),
            0xff323232.toInt(),
            0xff464646.toInt(),
            0.5f,
            0.5f
        )
        assertEquals(40, (result ushr 16) and 0xff)
        assertEquals(40, (result ushr 8) and 0xff)
        assertEquals(40, result and 0xff)
        assertEquals(0xff, result ushr 24)
    }

    @Test
    fun bilinearLumaInterpolationPreservesIntegerCoordinates() {
        val pixel = 0xff5a5a5a.toInt()
        val result = NightModeMath.interpolateBilinearLumaPixel(
            pixel, 0xffeeeeee.toInt(), 0xff000000.toInt(), 0xffffffff.toInt(),
            0f, 0f
        )
        assertEquals(90, (result ushr 16) and 0xff)
    }

    @Test
    fun bilinearInterpolationRejectsInvalidFractionsSafely() {
        val reference = 0xff123456.toInt()
        assertEquals(
            reference,
            NightModeMath.interpolateBilinearArgb(
                reference, 0xffffffff.toInt(), 0, 0, Float.NaN, 0.5f
            )
        )
        assertEquals(
            reference,
            NightModeMath.interpolateBilinearArgb(
                reference, 0xffffffff.toInt(), 0, 0, 0.5f, 1.1f
            )
        )
    }

    @Test
    fun downweightsAcceptedSamplesThatDifferMoreFromTheReference() {
        val reference = 0xff808080.toInt()
        val closeSample = 0xff828282.toInt()
        val distantSample = 0xffa0a0a0.toInt()

        val closeWeight = NightModeMath.temporalConfidenceWeightForTest(reference, closeSample)
        val distantWeight = NightModeMath.temporalConfidenceWeightForTest(reference, distantSample)

        assertTrue(closeWeight > distantWeight)
        assertTrue(distantWeight >= 0.05f)
        assertTrue(closeWeight <= 1f)
    }

    @Test
    fun confidenceWeightedFusionSuppressesAcceptedTemporalOutlier() {
        val reference = 0xff808080.toInt()
        val result = NightModeMath.fuseAlignedPixel(
            intArrayOf(
                reference,
                0xff828282.toInt(),
                0xff818181.toInt(),
                0xffa0a0a0.toInt(),
                0xff808080.toInt()
            ),
            sampleCount = 5
        )
        val output = (result ushr 16) and 0xff

        assertTrue("Expected a result brighter than the reference noise floor.", output >= 128)
        assertTrue("A weak outlier should not pull the blend toward an equal-weight average.", output < 136)
    }

    @Test
    fun downweightsCandidateWhoseLocalEdgePatternDoesNotMatch() {
        val reference = intArrayOf(
            0xff808080.toInt(),
            0xff404040.toInt(),
            0xffc0c0c0.toInt(),
            0xff808080.toInt(),
            0xff808080.toInt()
        )
        val matching = intArrayOf(
            0xff828282.toInt(),
            0xff424242.toInt(),
            0xffc2c2c2.toInt(),
            0xff828282.toInt(),
            0xff828282.toInt()
        )
        val shiftedEdge = intArrayOf(
            0xff828282.toInt(),
            0xffc2c2c2.toInt(),
            0xff424242.toInt(),
            0xff828282.toInt(),
            0xff828282.toInt()
        )

        val matchingWeight = NightModeMath.spatialConfidenceWeightForTest(reference, matching)
        val shiftedEdgeWeight = NightModeMath.spatialConfidenceWeightForTest(reference, shiftedEdge)

        assertTrue(matchingWeight > shiftedEdgeWeight)
        assertTrue(shiftedEdgeWeight >= 0.05f)
        assertTrue(matchingWeight <= 1f)
    }

    @Test
    fun spatialConfidenceRejectsShiftedColourEdgesWithAlmostEqualLuminance() {
        val red = 0xffaa1e1e.toInt()
        // This green is chosen to match red's fast luma within one code value.
        val green = 0xff007d00.toInt()
        val redLuma = (170 * 77 + 30 * 150 + 30 * 29 + 128) shr 8
        val greenLuma = (125 * 150 + 128) shr 8
        assertTrue(kotlin.math.abs(redLuma - greenLuma) <= 1)

        val neutral = 0xff808080.toInt()
        val reference = intArrayOf(red, red, green, neutral, neutral)
        val matching = intArrayOf(red, red, green, neutral, neutral)
        // The centre pixel stays red, but a same-luma colour edge reverses sides.
        val shiftedColourEdge = intArrayOf(red, green, red, neutral, neutral)

        val matchingWeight = NightModeMath.spatialConfidenceWeightForTest(reference, matching)
        val shiftedWeight = NightModeMath.spatialConfidenceWeightForTest(
            reference, shiftedColourEdge
        )

        assertTrue("Matching colour structure should retain high confidence.", matchingWeight > 0.9f)
        assertTrue(
            "Opposing chroma edges must be downweighted even when luma edges look identical.",
            shiftedWeight < matchingWeight
        )
        assertTrue(shiftedWeight <= 0.15f)
    }

    @Test
    fun rejectsMovingObjectWithDifferentColourAtSimilarBrightness() {
        val neutral = 0xff808080.toInt()
        val movingOrange = 0xffc8503c.toInt()
        assertFalse(NightModeMath.isCompatibleForTest(neutral, movingOrange))
    }

    @Test
    fun rejectsSaturatedMovingColoursWithNearlyNeutralLuminance() {
        val neutral = 0xff808080.toInt()
        assertFalse(NightModeMath.isCompatibleForTest(neutral, 0xffff0000.toInt()))
        assertFalse(NightModeMath.isCompatibleForTest(neutral, 0xff0000ff.toInt()))
    }

    @Test
    fun rejectsLargeLuminanceOutliers() {
        assertFalse(
            NightModeMath.isCompatibleForTest(
                0xff606060.toInt(),
                0xfff0f0f0.toInt()
            )
        )
    }

    @Test
    fun fallsBackToReferenceWhenTooFewFramesAgree() {
        val reference = 0xff808080.toInt()
        val result = NightModeMath.fuseAlignedPixel(
            intArrayOf(reference, 0xffc8503c.toInt(), 0xfff0f0f0.toInt()),
            sampleCount = 3
        )
        assertEquals(reference, result)
    }

    @Test
    fun ignoresUnrequestedBufferTailAndRejectsInvalidFrameCounts() {
        val reference = 0xff404040.toInt()
        val samples = intArrayOf(
            reference,
            0xff3c3c3c.toInt(),
            0xff444444.toInt(),
            0xffffffff.toInt()
        )
        val result = NightModeMath.fuseAlignedPixel(samples, sampleCount = 3)
        val withoutTail = NightModeMath.fuseAlignedPixel(samples.copyOfRange(0, 3), sampleCount = 3)
        assertEquals(withoutTail, result)
        assertEquals(reference, NightModeMath.fuseAlignedPixel(samples, sampleCount = 2))
        assertEquals(reference, NightModeMath.fuseAlignedPixel(samples, sampleCount = 8))
        assertEquals(0, NightModeMath.fuseAlignedPixel(intArrayOf(), sampleCount = 0))
    }

    @Test
    fun keepsUniformPixelsAndAlphaStable() {
        val pixel = 0x7f303030
        assertEquals(
            pixel,
            NightModeMath.fuseAlignedPixel(
                intArrayOf(pixel, pixel, pixel),
                sampleCount = 3
            )
        )
    }

    @Test
    fun nearBlackSamplesAvoidUnstableChromaticityRatios() {
        assertTrue(
            NightModeMath.isCompatibleForTest(
                0xff050505.toInt(),
                0xff101010.toInt()
            )
        )
    }

    @Test
    fun blockSkinOrLandscapeVoteDoesNotReduceDenoisingForNeutralPixels() {
        val samples = intArrayOf(
            0xff808080.toInt(),
            0xff858585.toInt(),
            0xff878787.toInt(),
            0xff848484.toInt(),
            0xff868686.toInt()
        )
        val general = NightModeMath.fuseAlignedPixel(samples, sampleCount = 5)
        val skinLabelled = NightModeMath.fuseAlignedPixel(
            samples, sampleCount = 5,
            regionMask = AdaptivePhotoRegionClassifier.SKIN
        )
        val landscapeLabelled = NightModeMath.fuseAlignedPixel(
            samples, sampleCount = 5,
            regionMask = AdaptivePhotoRegionClassifier.LANDSCAPE
        )

        assertEquals(general, skinLabelled)
        assertEquals(general, landscapeLabelled)
    }

}
