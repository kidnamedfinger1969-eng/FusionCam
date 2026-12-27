package com.fusioncam

/**
 * Conservative gate for rejecting visibly moving scenes from five-frame
 * Night Mode. A score is usable only while its scene-analysis sample is fresh.
 */
internal object NightModeCapturePolicy {
    const val MAX_SCENE_READING_AGE_MS = 1_200L
    const val MIN_MOTION_SCORE_TO_ABORT = 0.48f

    fun shouldAbortForMotion(motionScore: Float?, readingAgeMs: Long): Boolean {
        if (motionScore == null || !motionScore.isFinite()) return false
        if (readingAgeMs !in 0L..MAX_SCENE_READING_AGE_MS) return false
        return motionScore >= MIN_MOTION_SCORE_TO_ABORT
    }
}
