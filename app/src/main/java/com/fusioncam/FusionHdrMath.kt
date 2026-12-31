package com.fusioncam

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/** Exposure bracket planning and pixel-level multi-exposure fusion math. */
internal data class FusionHdrExposure(val compensationIndex: Int, val offsetEv: Float)

internal object FusionHdrMath {
    private const val WELL_EXPOSED_SIGMA = 0.23f
    private const val GHOST_REJECTION_THRESHOLD = 0.32f
    private const val MIN_CHROMA_CHECK_LUMA = 0.025f
    private const val HDR_CHROMA_DISTANCE_THRESHOLD = 0.38f
    // Local structure checks are only meaningful for distinct, reliable edges.
    private const val HDR_SPATIAL_MIN_EDGE_ENERGY = 0.16f
    private const val HDR_SPATIAL_MISMATCH_START = 0.22f
    private const val HDR_SPATIAL_MISMATCH_END = 0.85f
    private const val HDR_SPATIAL_MIN_WEIGHT = 0.08f
    private val SRGB_TO_LINEAR = FloatArray(256) { channel ->
        val value = channel / 255f
        if (value <= 0.04045f) {
            value / 12.92f
        } else {
            (((value + 0.055f) / 1.055f).toDouble().pow(2.4)).toFloat()
        }
    }
    // Pixel fusion is accumulated in linear light, then encoded through a
    // lookup table so the full-resolution HDR loop does not call pow() per pixel.
    private const val LINEAR_TO_SRGB_TABLE_SIZE = 4_096
    private val LINEAR_TO_SRGB = IntArray(LINEAR_TO_SRGB_TABLE_SIZE + 1) { index ->
        val linear = index.toFloat() / LINEAR_TO_SRGB_TABLE_SIZE
        val encoded = if (linear <= 0.0031308f) {
            linear * 12.92f
        } else {
            (1.055 * linear.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
        }
        (encoded * 255f).roundToInt().coerceIn(0, 255)
    }
    // In safe, well-exposed regions, keep slightly more centre-frame structure.
    private const val SKIN_TEXTURE_HDR_DETAIL_WEIGHT = 0.70f
    private const val SKIN_HDR_DETAIL_WEIGHT = 0.82f
    private const val TEXTURE_HDR_DETAIL_WEIGHT = 0.78f
    private const val LANDSCAPE_HDR_DETAIL_WEIGHT = 0.94f
    private val WELL_EXPOSED_WEIGHT = FloatArray(256) { channel ->
        val value = channel / 255f
        val distance = (value - 0.5f) / WELL_EXPOSED_SIGMA
        val gaussian = exp(-0.5f * distance * distance)
        val clippingPenalty = if (value <= 0.015f || value >= 0.985f) 0.015f else 1f
        (gaussian * clippingPenalty).coerceAtLeast(0.0005f)
    }

    /**
     * Widens the bracket when the live preview contains both deep shadows and
     * clipped highlights. The result is deliberately conservative so it can
     * still fit typical mid-range Camera2 exposure-compensation ranges.
     */
    fun recommendedBracketOffsetEv(
        shadowFraction: Double,
        highlightFraction: Double
    ): Float {
        if (!shadowFraction.isFinite() || !highlightFraction.isFinite()) return 1f
        val shadows = shadowFraction.coerceIn(0.0, 1.0)
        val highlights = highlightFraction.coerceIn(0.0, 1.0)
        return when {
            shadows >= 0.18 && highlights >= 0.04 -> 1.33f
            shadows >= 0.25 || highlights >= 0.08 -> 1.15f
            else -> 1f
        }
    }

    /**
     * Rejects ambiguous thumbnail alignment. A flat or low-texture scene can
     * produce almost identical errors for many shifts; accepting one of those
     * arbitrary offsets would create avoidable ghosting in the full-size fuse.
     */
    fun isAlignmentReliable(bestError: Float, secondBestError: Float): Boolean {
        if (!bestError.isFinite() || !secondBestError.isFinite()) return false
        if (bestError < 0f || secondBestError < bestError) return false
        return bestError <= 0.35f && (secondBestError - bestError) >= 0.0015f
    }

    /** Returns centre, under-exposed, and over-exposed settings only when both sides are available. */
    fun createBracket(
        baseIndex: Int,
        lowerIndex: Int,
        upperIndex: Int,
        stepEv: Float,
        targetOffsetEv: Float = 1f
    ): List<FusionHdrExposure>? {
        if (lowerIndex > baseIndex || upperIndex < baseIndex ||
            stepEv <= 0f || !stepEv.isFinite() ||
            targetOffsetEv <= 0f || !targetOffsetEv.isFinite()
        ) return null

        val steps = (targetOffsetEv / stepEv).roundToInt().coerceAtLeast(1)
        val underIndex = (baseIndex - steps).coerceAtLeast(lowerIndex)
        val overIndex = (baseIndex + steps).coerceAtMost(upperIndex)
        if (underIndex == baseIndex || overIndex == baseIndex) return null

        return listOf(
            FusionHdrExposure(baseIndex, 0f),
            FusionHdrExposure(underIndex, (underIndex - baseIndex) * stepEv),
            FusionHdrExposure(overIndex, (overIndex - baseIndex) * stepEv)
        )
    }

    /** Convenience wrapper used by tests and non-streaming callers. */
    fun fusePixel(
        centre: Int,
        under: Int,
        over: Int,
        underOffsetEv: Float = -1f,
        overOffsetEv: Float = 1f,
        regionMask: Int = 0
    ): Int = fusePixelWithNormalization(
        centre,
        under,
        over,
        2f.pow(-underOffsetEv),
        2f.pow(-overOffsetEv),
        regionMask
    )

    /**
     * Exposure-normalization factors are precomputed once per image, not once
     * per pixel, so full-resolution processing avoids millions of pow() calls.
     */
    fun fusePixelWithNormalization(
        centre: Int,
        under: Int,
        over: Int,
        underNormalization: Float,
        overNormalization: Float,
        regionMask: Int = 0,
        centreLeft: Int = centre,
        centreRight: Int = centre,
        centreAbove: Int = centre,
        centreBelow: Int = centre,
        underLeft: Int = under,
        underRight: Int = under,
        underAbove: Int = under,
        underBelow: Int = under,
        overLeft: Int = over,
        overRight: Int = over,
        overAbove: Int = over,
        overBelow: Int = over
    ): Int {
        val centreY = luminance(centre)
        val underY = luminance(under)
        val overY = luminance(over)
        var centreWeight = weightForLuma(centreY)
        var underWeight = weightForLuma(underY)
        var overWeight = weightForLuma(overY)

        if (centreY in 0.06f..0.94f) {
            if (underY in 0.04f..0.96f &&
                (abs((underY * underNormalization).coerceIn(0f, 1.5f) - centreY) >
                    GHOST_REJECTION_THRESHOLD ||
                    !isChromaticallyCompatible(centre, under, underNormalization))
            ) underWeight *= 0.04f
            if (overY in 0.04f..0.96f &&
                (abs((overY * overNormalization).coerceIn(0f, 1.5f) - centreY) >
                    GHOST_REJECTION_THRESHOLD ||
                    !isChromaticallyCompatible(centre, over, overNormalization))
            ) overWeight *= 0.04f

            // Compare local horizontal and vertical edge structure after exposure
            // normalization. Strongly disagreeing alternate samples contribute less,
            // while clipped/dark centres and unreliable flat neighbourhoods bypass it.
            underWeight *= hdrSpatialAgreementWeight(
                centre, under, underNormalization,
                centreLeft, centreRight, centreAbove, centreBelow,
                underLeft, underRight, underAbove, underBelow
            )
            overWeight *= hdrSpatialAgreementWeight(
                centre, over, overNormalization,
                centreLeft, centreRight, centreAbove, centreBelow,
                overLeft, overRight, overAbove, overBelow
            )
        }

        // Preserve extra centre-frame detail in skin/texture regions only when
        // the centre exposure is already safe. Dark or clipped pixels retain
        // the full alternate-exposure contribution needed for HDR recovery.
        val pixelRegionMask =
            AdaptivePhotoRegionClassifier.refineMaskForPixel(centre, regionMask)
        val regionalWeight = regionalAlternateExposureWeight(
            centre, centreY, centreWeight, pixelRegionMask
        )
        underWeight *= regionalWeight
        overWeight *= regionalWeight

        val total = (centreWeight + underWeight + overWeight).coerceAtLeast(0.0001f)
        val red = weightedComponent(centre, under, over, 16, centreWeight, underWeight, overWeight, total)
        val green = weightedComponent(centre, under, over, 8, centreWeight, underWeight, overWeight, total)
        val blue = weightedComponent(centre, under, over, 0, centreWeight, underWeight, overWeight, total)
        return (0xff shl 24) or (red shl 16) or (green shl 8) or blue
    }

    internal fun fusePixelForTest(
        centre: Int, under: Int, over: Int,
        underOffsetEv: Float = -1f, overOffsetEv: Float = 1f
    ): Int = fusePixel(centre, under, over, underOffsetEv, overOffsetEv)

    internal fun regionalAlternateExposureWeightForTest(
        centre: Int,
        regionMask: Int
    ): Float {
        val centreY = luminance(centre)
        return regionalAlternateExposureWeight(
            centre, centreY, weightForLuma(centreY), regionMask
        )
    }

    private fun regionalAlternateExposureWeight(
        centre: Int,
        centreY: Float,
        centreWeight: Float,
        regionMask: Int
    ): Float {
        if (centreY !in 0.12f..0.84f || centreWeight < 0.55f ||
            hasClippedColourChannel(centre)
        ) return 1f

        val skin = (regionMask and AdaptivePhotoRegionClassifier.SKIN) != 0
        val texture = (regionMask and AdaptivePhotoRegionClassifier.FINE_TEXTURE) != 0
        val landscape = (regionMask and AdaptivePhotoRegionClassifier.LANDSCAPE) != 0
        return when {
            skin && texture -> SKIN_TEXTURE_HDR_DETAIL_WEIGHT
            skin -> SKIN_HDR_DETAIL_WEIGHT
            texture -> TEXTURE_HDR_DETAIL_WEIGHT
            landscape -> LANDSCAPE_HDR_DETAIL_WEIGHT
            else -> 1f
        }
    }

    internal fun chromaCompatibleForTest(
        reference: Int,
        candidate: Int,
        candidateNormalization: Float
    ): Boolean = isChromaticallyCompatible(reference, candidate, candidateNormalization)

    /**
     * Compare normalized linear-light chromaticity as well as luminance when
     * deciding whether an alternate exposure belongs to the same scene pixel.
     * This prevents a moving, equally-bright differently-coloured object from
     * bleeding into the reference frame. Near-black and clipped samples skip
     * this extra test because their channel ratios are numerically unreliable.
     */
    private fun isChromaticallyCompatible(
        reference: Int,
        candidate: Int,
        candidateNormalization: Float
    ): Boolean {
        if (!candidateNormalization.isFinite() || candidateNormalization <= 0f) return false

        val referenceRed = SRGB_TO_LINEAR[component(reference, 16)]
        val referenceGreen = SRGB_TO_LINEAR[component(reference, 8)]
        val referenceBlue = SRGB_TO_LINEAR[component(reference, 0)]
        val candidateRed = (SRGB_TO_LINEAR[component(candidate, 16)] * candidateNormalization)
            .coerceIn(0f, 1.5f)
        val candidateGreen = (SRGB_TO_LINEAR[component(candidate, 8)] * candidateNormalization)
            .coerceIn(0f, 1.5f)
        val candidateBlue = (SRGB_TO_LINEAR[component(candidate, 0)] * candidateNormalization)
            .coerceIn(0f, 1.5f)

        val referenceLuma = linearLuminance(referenceRed, referenceGreen, referenceBlue)
        val candidateLuma = linearLuminance(candidateRed, candidateGreen, candidateBlue)
        if (minOf(referenceLuma, candidateLuma) < MIN_CHROMA_CHECK_LUMA) return true

        // A clipped channel must not disable the entire colour check.
        // Compare every channel that retains usable sensor values in both frames.
        // Normalize each usable channel by full pixel luminance: this preserves
        // useful colour evidence even when only one shared channel remains.
        var reliableChannels = 0
        var chromaDistanceSum = 0f

        val referenceRedByte = component(reference, 16)
        val candidateRedByte = component(candidate, 16)
        if (referenceRedByte in 3..252 && candidateRedByte in 3..252) {
            chromaDistanceSum += abs(
                referenceRed / referenceLuma - candidateRed / candidateLuma
            )
            reliableChannels++
        }

        val referenceGreenByte = component(reference, 8)
        val candidateGreenByte = component(candidate, 8)
        if (referenceGreenByte in 3..252 && candidateGreenByte in 3..252) {
            chromaDistanceSum += abs(
                referenceGreen / referenceLuma - candidateGreen / candidateLuma
            )
            reliableChannels++
        }

        val referenceBlueByte = component(reference, 0)
        val candidateBlueByte = component(candidate, 0)
        if (referenceBlueByte in 3..252 && candidateBlueByte in 3..252) {
            chromaDistanceSum += abs(
                referenceBlue / referenceLuma - candidateBlue / candidateLuma
            )
            reliableChannels++
        }

        if (reliableChannels == 0) return true
        val chromaDistance = chromaDistanceSum / reliableChannels
        return chromaDistance.isFinite() && chromaDistance <= HDR_CHROMA_DISTANCE_THRESHOLD
    }

    /**
     * Measures whether an alternate exposure preserves the centre frame's local
     * edge direction and strength. Flat/noisy low-energy patches are not used as
     * evidence; clipped and deep-shadow centres keep their HDR recovery path.
     */
    private fun hdrSpatialAgreementWeight(
        reference: Int,
        candidate: Int,
        candidateNormalization: Float,
        referenceLeft: Int,
        referenceRight: Int,
        referenceAbove: Int,
        referenceBelow: Int,
        candidateLeft: Int,
        candidateRight: Int,
        candidateAbove: Int,
        candidateBelow: Int
    ): Float {
        if (!candidateNormalization.isFinite() || candidateNormalization <= 0f) {
            return HDR_SPATIAL_MIN_WEIGHT
        }
        val referenceCentreLuma = linearLuminanceForPixel(reference)
        val candidateCentreLuma =
            linearLuminanceForPixel(candidate) * candidateNormalization
        if (referenceCentreLuma !in 0.035f..0.94f ||
            candidateCentreLuma !in 0.035f..0.94f
        ) return 1f

        val referenceLeftLuma = linearLuminanceForPixel(referenceLeft)
        val referenceRightLuma = linearLuminanceForPixel(referenceRight)
        val referenceAboveLuma = linearLuminanceForPixel(referenceAbove)
        val referenceBelowLuma = linearLuminanceForPixel(referenceBelow)
        val candidateLeftLuma = linearLuminanceForPixel(candidateLeft) * candidateNormalization
        val candidateRightLuma = linearLuminanceForPixel(candidateRight) * candidateNormalization
        val candidateAboveLuma = linearLuminanceForPixel(candidateAbove) * candidateNormalization
        val candidateBelowLuma = linearLuminanceForPixel(candidateBelow) * candidateNormalization

        // Saturated or nearly-black neighbours do not provide dependable gradients.
        if (referenceLeftLuma !in 0.003f..0.98f ||
            referenceRightLuma !in 0.003f..0.98f ||
            referenceAboveLuma !in 0.003f..0.98f ||
            referenceBelowLuma !in 0.003f..0.98f ||
            candidateLeftLuma !in 0.003f..0.98f ||
            candidateRightLuma !in 0.003f..0.98f ||
            candidateAboveLuma !in 0.003f..0.98f ||
            candidateBelowLuma !in 0.003f..0.98f
        ) return 1f

        val referenceHorizontal = referenceRightLuma - referenceLeftLuma
        val referenceVertical = referenceBelowLuma - referenceAboveLuma
        val candidateHorizontal = candidateRightLuma - candidateLeftLuma
        val candidateVertical = candidateBelowLuma - candidateAboveLuma
        val edgeEnergy = abs(referenceHorizontal) + abs(referenceVertical) +
            abs(candidateHorizontal) + abs(candidateVertical)
        if (edgeEnergy < HDR_SPATIAL_MIN_EDGE_ENERGY) return 1f

        val disagreement = (
            abs(referenceHorizontal - candidateHorizontal) +
                abs(referenceVertical - candidateVertical)
            ) / edgeEnergy.coerceAtLeast(HDR_SPATIAL_MIN_EDGE_ENERGY)
        val rejection = (
            (disagreement - HDR_SPATIAL_MISMATCH_START) /
                (HDR_SPATIAL_MISMATCH_END - HDR_SPATIAL_MISMATCH_START)
            ).coerceIn(0f, 1f)
        return 1f - rejection * (1f - HDR_SPATIAL_MIN_WEIGHT)
    }

    private fun linearLuminanceForPixel(pixel: Int): Float =
        linearLuminance(
            SRGB_TO_LINEAR[component(pixel, 16)],
            SRGB_TO_LINEAR[component(pixel, 8)],
            SRGB_TO_LINEAR[component(pixel, 0)]
        )

    private fun linearLuminance(red: Float, green: Float, blue: Float): Float =
        red * 0.2126f + green * 0.7152f + blue * 0.0722f

    private fun hasClippedColourChannel(pixel: Int): Boolean =
        component(pixel, 16) <= 2 || component(pixel, 16) >= 253 ||
            component(pixel, 8) <= 2 || component(pixel, 8) >= 253 ||
            component(pixel, 0) <= 2 || component(pixel, 0) >= 253

    private fun weightForLuma(value: Float): Float =
        WELL_EXPOSED_WEIGHT[(value * 255f).roundToInt().coerceIn(0, 255)]

    private fun weightedComponent(
        centre: Int, under: Int, over: Int, shift: Int,
        centreWeight: Float, underWeight: Float, overWeight: Float, total: Float
    ): Int {
        if (!total.isFinite() || total <= 0f) return component(centre, shift)
        val linearValue = (
            SRGB_TO_LINEAR[component(centre, shift)] * centreWeight +
                SRGB_TO_LINEAR[component(under, shift)] * underWeight +
                SRGB_TO_LINEAR[component(over, shift)] * overWeight
            ) / total
        return linearToSrgbByte(linearValue)
    }

    internal fun weightedComponentForTest(
        centre: Int, under: Int, over: Int,
        shift: Int, centreWeight: Float, underWeight: Float, overWeight: Float
    ): Int {
        val total = centreWeight + underWeight + overWeight
        return weightedComponent(
            centre, under, over, shift,
            centreWeight, underWeight, overWeight, total
        )
    }

    private fun linearToSrgbByte(linear: Float): Int {
        val index = (linear.coerceIn(0f, 1f) * LINEAR_TO_SRGB_TABLE_SIZE)
            .roundToInt()
            .coerceIn(0, LINEAR_TO_SRGB_TABLE_SIZE)
        return LINEAR_TO_SRGB[index]
    }

    private fun luminance(pixel: Int): Float =
        (component(pixel, 16) * 0.2126f + component(pixel, 8) * 0.7152f + component(pixel, 0) * 0.0722f) / 255f

    private fun component(pixel: Int, shift: Int): Int = (pixel ushr shift) and 0xff
}
