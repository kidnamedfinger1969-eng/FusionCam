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
    const val LOW_LIGHT_FLASH_BIAS_EV = -0.9f
    const val HIGHLIGHT_FLASH_BIAS_EV = -1.0f
    const val MAX_SCENE_READING_AGE_MS = 1_200L

    /**
     * A fresh offline scene reading may request a little more protection when
     * flash is likely to dominate a dark scene or clipped highlights are common.
     * Backlit scenes keep the base bias so the flash can still fill the subject.
     * Missing, stale or malformed readings always use the known conservative
     * default. This never changes the user's exposure-compensation base index.
     */
    fun recommendedFlashBiasEv(
        reading: OfflineSceneReading?,
        readingAgeMs: Long
    ): Float {
        if (reading == null || readingAgeMs !in 0L..MAX_SCENE_READING_AGE_MS) {
            return DEFAULT_FLASH_BIAS_EV
        }

        val luminance = reading.averageLuminance
        val highlights = reading.highlightFraction
        val motion = reading.motionScore
        if (!luminance.isFinite() || luminance !in 0.0..255.0 ||
            !highlights.isFinite() || highlights !in 0.0..1.0 ||
            !motion.isFinite() || motion !in 0.0..1.0
        ) return DEFAULT_FLASH_BIAS_EV

        if (reading.sceneKind == OfflineSceneKind.BACKLIT) {
            return DEFAULT_FLASH_BIAS_EV
        }

        return when {
            highlights >= 0.12 -> HIGHLIGHT_FLASH_BIAS_EV
            luminance < 65.0 || motion >= 0.22 || highlights >= 0.06 ->
                LOW_LIGHT_FLASH_BIAS_EV
            else -> DEFAULT_FLASH_BIAS_EV
        }
    }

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
