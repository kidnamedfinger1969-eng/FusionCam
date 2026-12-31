package com.fusioncam

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Lightweight, deterministic RGB region-feature estimator.
 *
 * This is an initial on-device heuristic, not a trained semantic model:
 * it reports colour candidates and local texture statistics with confidence.
 * Callers must treat uncertain results as OTHER and must not apply aggressive
 * skin/landscape-specific rendering from a low-confidence label.
 *
 * Input pixels are opaque or ARGB ints in Android's standard sRGB encoding.
 */
internal object ColorRegionAnalyzer {
    private const val MIN_CONFIDENCE = 0.18f

    enum class Region {
        SKIN_LIKE,
        VEGETATION_LIKE,
        SKY_LIKE,
        OTHER
    }

    enum class Texture {
        SMOOTH,
        MODERATE,
        DETAILED
    }

    data class Reading(
        val region: Region,
        val regionConfidence: Float,
        val texture: Texture,
        val localLumaStdDev: Float,
        val edgeStrength: Float
    )

    /**
     * Classifies a centre pixel using chroma plus a small spatial neighbourhood.
     * Neighbours should be from the same image and preferably edge-aware sampled.
     */
    fun analyze(
        center: Int,
        neighbors: IntArray
    ): Reading {
        val red = channel(center, 16)
        val green = channel(center, 8)
        val blue = channel(center, 0)

        val cb = 128f - 0.168736f * red - 0.331264f * green + 0.5f * blue
        val cr = 128f + 0.5f * red - 0.418688f * green - 0.081312f * blue

        val skinCb = rangeConfidence(cb, 78f, 132f)
        val skinCr = rangeConfidence(cr, 132f, 182f)
        val skinHueOrder = if (red >= green && green >= blue - 2) 1f else 0.35f
        val skinConfidence = (skinCb * skinCr * skinHueOrder).coerceIn(0f, 1f)

        val greenDominance = ((green - maxOf(red, blue)).toFloat() / 72f)
            .coerceIn(0f, 1f)
        val vegetationConfidence = if (green >= 38) greenDominance else 0f

        val blueDominance = ((blue - maxOf(red, green)).toFloat() / 76f)
            .coerceIn(0f, 1f)
        val skyConfidence = if (blue >= 65 && green >= 65) blueDominance else 0f

        val candidates = listOf(
            Region.SKIN_LIKE to skinConfidence,
            Region.VEGETATION_LIKE to vegetationConfidence,
            Region.SKY_LIKE to skyConfidence
        ).sortedByDescending { it.second }
        val winner = candidates.first()
        val runnerUp = candidates.getOrNull(1)?.second ?: 0f
        val confidence = (winner.second - runnerUp * 0.45f).coerceIn(0f, 1f)
        val region = if (confidence >= MIN_CONFIDENCE) winner.first else Region.OTHER

        val lumas = FloatArray(neighbors.size + 1)
        lumas[0] = luma(red, green, blue)
        neighbors.forEachIndexed { index, pixel ->
            lumas[index + 1] = luma(channel(pixel, 16), channel(pixel, 8), channel(pixel, 0))
        }
        val mean = lumas.average().toFloat()
        val variance = lumas.map { value ->
            val delta = value - mean
            delta * delta
        }.average().toFloat()
        val stdDev = sqrt(variance.coerceAtLeast(0f))
        val edgeStrength = if (neighbors.isEmpty()) 0f else
            neighbors.map { abs(lumaOf(it) - lumas[0]) }.average().toFloat()

        val texture = when {
            stdDev < 5.5f && edgeStrength < 7f -> Texture.SMOOTH
            stdDev < 19f && edgeStrength < 24f -> Texture.MODERATE
            else -> Texture.DETAILED
        }

        return Reading(region, confidence, texture, stdDev, edgeStrength)
    }

    private fun rangeConfidence(value: Float, low: Float, high: Float): Float {
        if (value < low - 12f || value > high + 12f) return 0f
        return when {
            value < low -> (value - (low - 12f)) / 12f
            value > high -> ((high + 12f) - value) / 12f
            else -> 1f
        }.coerceIn(0f, 1f)
    }

    private fun channel(pixel: Int, shift: Int) = (pixel ushr shift) and 0xff

    private fun lumaOf(pixel: Int): Float =
        luma(channel(pixel, 16), channel(pixel, 8), channel(pixel, 0))

    private fun luma(red: Int, green: Int, blue: Int): Float =
        red * 0.2126f + green * 0.7152f + blue * 0.0722f
}
