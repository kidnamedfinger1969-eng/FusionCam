package com.fusioncam

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pixel-level fusion primitive for a future multi-frame Night Mode pipeline.
 *
 * Inputs must already be geometrically aligned and captured with compatible
 * exposure/white-balance settings. The first sample is the reference frame.
 * We average only samples that agree with that reference, preserving the
 * reference at moving edges or when too few stable samples remain.
 *
 * This class is deliberately not wired into capture yet; burst acquisition,
 * alignment, tiled full-resolution I/O and save/rollback remain separate work.
 */
internal object NightModeMath {
    const val MIN_FRAME_COUNT = 3
    const val MAX_FRAME_COUNT = 7

    private const val MIN_LINEAR_LUMA_DIFFERENCE = 0.055f
    private const val LUMA_NOISE_SCALE = 0.16f
    private const val MIN_CHROMA_CHECK_LUMA = 0.025f
    private const val CHROMA_DISTANCE_THRESHOLD = 0.38f
    private const val LINEAR_TO_SRGB_TABLE_SIZE = 4_096

    private val SRGB_TO_LINEAR = FloatArray(256) { channel ->
        val value = channel / 255f
        if (value <= 0.04045f) {
            value / 12.92f
        } else {
            (((value + 0.055f) / 1.055f).toDouble().pow(2.4)).toFloat()
        }
    }

    // Lookup avoids three expensive power operations for every output pixel.
    private val LINEAR_TO_SRGB = IntArray(LINEAR_TO_SRGB_TABLE_SIZE + 1) { index ->
        val linear = index.toFloat() / LINEAR_TO_SRGB_TABLE_SIZE
        val srgb = if (linear <= 0.0031308f) {
            linear * 12.92f
        } else {
            (1.055 * linear.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
        }
        (srgb * 255f).roundToInt().coerceIn(0, 255)
    }

    /**
     * Fuses a single aligned pixel from 3–7 frames. The first element is the
     * reference. At least two additional compatible frames are required;
     * otherwise the unmodified reference pixel is returned.
     *
     * An invalid count, missing reference or oversized burst also falls back
     * to the reference rather than silently combining an unknown frame set.
     */
    fun fuseAlignedPixel(samples: IntArray, sampleCount: Int): Int {
        if (samples.isEmpty()) return 0
        val reference = samples[0]
        if (sampleCount !in MIN_FRAME_COUNT..MAX_FRAME_COUNT ||
            sampleCount > samples.size
        ) return reference

        var acceptedCount = 1
        var redSum = SRGB_TO_LINEAR[component(reference, 16)]
        var greenSum = SRGB_TO_LINEAR[component(reference, 8)]
        var blueSum = SRGB_TO_LINEAR[component(reference, 0)]

        for (index in 1 until sampleCount) {
            val candidate = samples[index]
            if (!isCompatible(reference, candidate)) continue
            redSum += SRGB_TO_LINEAR[component(candidate, 16)]
            greenSum += SRGB_TO_LINEAR[component(candidate, 8)]
            blueSum += SRGB_TO_LINEAR[component(candidate, 0)]
            acceptedCount++
        }

        if (acceptedCount < MIN_FRAME_COUNT) return reference

        val divisor = acceptedCount.toFloat()
        val red = linearToSrgbByte(redSum / divisor)
        val green = linearToSrgbByte(greenSum / divisor)
        val blue = linearToSrgbByte(blueSum / divisor)
        return (reference and -0x1000000) or (red shl 16) or (green shl 8) or blue
    }

    /** Rejects a candidate whose luminance or chromaticity differs from the reference. */
    internal fun isCompatibleForTest(reference: Int, candidate: Int): Boolean =
        isCompatible(reference, candidate)

    private fun isCompatible(reference: Int, candidate: Int): Boolean {
        val referenceRed = SRGB_TO_LINEAR[component(reference, 16)]
        val referenceGreen = SRGB_TO_LINEAR[component(reference, 8)]
        val referenceBlue = SRGB_TO_LINEAR[component(reference, 0)]
        val candidateRed = SRGB_TO_LINEAR[component(candidate, 16)]
        val candidateGreen = SRGB_TO_LINEAR[component(candidate, 8)]
        val candidateBlue = SRGB_TO_LINEAR[component(candidate, 0)]

        val referenceLuma = linearLuminance(referenceRed, referenceGreen, referenceBlue)
        val candidateLuma = linearLuminance(candidateRed, candidateGreen, candidateBlue)
        val lumaDifference = abs(referenceLuma - candidateLuma)
        val lumaThreshold = MIN_LINEAR_LUMA_DIFFERENCE +
            LUMA_NOISE_SCALE * sqrt(max(referenceLuma, candidateLuma))
        if (lumaDifference > lumaThreshold) return false

        // Chroma ratios are unstable in near-black pixels and at clipped values.
        if (minOf(referenceLuma, candidateLuma) < MIN_CHROMA_CHECK_LUMA ||
            hasClippedChannel(reference) || hasClippedChannel(candidate)
        ) return true

        val safeReferenceLuma = referenceLuma.coerceAtLeast(MIN_CHROMA_CHECK_LUMA)
        val safeCandidateLuma = candidateLuma.coerceAtLeast(MIN_CHROMA_CHECK_LUMA)
        val chromaDistance = (
            abs(referenceRed / safeReferenceLuma - candidateRed / safeCandidateLuma) +
                abs(referenceGreen / safeReferenceLuma - candidateGreen / safeCandidateLuma) +
                abs(referenceBlue / safeReferenceLuma - candidateBlue / safeCandidateLuma)
            ) / 3f
        return chromaDistance <= CHROMA_DISTANCE_THRESHOLD
    }

    private fun hasClippedChannel(pixel: Int): Boolean =
        component(pixel, 16) <= 2 || component(pixel, 16) >= 253 ||
            component(pixel, 8) <= 2 || component(pixel, 8) >= 253 ||
            component(pixel, 0) <= 2 || component(pixel, 0) >= 253

    private fun linearLuminance(red: Float, green: Float, blue: Float): Float =
        red * 0.2126f + green * 0.7152f + blue * 0.0722f

    private fun linearToSrgbByte(linear: Float): Int {
        val index = (linear.coerceIn(0f, 1f) * LINEAR_TO_SRGB_TABLE_SIZE)
            .roundToInt()
            .coerceIn(0, LINEAR_TO_SRGB_TABLE_SIZE)
        return LINEAR_TO_SRGB[index]
    }

    private fun component(pixel: Int, shift: Int): Int = (pixel ushr shift) and 0xff
}
