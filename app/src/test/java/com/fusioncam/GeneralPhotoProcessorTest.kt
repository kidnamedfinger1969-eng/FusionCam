package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneralPhotoProcessorTest {
    @Test
    fun adaptiveLuminanceDenoiseReducesLowContrastShadowNoise() {
        val centre = 0xff242424.toInt()
        val result = GeneralPhotoProcessor.denoiseLuminanceForTest(
            centre,
            0xff1e1e1e.toInt(),
            0xff212121.toInt(),
            0xff232323.toInt(),
            0xff202020.toInt()
        )
        val centreY = 36f
        val neighbourMean = (30f + 33f + 35f + 32f) / 4f
        assertTrue(kotlin.math.abs(result - neighbourMean) < kotlin.math.abs(centreY - neighbourMean))
        assertTrue(result < centreY)
    }

    @Test
    fun adaptiveLuminanceDenoisePreservesStrongEdges() {
        val centre = 0xffb4b4b4.toInt()
        val result = GeneralPhotoProcessor.denoiseLuminanceForTest(
            centre,
            0xff3c3c3c.toInt(),
            0xff414141.toInt(),
            0xff464646.toInt(),
            0xffaaaaaa.toInt()
        )
        assertEquals(180f, result, 0.001f)
    }

    @Test
    fun adaptiveLuminanceDenoiseDoesNotAlterUniformPixels() {
        val pixel = 0xff303030.toInt()
        assertEquals(
            48f,
            GeneralPhotoProcessor.denoiseLuminanceForTest(pixel, pixel, pixel, pixel, pixel),
            0.001f
        )
    }

    @Test
    fun preservesSelectedJpegQualityAndClampsInvalidValues() {
        assertEquals(100, GeneralPhotoProcessor.normalizeJpegQuality(100))
        assertEquals(95, GeneralPhotoProcessor.normalizeJpegQuality(95))
        assertEquals(85, GeneralPhotoProcessor.normalizeJpegQuality(85))
        assertEquals(1, GeneralPhotoProcessor.normalizeJpegQuality(0))
        assertEquals(100, GeneralPhotoProcessor.normalizeJpegQuality(101))
    }

    @Test
    fun chromaDenoiseRejectsSimilarBrightnessAcrossStrongColourEdges() {
        // These red and green pixels have almost identical luma but very different chroma.
        val red = 0xffaa1e1e.toInt()
        val green = 0xff005400.toInt()
        val redLuma = 170 * 0.2126f + 30 * 0.7152f + 30 * 0.0722f
        val greenLuma = 84 * 0.7152f
        assertTrue(kotlin.math.abs(redLuma - greenLuma) < 2f)
        assertTrue(
            "A same-luma colour boundary must not be treated as a denoise neighbour.",
            !GeneralPhotoProcessor.chromaNeighbourCompatibleForTest(red, green)
        )
    }

    @Test
    fun chromaDenoiseStillAcceptsSmallColourNoiseWithinOneSurface() {
        val centre = 0xff808080.toInt()
        val nearbyColourNoise = 0xff847f82.toInt()
        assertTrue(
            GeneralPhotoProcessor.chromaNeighbourCompatibleForTest(centre, nearbyColourNoise)
        )
    }

    @Test
    fun keepsAlphaAndProducesValidChannelValues() {
        val result = GeneralPhotoProcessor.enhancePixelForTest(
            center = 0x7f7890a8,
            left = 0x7f7088a0,
            right = 0x7f8098b0,
            above = 0x7f748ca4,
            below = 0x7f7c94ac
        )
        assertEquals(0x7f, result ushr 24)
        assertTrue(((result ushr 16) and 0xff) in 0..255)
        assertTrue(((result ushr 8) and 0xff) in 0..255)
        assertTrue((result and 0xff) in 0..255)
    }

    @Test
    fun keepsNeutralGrayNeutralInAFlatArea() {
        val gray = 0xff808080.toInt()
        val result = GeneralPhotoProcessor.enhancePixelForTest(gray, gray, gray, gray, gray)
        val red = (result ushr 16) and 0xff
        val green = (result ushr 8) and 0xff
        val blue = result and 0xff
        assertTrue(kotlin.math.abs(red - green) <= 1)
        assertTrue(kotlin.math.abs(green - blue) <= 1)
        assertTrue(kotlin.math.abs(red - 128) <= 3)
    }

    @Test
    fun diagonalChromaEdgesDoNotBleedAcrossSimilarBrightnessColours() {
        val red = 0xffaa1e1e.toInt()
        // Green is chosen to have almost the same luma as red, but a very
        // different chroma signature.
        val green = 0xff005400.toInt()
        val redLuma = 170 * 0.2126f + 30 * 0.7152f + 30 * 0.0722f
        val greenLuma = 84 * 0.7152f
        assertTrue(kotlin.math.abs(redLuma - greenLuma) < 2f)

        val cardinalOnly = GeneralPhotoProcessor.enhancePixelForTest(
            center = red, left = red, right = red, above = red, below = red,
            regionMaskOverride = 0,
            upperLeft = red, upperRight = red, lowerLeft = red, lowerRight = red
        )
        val diagonalDifferentHue = GeneralPhotoProcessor.enhancePixelForTest(
            center = red, left = red, right = red, above = red, below = red,
            regionMaskOverride = 0,
            upperLeft = green, upperRight = green, lowerLeft = green, lowerRight = green
        )

        assertEquals(
            "Diagonal same-luma colour edges must be rejected by chroma denoising.",
            cardinalOnly,
            diagonalDifferentHue
        )
    }

    @Test
    fun flashFiredSoftensBrightSkinHighlightsWithoutAffectingOrdinaryProcessing() {
        val skinHighlight = 0xfff5d0b0.toInt()
        fun luminance(pixel: Int): Float =
            ((pixel ushr 16) and 0xff) * 0.2126f +
                ((pixel ushr 8) and 0xff) * 0.7152f +
                (pixel and 0xff) * 0.0722f
        fun render(flashCapture: Boolean): Int = GeneralPhotoProcessor.enhancePixelForTest(
            center = skinHighlight,
            left = skinHighlight,
            right = skinHighlight,
            above = skinHighlight,
            below = skinHighlight,
            regionMaskOverride = AdaptivePhotoRegionClassifier.SKIN,
            flashCapture = flashCapture
        )

        val ordinary = render(flashCapture = false)
        val flash = render(flashCapture = true)
        assertTrue("Confirmed flash should gently compress bright skin highlights.", luminance(flash) < luminance(ordinary))
        assertTrue("The soft knee must remain subtle.", luminance(ordinary) - luminance(flash) <= 12.1f)
        assertTrue("Skin must remain naturally bright rather than being grayed out.", luminance(flash) > 190f)
    }

    @Test
    fun flashHighlightProtectionDoesNotDarkenNonSkinPixelsOrUnclassifiedSkin() {
        val green = 0xffa0d080.toInt()
        val skin = 0xfff5d0b0.toInt()
        fun render(pixel: Int, mask: Int): Int = GeneralPhotoProcessor.enhancePixelForTest(
            center = pixel, left = pixel, right = pixel, above = pixel, below = pixel,
            regionMaskOverride = mask, flashCapture = true
        )
        assertEquals(
            render(green, AdaptivePhotoRegionClassifier.SKIN),
            GeneralPhotoProcessor.enhancePixelForTest(
                center = green, left = green, right = green, above = green, below = green,
                regionMaskOverride = AdaptivePhotoRegionClassifier.SKIN, flashCapture = false
            )
        )
        assertEquals(
            render(skin, 0),
            GeneralPhotoProcessor.enhancePixelForTest(
                center = skin, left = skin, right = skin, above = skin, below = skin,
                regionMaskOverride = 0, flashCapture = false
            )
        )
    }


    @Test
    fun sharpeningDeltaIsBoundedByLocalContrastToReduceEdgeHalos() {
        assertEquals(
            "A strong edge must not receive an unbounded sharpening overshoot.",
            8f,
            GeneralPhotoProcessor.limitSharpenDeltaForTest(24f, 80f),
            0.001f
        )
        assertEquals(
            -8f,
            GeneralPhotoProcessor.limitSharpenDeltaForTest(-24f, 80f),
            0.001f
        )
    }

    @Test
    fun smallSharpeningChangesWithinTheLocalBudgetRemainUnchanged() {
        assertEquals(
            3f,
            GeneralPhotoProcessor.limitSharpenDeltaForTest(3f, 80f),
            0.001f
        )
    }

    @Test
    fun flatAreasReceiveOnlyATinySharpeningBudget() {
        assertEquals(
            1f,
            GeneralPhotoProcessor.limitSharpenDeltaForTest(12f, 10f),
            0.001f
        )
    }


    @Test
    fun flatNeighbourhoodDoesNotGetAggressivelySharpened() {
        val pixel = 0xff707070.toInt()
        val result = GeneralPhotoProcessor.enhancePixelForTest(pixel, pixel, pixel, pixel, pixel)
        val outputLuma = (result ushr 16) and 0xff
        assertTrue(kotlin.math.abs(outputLuma - 112) <= 3)
    }

    @Test
    fun edgeDetailReceivesARestrainedSharpeningResponse() {
        val center = 0xffb0b0b0.toInt()
        val dark = 0xff606060.toInt()
        val result = GeneralPhotoProcessor.enhancePixelForTest(center, dark, dark, dark, dark)
        val output = (result ushr 16) and 0xff
        assertTrue(output > 176)
        assertTrue(output < 220)
    }

    @Test
    fun uniformPixelRemainsWithinByteRangeAtBlackAndWhiteLimits() {
        val black = 0xff000000.toInt()
        val white = 0xffffffff.toInt()
        val processedBlack = GeneralPhotoProcessor.enhancePixelForTest(black, black, black, black, black)
        val processedWhite = GeneralPhotoProcessor.enhancePixelForTest(white, white, white, white, white)
        assertEquals(0, processedBlack and 0xff)
        assertEquals(255, processedWhite and 0xff)
    }

    @Test
    fun eightNeighbourDenoiserUsesDiagonalEvidenceInSmoothShadows() {
        val centre = 0xff242424.toInt()
        val result = GeneralPhotoProcessor.denoiseLuminanceEightNeighbourForTest(
            centre,
            0xff202020.toInt(),
            0xff212121.toInt(),
            0xff222222.toInt(),
            0xff232323.toInt(),
            0xff212121.toInt(),
            0xff252525.toInt(),
            0xff222222.toInt(),
            0xff202020.toInt()
        )

        assertTrue(result < 36f)
        assertTrue(result > 35f)
    }

    @Test
    fun eightNeighbourDenoiserUsesLessSmoothingWhenOnlyMinimumSupportAgrees() {
        val centre = 0xff242424.toInt()
        val similar = 0xff1e1e1e.toInt()
        val distant = 0xff606060.toInt()

        val minimumSupport = GeneralPhotoProcessor.denoiseLuminanceEightNeighbourForTest(
            centre,
            similar, similar, distant,
            similar, similar,
            distant, similar, distant
        )
        val fullSupport = GeneralPhotoProcessor.denoiseLuminanceEightNeighbourForTest(
            centre,
            similar, similar, similar,
            similar, similar,
            similar, similar, similar
        )

        assertTrue(
            "Five agreeing neighbours should produce gentler smoothing than eight.",
            minimumSupport > fullSupport
        )
        assertTrue(
            "Minimum support should still reduce smooth shadow noise slightly.",
            minimumSupport < 36f
        )
    }

    @Test
    fun eightNeighbourLuminanceDenoiserRejectsSimilarLumaAcrossStrongColourEdges() {
        val centre = 0xffaa1e1e.toInt()
        val green = 0xff005400.toInt()
        val centreLuma = 170 * 0.2126f + 30 * 0.7152f + 30 * 0.0722f
        val greenLuma = 84 * 0.7152f
        assertTrue(kotlin.math.abs(centreLuma - greenLuma) < 2f)

        val result = GeneralPhotoProcessor.denoiseLuminanceEightNeighbourForTest(
            centre,
            green, green, green,
            green, green,
            green, green, green
        )

        assertEquals(
            "Different-colour neighbours must not influence luma denoising.",
            centreLuma,
            result,
            0.001f
        )
    }

    @Test
    fun eightNeighbourDenoiserKeepsEdgesWhenFewerThanFiveNeighboursAgree() {
        val centre = 0xffb4b4b4.toInt()
        val result = GeneralPhotoProcessor.denoiseLuminanceEightNeighbourForTest(
            centre,
            0xff3c3c3c.toInt(),
            0xff414141.toInt(),
            0xff464646.toInt(),
            0xff484848.toInt(),
            0xffb0b0b0.toInt(),
            0xffb4b4b4.toInt(),
            0xffb6b6b6.toInt(),
            0xffb8b8b8.toInt()
        )

        assertEquals(180f, result, 0.001f)
    }

    @Test
    fun texturedSkinRegionKeepsMoreDetailThanFlatSkinWithoutTextureOnlySharpening() {
        val center = 0xffc68669.toInt()
        val dark = 0xff80503e.toInt()
        val light = 0xfff0ae96.toInt()

        fun enhanced(mask: Int): Int = GeneralPhotoProcessor.enhancePixelForTest(
            center = center,
            left = dark,
            right = dark,
            above = dark,
            below = light,
            regionMaskOverride = mask
        )

        fun luminance(pixel: Int): Float =
            ((pixel ushr 16) and 0xff) * 0.2126f +
                ((pixel ushr 8) and 0xff) * 0.7152f +
                (pixel and 0xff) * 0.0722f

        val skinOnly = luminance(enhanced(AdaptivePhotoRegionClassifier.SKIN))
        val skinWithTexture = luminance(
            enhanced(
                AdaptivePhotoRegionClassifier.SKIN or
                    AdaptivePhotoRegionClassifier.FINE_TEXTURE
            )
        )
        val textureOnly = luminance(enhanced(AdaptivePhotoRegionClassifier.FINE_TEXTURE))

        assertTrue("Texture inside skin should retain more local detail.", skinWithTexture > skinOnly + 0.5f)
        assertTrue("Skin texture should remain gentler than texture-only sharpening.", skinWithTexture < textureOnly)
    }


    @Test
    fun blockSkinVoteDoesNotApplySkinFinishingToNeutralPixels() {
        val neutral = 0xff777777.toInt()
        fun render(mask: Int): Int = GeneralPhotoProcessor.enhancePixelForTest(
            center = neutral,
            left = neutral,
            right = neutral,
            above = neutral,
            below = neutral,
            regionMaskOverride = mask
        )

        assertEquals(render(0), render(AdaptivePhotoRegionClassifier.SKIN))
    }

}
