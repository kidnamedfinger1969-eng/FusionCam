package com.fusioncam

import kotlin.math.abs
import kotlin.math.ln

internal data class NightModeExposureAssessment(
    val consistent: Boolean,
    val maximumDeviationStops: Double?,
    val reason: String
)

/**
 * Checks that a burst was captured at effectively the same exposure.
 *
 * ISO × exposure-time is used as a same-lens exposure proxy. The burst is
 * rejected when EXIF metadata is missing/invalid, flash fired, or the largest
 * deviation from the median exposure exceeds the allowed stop difference.
 */
internal object NightModeExposurePolicy {
    const val MAX_EXPOSURE_DEVIATION_STOPS = 0.25

    fun assess(exposures: List<StillCaptureExposure>): NightModeExposureAssessment {
        if (exposures.size !in NightModeMath.MIN_FRAME_COUNT..NightModeMath.MAX_FRAME_COUNT) {
            return NightModeExposureAssessment(false, null, "Unexpected burst frame count.")
        }
        if (exposures.any { it.flashFired != false }) {
            return NightModeExposureAssessment(
                false,
                null,
                "Flash state was not confirmed off for every burst frame."
            )
        }

        val stops = ArrayList<Double>(exposures.size)
        for (exposure in exposures) {
            val iso = exposure.iso?.takeIf { it > 0 }
                ?: return NightModeExposureAssessment(false, null, "ISO metadata is missing or invalid.")
            val exposureTimeNs = exposure.exposureTimeNs?.takeIf { it > 0L }
                ?: return NightModeExposureAssessment(false, null, "Shutter metadata is missing or invalid.")
            val product = iso.toDouble() * exposureTimeNs.toDouble()
            if (!product.isFinite() || product <= 0.0) {
                return NightModeExposureAssessment(false, null, "Exposure metadata is outside a valid range.")
            }
            stops += ln(product) / ln(2.0)
        }

        val ordered = stops.sorted()
        val middle = ordered.size / 2
        val median = if (ordered.size % 2 == 0) {
            (ordered[middle - 1] + ordered[middle]) * 0.5
        } else {
            ordered[middle]
        }
        val maximumDeviation = stops.maxOf { abs(it - median) }
        val consistent = maximumDeviation <= MAX_EXPOSURE_DEVIATION_STOPS
        return NightModeExposureAssessment(
            consistent = consistent,
            maximumDeviationStops = maximumDeviation,
            reason = if (consistent) {
                "Burst exposure is consistent."
            } else {
                "Burst exposure changed too much between frames."
            }
        )
    }

    fun areConsistent(exposures: List<StillCaptureExposure>): Boolean =
        assess(exposures).consistent
}
