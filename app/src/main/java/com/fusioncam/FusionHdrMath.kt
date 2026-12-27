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
        regionMask: Int = 0
    ): Int {
        val centreY = luminance(centre)
        val underY = luminance(under)
        val overY = luminance(over)
        var centreWeight = weightForLuma(centreY)
        var underWeight = weightForLuma(underY)
        var overWeight = weightForLuma(overY)

        if (centreY in 0.06f..0.94f) {
            if (underY in 0.04f..0.96f &&
                abs((underY * underNormalization).coerceIn(0f, 1.5f) - centreY) >
                    GHOST_REJECTION_THRESHOLD
            ) underWeight *= 0.04f
            if (overY in 0.04f..0.96f &&
                abs((overY * overNormalization).coerceIn(0f, 1.5f) - centreY) >
                    GHOST_REJECTION_THRESHOLD
            ) overWeight *= 0.04f
        }

        // Preserve extra centre-frame detail in skin/texture regions only when
        // the centre exposure is already safe. Dark or clipped pixels retain
        // the full alternate-exposure contribution needed for HDR recovery.
        val regionalWeight = regionalAlternateExposureWeight(
            centre, centreY, centreWeight, regionMask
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
        val value = (
            component(centre, shift) * centreWeight +
                component(under, shift) * underWeight +
                component(over, shift) * overWeight
            ) / total
        return value.roundToInt().coerceIn(0, 255)
    }

    private fun luminance(pixel: Int): Float =
        (component(pixel, 16) * 0.2126f + component(pixel, 8) * 0.7152f + component(pixel, 0) * 0.0722f) / 255f

    private fun component(pixel: Int, shift: Int): Int = (pixel ushr shift) and 0xff
}
