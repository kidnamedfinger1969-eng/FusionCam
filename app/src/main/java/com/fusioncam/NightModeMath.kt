package com.fusioncam

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pixel-level fusion primitive used by the on-device Night Mode burst pipeline.
 *
 * Inputs must already be geometrically aligned and captured with compatible
 * exposure/white-balance settings. The first sample is the reference frame.
 * We average only samples that agree with that reference, preserving the
 * reference at moving edges or when too few stable samples remain. When a
 * five-point neighbourhood is supplied, local edge gradients also influence
 * each candidate's confidence. A local-motion map can further attenuate regions
 * with a clear residual block displacement relative to the global alignment.
 * Burst acquisition, alignment, tiled full-resolution I/O and transactional
 * save/rollback are handled by the separate NightModeFrameProcessor.
 */
internal object NightModeMath {
    const val MIN_FRAME_COUNT = 3
    const val MAX_FRAME_COUNT = 7

    private const val MIN_LINEAR_LUMA_DIFFERENCE = 0.055f
    private const val LUMA_NOISE_SCALE = 0.16f
    private const val MIN_CHROMA_CHECK_LUMA = 0.025f
    private const val CHROMA_DISTANCE_THRESHOLD = 0.38f
    private const val MIN_TEMPORAL_CONFIDENCE_WEIGHT = 0.05f
    private const val MIN_SPATIAL_CONFIDENCE_WEIGHT = 0.05f
    private const val LOCAL_CONTEXT_SIZE = 5
    private const val LUMA_CONFIDENCE_STRENGTH = 2.0f
    private const val CHROMA_CONFIDENCE_STRENGTH = 1.5f
    private const val SPATIAL_CONFIDENCE_STRENGTH = 2.5f
    private const val CHROMA_SPATIAL_BASE_THRESHOLD = 18f
    private const val CHROMA_SPATIAL_LUMA_SCALE = 30f
    private const val CHROMA_SPATIAL_CONFIDENCE_STRENGTH = 2f
    // Additional burst frames contribute less in regions where temporal
    // averaging can soften skin detail or small repeated structures.
    private const val SKIN_TEXTURE_TEMPORAL_WEIGHT = 0.68f
    private const val SKIN_TEMPORAL_WEIGHT = 0.82f
    private const val TEXTURE_TEMPORAL_WEIGHT = 0.76f
    private const val LANDSCAPE_TEMPORAL_WEIGHT = 0.92f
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
    fun fuseAlignedPixel(
        samples: IntArray,
        sampleCount: Int,
        contextSamples: IntArray? = null,
        localMotionConfidence: FloatArray? = null,
        regionMask: Int = 0
    ): Int {
        if (samples.isEmpty()) return 0
        val reference = samples[0]
        if (sampleCount !in MIN_FRAME_COUNT..MAX_FRAME_COUNT ||
            sampleCount > samples.size ||
            (contextSamples != null && contextSamples.size < sampleCount * LOCAL_CONTEXT_SIZE) ||
            (localMotionConfidence != null && localMotionConfidence.size < sampleCount)
        ) return reference

        val pixelRegionMask =
            AdaptivePhotoRegionClassifier.refineMaskForPixel(reference, regionMask)
        var acceptedCount = 1
        var totalWeight = 1f
        var redSum = SRGB_TO_LINEAR[component(reference, 16)]
        var greenSum = SRGB_TO_LINEAR[component(reference, 8)]
        var blueSum = SRGB_TO_LINEAR[component(reference, 0)]

        for (index in 1 until sampleCount) {
            val candidate = samples[index]
            val temporalConfidence = temporalConfidenceWeight(reference, candidate) ?: continue
            val spatialConfidence = contextSamples?.let {
                spatialConfidenceWeight(it, index)
            } ?: 1f
            val motionConfidence = localMotionConfidence?.get(index) ?: 1f
            if (!motionConfidence.isFinite() || motionConfidence < MIN_SPATIAL_CONFIDENCE_WEIGHT) continue
            val regionConfidence = regionTemporalConfidenceWeight(pixelRegionMask)
            val confidence = temporalConfidence * spatialConfidence *
                motionConfidence * regionConfidence
            if (!confidence.isFinite() || confidence < MIN_SPATIAL_CONFIDENCE_WEIGHT) continue
            redSum += SRGB_TO_LINEAR[component(candidate, 16)] * confidence
            greenSum += SRGB_TO_LINEAR[component(candidate, 8)] * confidence
            blueSum += SRGB_TO_LINEAR[component(candidate, 0)] * confidence
            totalWeight += confidence
            acceptedCount++
        }

        if (acceptedCount < MIN_FRAME_COUNT) return reference

        val divisor = totalWeight
        val red = linearToSrgbByte(redSum / divisor)
        val green = linearToSrgbByte(greenSum / divisor)
        val blue = linearToSrgbByte(blueSum / divisor)
        return (reference and -0x1000000) or (red shl 16) or (green shl 8) or blue
    }

