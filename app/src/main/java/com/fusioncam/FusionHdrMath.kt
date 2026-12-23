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

    /**
     * Fuses three aligned SDR samples. Well-exposed samples receive more weight.
     * In mid-tones, exposure-normalized disagreement with the centre frame is
     * treated as possible motion and suppressed to reduce ghosting.
     */
    fun fusePixel(
        centre: Int,
        under: Int,
        over: Int,
        underOffsetEv: Float = -1f,
        overOffsetEv: Float = 1f
    ): Int {
        val centreY = luminance(centre)
        val underY = luminance(under)
        val overY = luminance(over)
        var centreWeight = wellExposedWeight(centreY)
        var underWeight = wellExposedWeight(underY)
        var overWeight = wellExposedWeight(overY)

        if (centreY in 0.06f..0.94f) {
            if (underY in 0.04f..0.96f) {
                val normalized = (underY * 2f.pow(-underOffsetEv)).coerceIn(0f, 1.5f)
                if (abs(normalized - centreY) > GHOST_REJECTION_THRESHOLD) underWeight *= 0.04f
            }
            if (overY in 0.04f..0.96f) {
                val normalized = (overY * 2f.pow(-overOffsetEv)).coerceIn(0f, 1.5f)
                if (abs(normalized - centreY) > GHOST_REJECTION_THRESHOLD) overWeight *= 0.04f
            }
        }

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

    private fun wellExposedWeight(value: Float): Float {
        val distance = (value - 0.5f) / WELL_EXPOSED_SIGMA
        val gaussian = exp(-0.5f * distance * distance)
        val clippingPenalty = if (value <= 0.015f || value >= 0.985f) 0.015f else 1f
        return (gaussian * clippingPenalty).coerceAtLeast(0.0005f)
    }

    private fun luminance(pixel: Int): Float =
        (component(pixel, 16) * 0.2126f + component(pixel, 8) * 0.7152f + component(pixel, 0) * 0.0722f) / 255f

    private fun component(pixel: Int, shift: Int): Int = (pixel ushr shift) and 0xff
}
