package com.fusioncam

import org.junit.Assert.assertTrue
import org.junit.Test

class SceneAwarePixelClassifierTest {
    private fun patch(colour: Int): IntArray = IntArray(9) { colour }

    @Test
    fun warmSkinLikeColourProducesSkinCue() {
        val cues = SceneAwarePixelClassifier.classify(
            patch(0xffc68669.toInt()), 0.5f
        )
        assertTrue(cues.skinProbability > 0.5f)
        assertTrue(cues.landscapeProbability < 0.2f)
    }

    @Test
    fun greenVegetationLikeColourProducesLandscapeCue() {
        val cues = SceneAwarePixelClassifier.classify(
            patch(0xff397b35.toInt()), 0.7f
        )
        assertTrue(cues.landscapeProbability > 0.2f)
        assertTrue(cues.skinProbability == 0f)
    }

    @Test
    fun blueSkyLikeColourGetsStrongerCueNearTopOfFrame() {
        val colour = patch(0xff579bd8.toInt())
        val upper = SceneAwarePixelClassifier.classify(colour, 0.1f)
        val lower = SceneAwarePixelClassifier.classify(colour, 0.9f)
        assertTrue(upper.landscapeProbability > lower.landscapeProbability)
    }

    @Test
    fun uniformPatchHasLittleTextureStrength() {
        val cues = SceneAwarePixelClassifier.classify(
            patch(0xff777777.toInt()), 0.5f
        )
        assertTrue(cues.textureStrength < 0.01f)
    }

    @Test
    fun highFrequencyPatchProducesTextureCue() {
        val patch = IntArray(9) { index ->
            if ((index + index / 3) % 2 == 0) 0xffffffff.toInt()
            else 0xff101010.toInt()
        }
        val cues = SceneAwarePixelClassifier.classify(patch, 0.5f)
        assertTrue(cues.textureStrength > 0.5f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPatchWithWrongDimensions() {
        SceneAwarePixelClassifier.classify(intArrayOf(0), 0.5f)
    }
}