    /** Rejects a candidate whose luminance or chromaticity differs from the reference. */
    internal fun isCompatibleForTest(reference: Int, candidate: Int): Boolean =
        temporalConfidenceWeight(reference, candidate) != null

    /** Exposes the regional temporal contribution limit to deterministic tests. */
    internal fun regionTemporalConfidenceWeightForTest(regionMask: Int): Float =
        regionTemporalConfidenceWeight(regionMask)

    /** Exposes the robust temporal weight to deterministic unit tests. */
    internal fun temporalConfidenceWeightForTest(reference: Int, candidate: Int): Float =
        temporalConfidenceWeight(reference, candidate) ?: 0f

    /** Compares local horizontal and vertical luma gradients around an aligned pixel. */
    internal fun spatialConfidenceWeightForTest(
        referenceNeighborhood: IntArray,
        candidateNeighborhood: IntArray
    ): Float {
        if (referenceNeighborhood.size != LOCAL_CONTEXT_SIZE ||
            candidateNeighborhood.size != LOCAL_CONTEXT_SIZE
        ) return 0f
        val context = IntArray(LOCAL_CONTEXT_SIZE * 2)
        referenceNeighborhood.copyInto(context, destinationOffset = 0)
        candidateNeighborhood.copyInto(context, destinationOffset = LOCAL_CONTEXT_SIZE)
        return spatialConfidenceWeight(context, 1)
    }

