package com.fusioncam

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Exposure bracket planning and pixel-level multi-exposure fusion math. */
internal data class FusionHdrExposure(val compensationIndex: Int, val offsetEv: Float)

internal data class FusionHdrExposureCalibration(
    val underOffsetEv: Float,
    val overOffsetEv: Float,
    val underNormalization: Float,
    val overNormalization: Float
)

internal object FusionHdrMath {
    private const val WELL_EXPOSED_SIGMA = 0.23f
    private const val GHOST_REJECTION_THRESHOLD = 0.32f
    private const val GHOST_CHROMA_THRESHOLD = 0.30f
    // Modest alternate-exposure restraint in well-exposed detail regions only.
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
        highlightFraction: Double,
        motionScore: Double = 0.0
    ): Float {
        if (!shadowFraction.isFinite() || !highlightFraction.isFinite()) return 1f
        val shadows = shadowFraction.coerceIn(0.0, 1.0)
        val highlights = highlightFraction.coerceIn(0.0, 1.0)
        // Narrow the bracket for motion so moving subjects see less inter-frame
        // exposure and temporal mismatch. Keep the widest bracket for static HDR.
        // If motion is unknown, prefer a conservative bracket over risking temporal ghosting.
        if (!motionScore.isFinite() || motionScore >= 0.22) return 1f
        return when {
            shadows >= 0.18 && highlights >= 0.04 -> 1.33f
            shadows >= 0.25 || highlights >= 0.08 -> 1.15f
            else -> 1f
        }
    }

    /**
     * Scene-meter readings may be retained while the preview is paused or
     * camera analysis is restarting. Only use recent, well-formed readings
     * to widen an HDR bracket; otherwise choose the conservative 1 EV bracket.
     */
    fun recommendedBracketOffsetEvForScene(
        reading: OfflineSceneReading?,
        readingAgeMs: Long
    ): Float {
        if (reading == null || readingAgeMs < 0L ||
            readingAgeMs > MAX_SCENE_READING_AGE_MS
        ) return 1f

        val shadows = reading.shadowFraction
        val highlights = reading.highlightFraction
        val motion = reading.motionScore
        val luminance = reading.averageLuminance
        if (!shadows.isFinite() || shadows !in 0.0..1.0 ||
            !highlights.isFinite() || highlights !in 0.0..1.0 ||
            !motion.isFinite() || motion !in 0.0..1.0 ||
            !luminance.isFinite() || luminance !in 0.0..255.0
        ) return 1f

        return recommendedBracketOffsetEv(shadows, highlights, motion)
    }

    const val MAX_SCENE_READING_AGE_MS = 1_200L

    /**
     * Stop adding bracket frames only when a fresh preview analysis reports
     * strong movement. A stale or missing meter reading must not block capture.
     */
    fun shouldAbortBracketForMotion(
        motionScore: Double?,
        readingAgeMs: Long,
        maximumReadingAgeMs: Long = MAX_SCENE_READING_AGE_MS
    ): Boolean {
        if (motionScore == null || !motionScore.isFinite() ||
            readingAgeMs < 0L || readingAgeMs > maximumReadingAgeMs
        ) return false
        return motionScore >= 0.48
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

    /**
     * Finds the next distinct alignment peak, ignoring the immediate
     * neighbourhood around the best offset. Adjacent offsets are usually part
     * of the same correlation peak and must not make a sound estimate appear
     * ambiguous. Invalid dimensions or indices return positive infinity so
     * the caller's reliability check safely rejects the estimate.
     */
    fun secondBestDistinctAlignmentError(
        errors: FloatArray,
        side: Int,
        bestIndex: Int,
        excludedNeighbourRadius: Int = 1
    ): Float {
        if (side <= 0 || side.toLong() * side.toLong() != errors.size.toLong() ||
            bestIndex !in errors.indices || excludedNeighbourRadius < 0
        ) return Float.POSITIVE_INFINITY

        val bestX = bestIndex % side
        val bestY = bestIndex / side
        var secondBest = Float.POSITIVE_INFINITY
        for (y in 0 until side) {
            for (x in 0 until side) {
                if (kotlin.math.abs(x - bestX) <= excludedNeighbourRadius &&
                    kotlin.math.abs(y - bestY) <= excludedNeighbourRadius
                ) continue
                val error = errors[y * side + x]
                if (error.isFinite() && error >= 0f && error < secondBest) {
                    secondBest = error
                }
            }
        }
        return secondBest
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

    /**
     * Measures the exposure offsets from the saved frames rather than trusting
     * requested AE-compensation values. ISO × shutter-time is an exposure
     * proxy for this fixed-aperture, same-camera bracket. Missing or reversed
     * readings are rejected so the caller can keep the untouched centre JPEG.
     */
    fun calibrateActualExposure(
        centre: StillCaptureExposure,
        under: StillCaptureExposure,
        over: StillCaptureExposure
    ): FusionHdrExposureCalibration? {
        if (listOf(centre, under, over).any { it.flashFired != false }) return null

        val centreLogExposure = log2Exposure(centre) ?: return null
        val underLogExposure = log2Exposure(under) ?: return null
        val overLogExposure = log2Exposure(over) ?: return null

        val underOffsetEv = (underLogExposure - centreLogExposure).toFloat()
        val overOffsetEv = (overLogExposure - centreLogExposure).toFloat()
        if (!underOffsetEv.isFinite() || !overOffsetEv.isFinite() ||
            underOffsetEv !in -MAX_ACTUAL_BRACKET_OFFSET_EV..-MIN_ACTUAL_BRACKET_OFFSET_EV ||
            overOffsetEv !in MIN_ACTUAL_BRACKET_OFFSET_EV..MAX_ACTUAL_BRACKET_OFFSET_EV
        ) return null

        val underNormalization = 2.0.pow(-underOffsetEv.toDouble()).toFloat()
        val overNormalization = 2.0.pow(-overOffsetEv.toDouble()).toFloat()
        if (!underNormalization.isFinite() || underNormalization <= 0f ||
            !overNormalization.isFinite() || overNormalization <= 0f
        ) return null

        return FusionHdrExposureCalibration(
            underOffsetEv = underOffsetEv,
            overOffsetEv = overOffsetEv,
            underNormalization = underNormalization,
            overNormalization = overNormalization
        )
    }

    private fun log2Exposure(exposure: StillCaptureExposure): Double? {
        val iso = exposure.iso?.takeIf { it > 0 }?.toDouble() ?: return null
        val shutterNs = exposure.exposureTimeNs?.takeIf { it > 0L }?.toDouble() ?: return null
        val logExposure = (ln(iso) + ln(shutterNs)) / LN_2
        return logExposure.takeIf { it.isFinite() }
    }

    private const val MIN_ACTUAL_BRACKET_OFFSET_EV = 0.25f
    private const val MAX_ACTUAL_BRACKET_OFFSET_EV = 3.0f
    private const val LN_2 = 0.6931471805599453

    /**
     * Subpixel sample from four neighbouring ARGB pixels. Fixed-point channel
     * interpolation keeps per-pixel work bounded; exposure fusion applies its
     * established well-exposed weighting and ghost-rejection checks afterwards.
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

        if (shouldRejectGhostSample(centre, under, underNormalization)) {
            underWeight *= 0.04f
        }
        if (shouldRejectGhostSample(centre, over, overNormalization)) {
            overWeight *= 0.04f
        }

        // In safe, already well-exposed midtones, keep a little more of the
        // centre frame's local structure. Clipped or dark centre pixels retain
        // the original alternate-exposure weights for dynamic-range recovery.
        val regionalDetailWeight = regionalAlternateExposureWeight(
            centre, centreY, centreWeight, regionMask
        )
        underWeight *= regionalDetailWeight
        overWeight *= regionalDetailWeight

        val total = (centreWeight + underWeight + overWeight).coerceAtLeast(0.0001f)
        val red = weightedComponent(centre, under, over, 16, centreWeight, underWeight, overWeight, total)
        val green = weightedComponent(centre, under, over, 8, centreWeight, underWeight, overWeight, total)
        val blue = weightedComponent(centre, under, over, 0, centreWeight, underWeight, overWeight, total)
        return (0xff shl 24) or (red shl 16) or (green shl 8) or blue
    }

    /**
     * Reject an alternate exposure when it disagrees with the centre frame
     * after exposure normalization. Luminance catches large motion/occlusion;
     * chromaticity also catches moving objects with similar brightness but a
     * different colour. Near-black and clipped samples are excluded because
     * their colour ratios are unstable and the exposure weights already penalize them.
     */
    private fun shouldRejectGhostSample(
        centre: Int,
        candidate: Int,
        candidateNormalization: Float
    ): Boolean {
        val centreY = luminance(centre)
        val candidateY = luminance(candidate)
        if (centreY !in 0.06f..0.94f || candidateY !in 0.04f..0.96f) return false

        val normalizedCandidateY = (candidateY * candidateNormalization).coerceIn(0f, 1.5f)
        if (abs(normalizedCandidateY - centreY) > GHOST_REJECTION_THRESHOLD) return true

        if (hasClippedColourChannel(centre) || hasClippedColourChannel(candidate)) return false
        return chromaticityDistance(centre, centreY, candidate, candidateY) > GHOST_CHROMA_THRESHOLD
    }

    internal fun isGhostSampleForTest(
        centre: Int,
        candidate: Int,
        candidateNormalization: Float
    ): Boolean = shouldRejectGhostSample(centre, candidate, candidateNormalization)

    /** Exposes the safe-midtones-only regional detail restraint to unit tests. */
    internal fun regionalAlternateExposureWeightForTest(
        centre: Int,
        regionMask: Int
    ): Float {
        val centreY = luminance(centre)
        return regionalAlternateExposureWeight(
            centre, centreY, weightForLuma(centreY), regionMask
        )
    }

    private fun hasClippedColourChannel(pixel: Int): Boolean =
        component(pixel, 16) <= 2 || component(pixel, 16) >= 253 ||
            component(pixel, 8) <= 2 || component(pixel, 8) >= 253 ||
            component(pixel, 0) <= 2 || component(pixel, 0) >= 253

    private fun chromaticityDistance(
        first: Int,
        firstLuma: Float,
        second: Int,
        secondLuma: Float
    ): Float {
        val safeFirstLuma = firstLuma.coerceAtLeast(0.04f)
        val safeSecondLuma = secondLuma.coerceAtLeast(0.04f)
        val redDistance = abs(component(first, 16) / 255f / safeFirstLuma -
            component(second, 16) / 255f / safeSecondLuma)
        val greenDistance = abs(component(first, 8) / 255f / safeFirstLuma -
            component(second, 8) / 255f / safeSecondLuma)
        val blueDistance = abs(component(first, 0) / 255f / safeFirstLuma -
            component(second, 0) / 255f / safeSecondLuma)
        return (redDistance + greenDistance + blueDistance) / 3f
    }

    internal fun fusePixelForTest(
        centre: Int, under: Int, over: Int,
        underOffsetEv: Float = -1f, overOffsetEv: Float = 1f
    ): Int = fusePixel(centre, under, over, underOffsetEv, overOffsetEv)

    private fun regionalAlternateExposureWeight(
        centre: Int,
        centreY: Float,
        centreWeight: Float,
        regionMask: Int
    ): Float {
        // Do not hold back alternate frames where the reference may have lost
        // highlight or shadow information; preserving dynamic range takes priority.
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
