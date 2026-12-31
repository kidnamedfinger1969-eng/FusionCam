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
        overOffsetEv: Float = 1f
    ): Int = fusePixelWithNormalization(
        centre,
        under,
        over,
        2f.pow(-underOffsetEv),
        2f.pow(-overOffsetEv)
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
        regionProfile: Int = 0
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

        val region = regionProfile and 0x3
        val texture = (regionProfile ushr 2) and 0x3
        val regionConfidence = ((regionProfile ushr 4) and 0xf) / 15f
        // Fine, stable detail should not be softened by blending two aligned
        // brackets when the centre exposure already contains usable detail.
        if (centreY in 0.08f..0.92f && texture == 2) {
            val protection = 1f - 0.14f * (regionConfidence.takeIf { it > 0f } ?: 1f)
            underWeight *= protection
            overWeight *= protection
        } else if (centreY in 0.08f..0.92f && texture == 1) {
            underWeight *= 0.96f
            overWeight *= 0.96f
        }

        val total = (centreWeight + underWeight + overWeight).coerceAtLeast(0.0001f)
        val red = weightedComponent(centre, under, over, 16, centreWeight, underWeight, overWeight, total)
        val green = weightedComponent(centre, under, over, 8, centreWeight, underWeight, overWeight, total)
        val blue = weightedComponent(centre, under, over, 0, centreWeight, underWeight, overWeight, total)
        // Stabilize colour in recognized regions without flattening fused
        // luminance. Skin receives the strongest restraint; landscape colours
        // use smaller adjustments to avoid suppressing genuine colour variation.
        val chromaBlend = when (region) {
            1 -> 0.18f
            2 -> 0.11f
            3 -> 0.15f
            else -> 0f
        } * regionConfidence
        if (chromaBlend > 0f) {
            val blend = chromaBlend
            val fusedY = red * 0.2126f + green * 0.7152f + blue * 0.0722f
            val centreRed = component(centre, 16)
            val centreGreen = component(centre, 8)
            val centreBlue = component(centre, 0)
            val centreY = centreRed * 0.2126f + centreGreen * 0.7152f + centreBlue * 0.0722f
            val stableRed = (fusedY + (red - fusedY) * (1f - blend) +
                (centreRed - centreY) * blend).roundToInt().coerceIn(0, 255)
            val stableGreen = (fusedY + (green - fusedY) * (1f - blend) +
                (centreGreen - centreY) * blend).roundToInt().coerceIn(0, 255)
            val stableBlue = (fusedY + (blue - fusedY) * (1f - blend) +
                (centreBlue - centreY) * blend).roundToInt().coerceIn(0, 255)
            return (0xff shl 24) or (stableRed shl 16) or (stableGreen shl 8) or stableBlue
        }
        return (0xff shl 24) or (red shl 16) or (green shl 8) or blue
    }

    internal fun fusePixelForTest(
        centre: Int, under: Int, over: Int,
        underOffsetEv: Float = -1f, overOffsetEv: Float = 1f,
        regionProfile: Int = 0
    ): Int = fusePixelWithNormalization(
        centre, under, over, 2f.pow(-underOffsetEv), 2f.pow(-overOffsetEv), regionProfile
    )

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
