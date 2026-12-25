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
    fun fastMotionKeepsHdrBracketNarrowEvenInHighContrastScenes() {
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEv(0.25, 0.08, motionScore = 0.35),
            0.001f
        )
    }

    @Test
    fun invalidMotionKeepsHdrBracketConservative() {
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEv(0.25, 0.08, motionScore = Double.NaN),
            0.001f
        )
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEv(0.25, 0.08, motionScore = Double.POSITIVE_INFINITY),
            0.001f
        )
    }

    @Test
    fun staticHighContrastScenesCanStillUseTheWiderHdrBracket() {
        assertEquals(
            1.33f,
            FusionHdrMath.recommendedBracketOffsetEv(0.25, 0.08, motionScore = 0.05),
            0.001f
        )
    }

    @Test
    fun staleHdrSceneReadingsCannotWidenTheExposureBracket() {
        val highContrastStatic = OfflineSceneReading(
            averageLuminance = 100.0,
            shadowFraction = 0.25,
            highlightFraction = 0.08,
            motionScore = 0.05,
            recommendedExposureEv = 0.0f,
            sceneKind = OfflineSceneKind.HIGH_CONTRAST
        )
        assertEquals(
            1.33f,
            FusionHdrMath.recommendedBracketOffsetEvForScene(highContrastStatic, 1_000L),
            0.001f
        )
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEvForScene(highContrastStatic, 1_201L),
            0.001f
        )
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEvForScene(highContrastStatic, -1L),
            0.001f
        )
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEvForScene(null, 0L),
            0.001f
        )
    }

    @Test
    fun malformedHdrSceneReadingsKeepTheConservativeBracket() {
        val invalidMotion = OfflineSceneReading(
            averageLuminance = 100.0,
            shadowFraction = 0.25,
            highlightFraction = 0.08,
            motionScore = Double.NaN,
            recommendedExposureEv = 0.0f,
            sceneKind = OfflineSceneKind.HIGH_CONTRAST
        )
        val invalidShadow = invalidMotion.copy(
            motionScore = 0.05,
            shadowFraction = Double.POSITIVE_INFINITY
        )
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEvForScene(invalidMotion, 100L),
            0.001f
        )
        assertEquals(
            1f,
            FusionHdrMath.recommendedBracketOffsetEvForScene(invalidShadow, 100L),
            0.001f
        )
    }

    @Test
    fun abortsAdditionalHdrFramesOnlyForFreshStrongMotion() {
        assertTrue(FusionHdrMath.shouldAbortBracketForMotion(0.62, 400L))
        assertTrue(!FusionHdrMath.shouldAbortBracketForMotion(0.30, 400L))
        assertTrue(!FusionHdrMath.shouldAbortBracketForMotion(0.62, 1_500L))
        assertTrue(!FusionHdrMath.shouldAbortBracketForMotion(null, 400L))
        assertTrue(!FusionHdrMath.shouldAbortBracketForMotion(Double.NaN, 400L))
        assertTrue(!FusionHdrMath.shouldAbortBracketForMotion(0.62, -1L))
    }

    @Test
    fun invalidHdrSceneFractionsFallBackToConservativeBracket() {
        assertEquals(1f, FusionHdrMath.recommendedBracketOffsetEv(Double.NaN, 0.5), 0f)
        assertEquals(1f, FusionHdrMath.recommendedBracketOffsetEv(0.5, Double.POSITIVE_INFINITY), 0f)
    }


    @Test
    fun alignmentConfidenceComparesAgainstNextDistinctPeak() {
        val errors = FloatArray(25) { 0.20f }
        val bestIndex = 12
        errors[bestIndex] = 0.010f
        // Immediate neighbours belong to the same broad peak.
        errors[6] = 0.0105f
        errors[7] = 0.011f
        errors[8] = 0.012f
        errors[11] = 0.0102f
        errors[13] = 0.0103f
        errors[16] = 0.011f
        errors[17] = 0.012f
        errors[18] = 0.0104f

        val secondDistinct = FusionHdrMath.secondBestDistinctAlignmentError(
            errors, side = 5, bestIndex = bestIndex
        )

        assertEquals(0.20f, secondDistinct, 0.0001f)
        assertTrue(FusionHdrMath.isAlignmentReliable(errors[bestIndex], secondDistinct))
    }

    @Test
    fun repeatedEqualPeaksRemainAmbiguous() {
        val errors = FloatArray(49) { 0.02f }
        errors[24] = 0.01f
        errors[0] = 0.01f
        val secondDistinct = FusionHdrMath.secondBestDistinctAlignmentError(
            errors, side = 7, bestIndex = 24
        )

        assertEquals(0.01f, secondDistinct, 0.0001f)
        assertTrue(!FusionHdrMath.isAlignmentReliable(errors[24], secondDistinct))
    }

    @Test
    fun invalidAlignmentErrorMapsFailClosed() {
        assertTrue(
            FusionHdrMath.secondBestDistinctAlignmentError(
                FloatArray(8), side = 3, bestIndex = 0
            ).isInfinite()
        )
        assertTrue(
            FusionHdrMath.secondBestDistinctAlignmentError(
                FloatArray(9), side = 3, bestIndex = 9
            ).isInfinite()
        )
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
    fun calibratesFusionUsingActualIsoAndShutterInsteadOfRequestedEv() {
        val calibration = FusionHdrMath.calibrateActualExposure(
            centre = StillCaptureExposure(iso = 100, exposureTimeNs = 10_000_000L, flashFired = false),
            under = StillCaptureExposure(iso = 200, exposureTimeNs = 2_500_000L, flashFired = false),
            over = StillCaptureExposure(iso = 100, exposureTimeNs = 20_000_000L, flashFired = false)
        )

        assertNotNull(calibration)
        assertEquals(-1f, calibration!!.underOffsetEv, 0.001f)
        assertEquals(1f, calibration.overOffsetEv, 0.001f)
        assertEquals(2f, calibration.underNormalization, 0.01f)
        assertEquals(0.5f, calibration.overNormalization, 0.01f)
    }

    @Test
    fun refusesFusionWhenActualBracketIsReversedOrTooSmall() {
        val centre = StillCaptureExposure(100, 10_000_000L, false)
        val darker = StillCaptureExposure(100, 5_000_000L, false)
        val brighter = StillCaptureExposure(100, 20_000_000L, false)
        assertNull(FusionHdrMath.calibrateActualExposure(centre, brighter, darker))
        assertNull(
            FusionHdrMath.calibrateActualExposure(
                centre,
                StillCaptureExposure(100, 9_000_000L, false),
                brighter
            )
        )
    }

    @Test
    fun refusesFusionWhenActualExposureMetadataIsMissingInvalidOrFlashFired() {
        val centre = StillCaptureExposure(100, 10_000_000L, false)
        val darker = StillCaptureExposure(100, 5_000_000L, false)
        val brighter = StillCaptureExposure(100, 20_000_000L, false)
        assertNull(FusionHdrMath.calibrateActualExposure(centre, darker.copy(iso = null), brighter))
        assertNull(FusionHdrMath.calibrateActualExposure(centre, darker.copy(exposureTimeNs = 0L), brighter))
        assertNull(FusionHdrMath.calibrateActualExposure(centre, darker, brighter.copy(flashFired = true)))
        assertNull(FusionHdrMath.calibrateActualExposure(centre, darker.copy(flashFired = null), brighter))
    }

    @Test
    fun refusesExposureOffsetsOutsideTheSafeNormalizationRange() {
        val centre = StillCaptureExposure(100, 10_000_000L, false)
        val tooDark = StillCaptureExposure(100, 1_000_000L, false)
        val tooBright = StillCaptureExposure(100, 100_000_000L, false)
        assertNull(FusionHdrMath.calibrateActualExposure(centre, tooDark, tooBright))
    }

    @Test
    fun bilinearSamplingPreservesIntegerCoordinatePixels() {
        val pixel = 0xff3579bdu.toInt()
        assertEquals(
            pixel,
            FusionHdrMath.interpolateBilinearArgb(
                pixel, 0xffffffff.toInt(), 0xff000000.toInt(), 0xff123456.toInt(), 0f, 0f
            )
        )
        assertEquals(
            pixel,
            FusionHdrMath.interpolateBilinearArgb(pixel, pixel, pixel, pixel, 0.37f, 0.82f)
        )
    }

    @Test
    fun bilinearSamplingInterpolatesFourNeighboursAtHalfPixel() {
        val result = FusionHdrMath.interpolateBilinearArgb(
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
    fun bilinearSamplingRejectsInvalidFractionsByReturningTopLeft() {
        val reference = 0xff123456.toInt()
        assertEquals(
            reference,
            FusionHdrMath.interpolateBilinearArgb(
                reference, 0xffffffff.toInt(), 0, 0, Float.NaN, 0.5f
            )
        )
        assertEquals(
            reference,
            FusionHdrMath.interpolateBilinearArgb(
                reference, 0xffffffff.toInt(), 0, 0, 0.5f, 1.1f
            )
        )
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
    fun doesNotRejectSameColourAcrossDifferentExposureLevels() {
        val centre = 0xff808080.toInt()
        val darker = 0xff404040.toInt()
        val brighter = 0xffb0b0b0.toInt()
        assertTrue(!FusionHdrMath.isGhostSampleForTest(centre, darker, 2f))
        assertTrue(!FusionHdrMath.isGhostSampleForTest(centre, brighter, 0.73f))
    }

    @Test
    fun pixelFusionKeepsCentreColourWhenAlternateFrameIsAChromaticGhost() {
        val centre = 0xff808080.toInt()
        val movingOrange = 0xffc8503c.toInt()
        val result = FusionHdrMath.fusePixelWithNormalization(
            centre, movingOrange, centre, 1.2f, 1f
        )
        val red = (result ushr 16) and 0xff
        val green = (result ushr 8) and 0xff
        val blue = result and 0xff
        assertTrue(kotlin.math.abs(red - green) <= 4)
        assertTrue(kotlin.math.abs(green - blue) <= 4)
    }

    @Test
    fun rejectsMovingColourWithSimilarExposureNormalizedBrightness() {
        val centre = 0xff808080.toInt()
        val movingOrange = 0xffc8503c.toInt()
        assertTrue(
            FusionHdrMath.isGhostSampleForTest(centre, movingOrange, 1.2f)
        )
    }

    @Test
    fun rejectsLargeExposureNormalizedLuminanceDisagreement() {
        val centre = 0xff808080.toInt()
        val inconsistent = 0xff282828.toInt()
        assertTrue(FusionHdrMath.isGhostSampleForTest(centre, inconsistent, 1f))
    }

    @Test
    fun doesNotUseUnstableChromaForNearBlackOrClippedCentrePixels() {
        val black = 0xff050505.toInt()
        val white = 0xfffefefe.toInt()
        val colour = 0xffc8503c.toInt()
        assertTrue(!FusionHdrMath.isGhostSampleForTest(black, colour, 1f))
        assertTrue(!FusionHdrMath.isGhostSampleForTest(white, colour, 1f))
    }

    @Test
    fun hdrRegionProtectionKeepsWellExposedSkinTextureCloserToCentre() {
        val centre = 0xff808080.toInt()
        val under = 0xff686868.toInt()
        val over = 0xffa0a0a0.toInt()
        val general = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f
        )
        val skinTexture = FusionHdrMath.fusePixelWithNormalization(
            centre, under, over, 1f, 1f,
            AdaptivePhotoRegionClassifier.SKIN or
                AdaptivePhotoRegionClassifier.FINE_TEXTURE
        )
        val centreLuma = centre and 0xff
        val generalLuma = general and 0xff
        val protectedLuma = skinTexture and 0xff

        assertTrue(
            "Skin/detail areas should keep more centre-frame local structure.",
            kotlin.math.abs(protectedLuma - centreLuma) <
                kotlin.math.abs(generalLuma - centreLuma)
        )
    }

    @Test
    fun hdrRegionProtectionNeverSuppressesClippedHighlightRecovery() {
        val clippedCentre = 0xffffffff.toInt()
        val under = 0xff909090.toInt()
        val over = 0xffffffff.toInt()
        val general = FusionHdrMath.fusePixelWithNormalization(
            clippedCentre, under, over, 1f, 1f
        )
        val protected = FusionHdrMath.fusePixelWithNormalization(
            clippedCentre, under, over, 1f, 1f,
            AdaptivePhotoRegionClassifier.SKIN or
                AdaptivePhotoRegionClassifier.FINE_TEXTURE
        )

        assertEquals(general, protected)
        assertEquals(
            1f,
            FusionHdrMath.regionalAlternateExposureWeightForTest(
                clippedCentre,
                AdaptivePhotoRegionClassifier.SKIN or
                    AdaptivePhotoRegionClassifier.FINE_TEXTURE
            ),
            0.001f
        )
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
}
