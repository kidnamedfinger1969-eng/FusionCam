package com.fusioncam

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Lightweight, deterministic colour/texture cues for scene-aware photo fusion.
 *
 * This is deliberately a cue extractor, not a semantic AI model: skin and
 * landscape probabilities are conservative colour/location heuristics, while
 * texture is estimated from a 3x3 luminance neighbourhood. Consumers must
 * blend these cues with motion/alignment confidence rather than treating them
 * as ground-truth labels.
 */
internal object SceneAwarePixelClassifier {
    data class Cues(
        val skinProbability: Float,
        val landscapeProbability: Float,
        val textureStrength: Float
    )

    /**
     * [patch] is a row-major 3x3 ARGB patch with the target pixel at index 4.
     * [normalizedY] is the target pixel's vertical position in the image (0 top,
     * 1 bottom), used only as a weak prior for sky/landscape cues.
     */
    fun classify(patch: IntArray, normalizedY: Float): Cues {
        require(patch.size == 9) { "A 3x3 ARGB patch is required." }
        val yPosition = normalizedY.coerceIn(0f, 1f)
        val pixel = patch[4]
        val red = channel(pixel, 16).toFloat()
        val green = channel(pixel, 8).toFloat()
        val blue = channel(pixel, 0).toFloat()

        // Approximate BT.601 YCbCr. The broad bounds intentionally avoid
        // claiming that every warm-coloured object is skin.
        val luma = 0.299f * red + 0.587f * green + 0.114f * blue
        val cb = 128f - 0.168736f * red - 0.331264f * green + 0.5f * blue
        val cr = 128f + 0.5f * red - 0.418688f * green - 0.081312f * blue
        val skinTone = luma in 35f..245f && cb in 77f..127f && cr in 133f..180f &&
            red >= green * 0.92f && red >= blue * 1.02f
        val skinProbability = if (skinTone) {
            val chromaConfidence = (1f - abs(cr - 156f) / 30f).coerceIn(0f, 1f)
            val luminanceConfidence = (1f - abs(luma - 145f) / 150f).coerceIn(0f, 1f)
            (0.55f + 0.45f * chromaConfidence * luminanceConfidence).coerceIn(0f, 1f)
        } else 0f

        val maxChannel = maxOf(red, green, blue)
        val minChannel = minOf(red, green, blue)
        val saturation = if (maxChannel <= 0f) 0f else
            (maxChannel - minChannel) / maxChannel

        // Green vegetation cue and blue upper-frame sky cue. Both are weak
        // priors; neither alone is sufficient to call a whole scene landscape.
        val greenDominance = ((green - red) / 70f).coerceIn(0f, 1f) *
            ((green - blue) / 55f).coerceIn(0f, 1f)
        val blueSkyCue = ((blue - red) / 75f).coerceIn(0f, 1f) *
            ((blue - green) / 55f).coerceIn(0f, 1f) *
            (1f - yPosition * 0.65f)
        val landscapeProbability = maxOf(greenDominance, blueSkyCue) *
            (0.45f + 0.55f * saturation).coerceIn(0f, 1f)

        val lumas = FloatArray(9) { index ->
            val p = patch[index]
            0.2126f * channel(p, 16) + 0.7152f * channel(p, 8) +
                0.0722f * channel(p, 0)
        }
        val mean = lumas.average().toFloat()
        var variance = 0f
        for (value in lumas) {
            val delta = value - mean
            variance += delta * delta
        }
        variance /= lumas.size
        val localContrast = (sqrt(variance) / 48f).coerceIn(0f, 1f)

        // Edge energy supplements variance so fine repeated detail is retained
        // as a useful cue even when the patch mean is close to uniform.
        val horizontal = abs(lumas[3] - lumas[5]) / 255f
        val vertical = abs(lumas[1] - lumas[7]) / 255f
        val diagonal = (abs(lumas[0] - lumas[8]) + abs(lumas[2] - lumas[6])) / 510f
        val edgeEnergy = (horizontal + vertical + diagonal).coerceIn(0f, 1f)
        val textureStrength = (0.65f * localContrast + 0.35f * edgeEnergy)
            .coerceIn(0f, 1f)

        return Cues(
            skinProbability = skinProbability,
            landscapeProbability = landscapeProbability.coerceIn(0f, 1f),
            textureStrength = textureStrength
        )
    }

    private fun channel(pixel: Int, shift: Int): Int = (pixel ushr shift) and 0xff
}