    /**
     * The reference frame remains the anchor. Accepted extra frames are gently
     * downweighted in skin and fine-texture blocks to reduce temporal softening.
     * This trades a little noise averaging for better preservation of small detail.
     */
    private fun regionTemporalConfidenceWeight(regionMask: Int): Float {
        val skin = (regionMask and AdaptivePhotoRegionClassifier.SKIN) != 0
        val texture = (regionMask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0
        val landscape = (regionMask and AdaptivePhotoRegionClassifier.LANDSCAPE) != 0
        return when {
            skin && texture -> SKIN_TEXTURE_TEMPORAL_WEIGHT
            skin -> SKIN_TEMPORAL_WEIGHT
            texture -> TEXTURE_TEMPORAL_WEIGHT
            landscape -> LANDSCAPE_TEMPORAL_WEIGHT
            else -> 1f
        }
    }

    private fun spatialConfidenceWeight(contextSamples: IntArray, candidateIndex: Int): Float =
        spatialConfidenceWeight(
            contextSamples,
            referenceOffset = 0,
            candidateOffset = candidateIndex * LOCAL_CONTEXT_SIZE
        )

    private fun spatialConfidenceWeight(
        neighborhoods: IntArray,
        referenceOffset: Int,
        candidateOffset: Int
    ): Float {
        // Gamma-domain integer luma keeps this extra per-pixel check inexpensive;
        // the actual colour averaging below remains linear-light.
        val referenceHorizontal =
            fastLuminance8(neighborhoods[referenceOffset + 2]) -
                fastLuminance8(neighborhoods[referenceOffset + 1])
        val candidateHorizontal =
            fastLuminance8(neighborhoods[candidateOffset + 2]) -
                fastLuminance8(neighborhoods[candidateOffset + 1])
        val referenceVertical =
            fastLuminance8(neighborhoods[referenceOffset + 4]) -
                fastLuminance8(neighborhoods[referenceOffset + 3])
        val candidateVertical =
            fastLuminance8(neighborhoods[candidateOffset + 4]) -
                fastLuminance8(neighborhoods[candidateOffset + 3])

        val meanGradientDifference = (
            abs(referenceHorizontal - candidateHorizontal) +
                abs(referenceVertical - candidateVertical)
            ) * 0.5f
        val centreLuma = max(
            fastLuminance8(neighborhoods[referenceOffset]),
            fastLuminance8(neighborhoods[candidateOffset])
        )
        val threshold = 9f + 37f * sqrt(centreLuma / 255f)
        if (!meanGradientDifference.isFinite() || !threshold.isFinite() || threshold <= 0f) {
            return MIN_SPATIAL_CONFIDENCE_WEIGHT
        }
        val normalizedResidual = meanGradientDifference / threshold
        val lumaConfidence = 1f / (
            1f + SPATIAL_CONFIDENCE_STRENGTH * normalizedResidual * normalizedResidual
        )

        // Luma-only gradients can miss a shifted colour boundary when both
        // surfaces have similar brightness. Compare horizontal and vertical
        // red/blue chroma-residual gradients at the same fractional coordinates.
        val referenceLeft = neighborhoods[referenceOffset + 1]
        val referenceRight = neighborhoods[referenceOffset + 2]
        val referenceAbove = neighborhoods[referenceOffset + 3]
        val referenceBelow = neighborhoods[referenceOffset + 4]
        val candidateLeft = neighborhoods[candidateOffset + 1]
        val candidateRight = neighborhoods[candidateOffset + 2]
        val candidateAbove = neighborhoods[candidateOffset + 3]
        val candidateBelow = neighborhoods[candidateOffset + 4]

        val horizontalRedDifference = abs(
            chromaResidual(referenceRight, 16) - chromaResidual(referenceLeft, 16) -
                chromaResidual(candidateRight, 16) + chromaResidual(candidateLeft, 16)
        )
        val horizontalBlueDifference = abs(
            chromaResidual(referenceRight, 0) - chromaResidual(referenceLeft, 0) -
                chromaResidual(candidateRight, 0) + chromaResidual(candidateLeft, 0)
        )
        val verticalRedDifference = abs(
            chromaResidual(referenceBelow, 16) - chromaResidual(referenceAbove, 16) -
                chromaResidual(candidateBelow, 16) + chromaResidual(candidateAbove, 16)
        )
        val verticalBlueDifference = abs(
            chromaResidual(referenceBelow, 0) - chromaResidual(referenceAbove, 0) -
                chromaResidual(candidateBelow, 0) + chromaResidual(candidateAbove, 0)
        )
        val meanChromaGradientDifference = (
            horizontalRedDifference + horizontalBlueDifference +
                verticalRedDifference + verticalBlueDifference
            ) * 0.25f
        val chromaThreshold = CHROMA_SPATIAL_BASE_THRESHOLD +
            CHROMA_SPATIAL_LUMA_SCALE * sqrt(centreLuma / 255f)
        if (!meanChromaGradientDifference.isFinite() ||
            !chromaThreshold.isFinite() || chromaThreshold <= 0f
        ) return MIN_SPATIAL_CONFIDENCE_WEIGHT

        val normalizedChromaResidual = meanChromaGradientDifference / chromaThreshold
        val chromaConfidence = 1f / (
            1f + CHROMA_SPATIAL_CONFIDENCE_STRENGTH *
                normalizedChromaResidual * normalizedChromaResidual
        )
        return (lumaConfidence * chromaConfidence).coerceIn(
            MIN_SPATIAL_CONFIDENCE_WEIGHT, 1f
        )
    }

    private fun chromaResidual(pixel: Int, shift: Int): Float =
        component(pixel, shift) - fastLuminance8(pixel).toFloat()

    /**
     * Subpixel sample from four neighbouring sRGB pixels. Fixed-point channel
     * interpolation keeps the full-resolution sampling loop predictable on
     * mid-range hardware; temporal colour fusion remains linear-light.
     */
    internal fun interpolateBilinearArgb(
        topLeft: Int,
        topRight: Int,
        bottomLeft: Int,
        bottomRight: Int,
        fractionX: Float,
        fractionY: Float
    ): Int {
        if (!fractionX.isFinite() || !fractionY.isFinite() ||
            fractionX !in 0f..1f || fractionY !in 0f..1f
        ) return topLeft

        val weightX = (fractionX * 256f).roundToInt().coerceIn(0, 256)
        val weightY = (fractionY * 256f).roundToInt().coerceIn(0, 256)
        val inverseX = 256 - weightX
        val inverseY = 256 - weightY

        fun channel(shift: Int): Int {
            val top = component(topLeft, shift) * inverseX +
                component(topRight, shift) * weightX
            val bottom = component(bottomLeft, shift) * inverseX +
                component(bottomRight, shift) * weightX
            return ((top * inverseY + bottom * weightY + 32_768) shr 16)
                .coerceIn(0, 255)
        }

        return (topLeft and -0x1000000) or
            (channel(16) shl 16) or
            (channel(8) shl 8) or
            channel(0)
    }

    /**
     * Bilinear interpolation of the luminance used by spatial edge confidence.
     * Only luma is retained here; edge comparison does not use chroma.
     */
    internal fun interpolateBilinearLumaPixel(
        topLeft: Int,
        topRight: Int,
        bottomLeft: Int,
        bottomRight: Int,
        fractionX: Float,
        fractionY: Float
    ): Int {
        if (!fractionX.isFinite() || !fractionY.isFinite() ||
            fractionX !in 0f..1f || fractionY !in 0f..1f
        ) {
            val luma = fastLuminance8(topLeft)
            return 0xff000000.toInt() or (luma shl 16) or (luma shl 8) or luma
        }
        val weightX = (fractionX * 256f).roundToInt().coerceIn(0, 256)
        val weightY = (fractionY * 256f).roundToInt().coerceIn(0, 256)
        val inverseX = 256 - weightX
        val inverseY = 256 - weightY
        val top = fastLuminance8(topLeft) * inverseX +
            fastLuminance8(topRight) * weightX
        val bottom = fastLuminance8(bottomLeft) * inverseX +
            fastLuminance8(bottomRight) * weightX
        val luma = ((top * inverseY + bottom * weightY + 32_768) shr 16)
            .coerceIn(0, 255)
        return 0xff000000.toInt() or (luma shl 16) or (luma shl 8) or luma
    }

    private fun fastLuminance8(pixel: Int): Int {
        val red = component(pixel, 16)
        val green = component(pixel, 8)
        val blue = component(pixel, 0)
        return (red * 77 + green * 150 + blue * 29 + 128) shr 8
    }

    /**
     * Returns a bounded confidence weight for one aligned temporal sample.
     *
     * Samples outside the luminance/chromaticity gates are rejected. Samples
     * inside the gates are not treated as equally trustworthy: residuals close
     * to a gate boundary receive less influence than samples that closely
     * match the reference. This keeps multi-frame averaging useful for sensor
     * noise while reducing blur from small residual motion/alignment errors.
     */
    private fun temporalConfidenceWeight(reference: Int, candidate: Int): Float? {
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
        if (!lumaThreshold.isFinite() || lumaThreshold <= 0f ||
            lumaDifference > lumaThreshold
        ) return null

        var chromaConfidence = 1f
        // Chroma ratios are unstable in near-black pixels. Keep checking
        // luminance there, but do not let meaningless colour ratios lower the
        // confidence of a dark sample.
        if (minOf(referenceLuma, candidateLuma) >= MIN_CHROMA_CHECK_LUMA) {
            val safeReferenceLuma = referenceLuma.coerceAtLeast(MIN_CHROMA_CHECK_LUMA)
            val safeCandidateLuma = candidateLuma.coerceAtLeast(MIN_CHROMA_CHECK_LUMA)
            val chromaDistance = (
                abs(referenceRed / safeReferenceLuma - candidateRed / safeCandidateLuma) +
                    abs(referenceGreen / safeReferenceLuma - candidateGreen / safeCandidateLuma) +
                    abs(referenceBlue / safeReferenceLuma - candidateBlue / safeCandidateLuma)
                ) / 3f
            if (!chromaDistance.isFinite() || chromaDistance > CHROMA_DISTANCE_THRESHOLD) {
                return null
            }

            val normalizedChromaResidual = chromaDistance / CHROMA_DISTANCE_THRESHOLD
            chromaConfidence = 1f / (
                1f + CHROMA_CONFIDENCE_STRENGTH *
                    normalizedChromaResidual * normalizedChromaResidual
                )
        }

        val normalizedLumaResidual = lumaDifference / lumaThreshold
        val lumaConfidence = 1f / (
            1f + LUMA_CONFIDENCE_STRENGTH *
                normalizedLumaResidual * normalizedLumaResidual
            )
        return (lumaConfidence * chromaConfidence).coerceIn(
            MIN_TEMPORAL_CONFIDENCE_WEIGHT,
            1f
        )
    }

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
