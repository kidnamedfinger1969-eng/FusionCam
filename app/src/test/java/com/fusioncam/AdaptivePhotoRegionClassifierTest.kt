package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptivePhotoRegionClassifierTest {

    @Test
    fun recognisesSeveralSkinToneRangesWithLocalAgreement() {
        val tones = listOf(
            // Light, medium and deep skin-like tones, including warm and neutral undertones.
            0xfff5dfcc.toInt(),
            0xffd2a587.toInt(),
            0xffa66f52.toInt(),
            0xff8c5943.toInt(),
            0xff81543f.toInt(),
            0xff5c3b2e.toInt(),
            0xff362219.toInt(),
            0xff241710.toInt()
        )
        for (tone in tones) {
            assertTrue(
                "Expected skin cue for " + tone.toString(16),
                AdaptivePhotoRegionClassifier.isSkinLikeForTest(tone)
            )
            val mask = classifyUniform(tone)
            assertTrue((mask and AdaptivePhotoRegionClassifier.SKIN) != 0)
            assertTrue((mask and AdaptivePhotoRegionClassifier.LANDSCAPE) == 0)
        }
    }

    @Test
    fun rejectsHighlySaturatedOrangeThatFallsOutsideSkinChromaBounds() {
        val orange = 0xffd2691e.toInt()
        assertFalse(AdaptivePhotoRegionClassifier.isSkinLikeForTest(orange))
        val mask = classifyUniform(orange)
        assertTrue((mask and AdaptivePhotoRegionClassifier.SKIN) == 0)
    }

    @Test
    fun doesNotMarkAnIsolatedSkinColouredPixelAsSkin() {
        val skin = 0xffd2a587.toInt()
        val neutral = 0xff808080.toInt()
        val mask = AdaptivePhotoRegionClassifier.classify(
            skin, neutral, neutral, neutral, neutral,
            neutral, neutral, neutral, neutral
        )
        assertTrue((mask and AdaptivePhotoRegionClassifier.SKIN) == 0)
    }

    @Test
    fun recognisesCoherentFoliageLikeRegions() {
        val foliage = 0xff4d8d3c.toInt()
        assertTrue(AdaptivePhotoRegionClassifier.isFoliageLikeForTest(foliage))
        val mask = classifyUniform(foliage)
        assertTrue((mask and AdaptivePhotoRegionClassifier.LANDSCAPE) != 0)
    }

    @Test
    fun recognisesCoherentBlueSkyLikeRegions() {
        val sky = 0xff6598d0.toInt()
        assertTrue(AdaptivePhotoRegionClassifier.isSkyLikeForTest(sky))
        val mask = classifyUniform(sky)
        assertTrue((mask and AdaptivePhotoRegionClassifier.LANDSCAPE) != 0)
    }

    @Test
    fun keepsSkinAndFineTextureCuesAtTheSameTime() {
        // Contrast changes here preserve a plausible skin chroma signature.
        val darkerSkin = 0xff8f5d49.toInt()
        val lighterSkin = 0xffe7a88b.toInt()
        val patch = intArrayOf(
            darkerSkin, lighterSkin, darkerSkin,
            lighterSkin, darkerSkin, lighterSkin,
            darkerSkin, lighterSkin, darkerSkin
        )
        val mask = classify(patch)
        assertTrue((mask and AdaptivePhotoRegionClassifier.SKIN) != 0)
        assertTrue((mask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0)
        assertTrue((mask and AdaptivePhotoRegionClassifier.LANDSCAPE) == 0)
    }

    @Test
    fun doesNotTreatNeutralGrayAsLandscape() {
        val gray = 0xff888888.toInt()
        assertFalse(AdaptivePhotoRegionClassifier.isSkinLikeForTest(gray))
        val mask = classifyUniform(gray)
        assertTrue((mask and AdaptivePhotoRegionClassifier.LANDSCAPE) == 0)
        assertFalse(AdaptivePhotoRegionClassifier.isFoliageLikeForTest(gray))
        assertFalse(AdaptivePhotoRegionClassifier.isSkyLikeForTest(gray))
    }

    @Test
    fun identifiesMultidirectionalFineTextureButNotFlatAreas() {
        val checker = intArrayOf(
            0xff303030.toInt(), 0xffd0d0d0.toInt(), 0xff303030.toInt(),
            0xffd0d0d0.toInt(), 0xff303030.toInt(), 0xffd0d0d0.toInt(),
            0xff303030.toInt(), 0xffd0d0d0.toInt(), 0xff303030.toInt()
        )
        val textured = classify(checker)
        assertTrue((textured and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0)

        val flat = classifyUniform(0xff777777.toInt())
        assertTrue((flat and AdaptivePhotoRegionClassifier.FINE_TEXTURE) == 0)
    }

    @Test
    fun recognisesRepeatedChromaTextureWhenLuminanceIsNearlyConstant() {
        val red = 0xffaa1e1e.toInt()
        val green = 0xff005400.toInt()
        fun luma(pixel: Int): Float =
            ((pixel ushr 16 and 0xff) * 0.2126f +
                (pixel ushr 8 and 0xff) * 0.7152f +
                (pixel and 0xff) * 0.0722f)
        assertTrue("The test pattern should have almost equal luma.", kotlin.math.abs(luma(red) - luma(green)) < 1f)

        val pattern = intArrayOf(
            red, green, red,
            green, red, green,
            red, green, red
        )
        val mask = classify(pattern)
        assertTrue(
            "Repeated hue detail should be protected even when luminance is flat.",
            (mask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0
        )
    }

    @Test
    fun recognisesRepeatedDirectionalLuminanceTextureInBothOrientations() {
        val dark = 0xff303030.toInt()
        val light = 0xffd0d0d0.toInt()
        val verticalStripes = intArrayOf(
            dark, light, dark,
            dark, light, dark,
            dark, light, dark
        )
        val horizontalStripes = intArrayOf(
            dark, dark, dark,
            light, light, light,
            dark, dark, dark
        )

        assertTrue(
            "Repeated vertical detail should be protected even without cross-axis edges.",
            (classify(verticalStripes) and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0
        )
        assertTrue(
            "Repeated horizontal detail should be protected even without cross-axis edges.",
            (classify(horizontalStripes) and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0
        )
    }

    @Test
    fun recognisesRepeatedDirectionalChromaTextureAtNearlyEqualLuminance() {
        val red = 0xffaa1e1e.toInt()
        val green = 0xff005400.toInt()
        val verticalStripes = intArrayOf(
            red, green, red,
            red, green, red,
            red, green, red
        )
        val horizontalStripes = intArrayOf(
            red, red, red,
            green, green, green,
            red, red, red
        )

        assertTrue(
            "Repeated colour bars should be protected when their luma is almost identical.",
            (classify(verticalStripes) and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0
        )
        assertTrue(
            "Repeated colour lines should be protected when their luma is almost identical.",
            (classify(horizontalStripes) and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0
        )
    }

    @Test
    fun rejectsSingleAxisNoiseWithoutTwoRepeatedPatterns() {
        val noisy = intArrayOf(
            0xff444444.toInt(), 0xff454545.toInt(), 0xff2b2b2b.toInt(),
            0xff1b1b1b.toInt(), 0xff3e3e3e.toInt(), 0xff4b4b4b.toInt(),
            0xff232323.toInt(), 0xff141414.toInt(), 0xff4f4f4f.toInt()
        )
        assertTrue(
            "Unstructured single-axis noise should not be classified as repeated texture.",
            (classify(noisy) and AdaptivePhotoRegionClassifier.FINE_TEXTURE) == 0
        )
    }

    @Test
    fun rejectsUnstructuredChromaNoiseWithoutRepeatingDiagonalColours() {
        val red = 0xffaa1e1e.toInt()
        val green = 0xff005400.toInt()
        val noise = intArrayOf(
            green, red, green,
            red, red, red,
            green, red, green
        )
        val mask = classify(noise)
        assertTrue(
            "A colour-speckle patch without repeated 2-D structure should not be labelled fine texture.",
            (mask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) == 0
        )
    }

    @Test
    fun rejectsHighContrastBalancedNoiseThatLacksARepeatablePolarity() {
        val noisyPatch = intArrayOf(
            0xff444444.toInt(), 0xff454545.toInt(), 0xff2b2b2b.toInt(),
            0xff1b1b1b.toInt(), 0xff3e3e3e.toInt(), 0xff4b4b4b.toInt(),
            0xff232323.toInt(), 0xff141414.toInt(), 0xff4f4f4f.toInt()
        )
        val mask = classify(noisyPatch)
        assertTrue(
            "An unstructured, polarity-balanced noise patch should not be protected as fine texture.",
            (mask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) == 0
        )
    }

    @Test
    fun keepsRepeatedCheckerboardDetailClassifiedAsFineTexture() {
        val checker = intArrayOf(
            0xff303030.toInt(), 0xffd0d0d0.toInt(), 0xff303030.toInt(),
            0xffd0d0d0.toInt(), 0xff303030.toInt(), 0xffd0d0d0.toInt(),
            0xff303030.toInt(), 0xffd0d0d0.toInt(), 0xff303030.toInt()
        )
        val mask = classify(checker)
        assertTrue((mask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0)
    }

    @Test
    fun doesNotConfuseASingleStrongEdgeWithFineTexture() {
        val dark = 0xff303030.toInt()
        val light = 0xffd0d0d0.toInt()
        val mask = AdaptivePhotoRegionClassifier.classify(
            light, dark, light, light, light,
            dark, dark, light, light
        )
        assertTrue((mask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) == 0)
    }

    @Test
    fun blockLabelsRequireMajorityAgreementAcrossSamples() {
        val samples = intArrayOf(
            AdaptivePhotoRegionClassifier.SKIN,
            AdaptivePhotoRegionClassifier.SKIN,
            AdaptivePhotoRegionClassifier.SKIN,
            AdaptivePhotoRegionClassifier.SKIN,
            AdaptivePhotoRegionClassifier.SKIN,
            AdaptivePhotoRegionClassifier.LANDSCAPE,
            AdaptivePhotoRegionClassifier.LANDSCAPE,
            AdaptivePhotoRegionClassifier.FINE_TEXTURE,
            0
        )
        val mask = AdaptivePhotoRegionClassifier.combineBlockSamples(samples)
        assertTrue((mask and AdaptivePhotoRegionClassifier.SKIN) != 0)
        assertTrue((mask and AdaptivePhotoRegionClassifier.LANDSCAPE) == 0)
        assertTrue((mask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) == 0)
    }

    @Test
    fun blockVotingAllowsSkinAndTextureToCoexist() {
        val samples = IntArray(9) { AdaptivePhotoRegionClassifier.FINE_TEXTURE }
        for (index in 0..4) {
            samples[index] = AdaptivePhotoRegionClassifier.SKIN or
                AdaptivePhotoRegionClassifier.FINE_TEXTURE
        }
        val mask = AdaptivePhotoRegionClassifier.combineBlockSamples(samples)
        assertTrue((mask and AdaptivePhotoRegionClassifier.SKIN) != 0)
        assertTrue((mask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0)
    }

    @Test
    fun oneOutlierSampleCannotLabelAnEntireBlock() {
        val samples = IntArray(9)
        samples[4] = AdaptivePhotoRegionClassifier.SKIN
        val mask = AdaptivePhotoRegionClassifier.combineBlockSamples(samples)
        assertTrue((mask and AdaptivePhotoRegionClassifier.SKIN) == 0)
    }

    @Test
    fun blockSamplingCoordinatesAreEvenlyDistributedAndStayInsidePartialBlocks() {
        assertTrue(AdaptivePhotoRegionClassifier.blockSampleCoordinate(32, 16, 0) == 34)
        assertTrue(AdaptivePhotoRegionClassifier.blockSampleCoordinate(32, 16, 1) == 39)
        assertTrue(AdaptivePhotoRegionClassifier.blockSampleCoordinate(32, 16, 2) == 44)
        assertTrue(AdaptivePhotoRegionClassifier.blockSampleCoordinate(64, 4, 0) == 64)
        assertTrue(AdaptivePhotoRegionClassifier.blockSampleCoordinate(64, 4, 1) == 65)
        assertTrue(AdaptivePhotoRegionClassifier.blockSampleCoordinate(64, 4, 2) == 66)
    }

    private fun classifyUniform(pixel: Int): Int =
        AdaptivePhotoRegionClassifier.classify(
            pixel, pixel, pixel, pixel, pixel, pixel, pixel, pixel, pixel
        )

    private fun classify(pixels: IntArray): Int =
        AdaptivePhotoRegionClassifier.classify(
            pixels[4], pixels[3], pixels[5], pixels[1], pixels[7],
            pixels[0], pixels[2], pixels[6], pixels[8]
        )

    @Test
    fun blockColourLabelsAreRefinedAgainstEachOutputPixel() {
        val allLabels = AdaptivePhotoRegionClassifier.SKIN or
            AdaptivePhotoRegionClassifier.LANDSCAPE or
            AdaptivePhotoRegionClassifier.FINE_TEXTURE

        val neutral = 0xff808080.toInt()
        assertEquals(
            AdaptivePhotoRegionClassifier.FINE_TEXTURE,
            AdaptivePhotoRegionClassifier.refineMaskForPixel(neutral, allLabels)
        )

        val skin = 0xffc68669.toInt()
        assertEquals(
            AdaptivePhotoRegionClassifier.SKIN or AdaptivePhotoRegionClassifier.FINE_TEXTURE,
            AdaptivePhotoRegionClassifier.refineMaskForPixel(skin, allLabels)
        )

        val foliage = 0xff4d8d3c.toInt()
        assertEquals(
            AdaptivePhotoRegionClassifier.LANDSCAPE or AdaptivePhotoRegionClassifier.FINE_TEXTURE,
            AdaptivePhotoRegionClassifier.refineMaskForPixel(foliage, allLabels)
        )

        val sky = 0xff6598d0.toInt()
        assertEquals(
            AdaptivePhotoRegionClassifier.LANDSCAPE or AdaptivePhotoRegionClassifier.FINE_TEXTURE,
            AdaptivePhotoRegionClassifier.refineMaskForPixel(sky, allLabels)
        )
    }

}
