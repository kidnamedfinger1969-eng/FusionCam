package com.fusioncam

import kotlin.math.roundToInt

/**
 * Conservative exposure bias for direct rear-camera flash stills.
 *
 * The user's selected exposure compensation remains the base value. This
 * helper derives a lower capture/preview index without mutating that setting,
 * so switching flash off restores the user's exact compensation.
 */
internal object FlashExposureMath {
    const val DEFAULT_FLASH_BIAS_EV = -0.7f

    /**
     * Ambient preview metering can ask for positive EV in a dark room, but a
     * direct flash supplies additional illumination at capture time. Do not
     * carry a positive ambient-only recommendation into a flash exposure.
     * Negative highlight-protection recommendations remain available.
     */
    fun directorExposureEv(recommendedEv: Float, flashEnabled: Boolean): Float {
        if (!recommendedEv.isFinite()) return 0f
        return if (flashEnabled) recommendedEv.coerceAtMost(0f) else recommendedEv
    }

    fun compensatedIndex(
        baseIndex: Int,
        lower: Int,
        upper: Int,
        stepEv: Float,
        biasEv: Float = DEFAULT_FLASH_BIAS_EV
    ): Int? {
        if (lower > upper || !stepEv.isFinite() || stepEv <= 0f ||
            !biasEv.isFinite() || biasEv >= 0f
        ) return null

        val base = baseIndex.coerceIn(lower, upper)
        val biasSteps = (biasEv / stepEv).roundToInt()
        if (biasSteps >= 0) return null

        // If the full requested bias cannot fit in the device range, leave
        // the user's base compensation untouched instead of applying a
        // smaller, inconsistent partial bias.
        val candidate = base + biasSteps
        if (candidate < lower || candidate > upper) return null
        return candidate.takeIf { it < base }
    }
}
