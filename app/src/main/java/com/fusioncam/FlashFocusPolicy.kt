package com.fusioncam

import android.hardware.camera2.CaptureResult

/**
 * Policy for the short autofocus preflight used by regular rear-camera flash
 * photos. Pro mode and non-flash captures stay on the user's existing path.
 */
internal object FlashFocusPolicy {
    const val FOCUS_TIMEOUT_MS = 2_200L
    const val POST_FOCUS_SETTLE_MS = 200L
    const val AF_STATE_POLL_INTERVAL_MS = 50L
    const val LOW_LIGHT_FOCUS_TIMEOUT_MS = 2_800L
    const val FOCUS_RETRY_TIMEOUT_MS = 1_200L
    private const val RECENT_TAP_FOCUS_MAX_AGE_MS = 5_000L

    fun shouldRunPreCaptureFocus(
        flashEnabled: Boolean,
        rearCamera: Boolean,
        photoMode: Boolean,
        proCameraActive: Boolean
    ): Boolean = flashEnabled && rearCamera && photoMode && !proCameraActive

    fun shouldUseRecentTapFocus(
        nowElapsedMs: Long,
        lastTapElapsedMs: Long
    ): Boolean = lastTapElapsedMs > 0L &&
        nowElapsedMs >= lastTapElapsedMs &&
        nowElapsedMs - lastTapElapsedMs <= RECENT_TAP_FOCUS_MAX_AGE_MS

    fun shouldUseAppliedFaceAf(
        faceRegionApplied: Boolean,
        faceAfSupported: Boolean,
        continuousAfActive: Boolean,
        recentTapFocus: Boolean
    ): Boolean = faceRegionApplied && faceAfSupported &&
        continuousAfActive && !recentTapFocus

    /**
     * Give autofocus a little more time only when the offline preview meter
     * sees a dark, mostly static scene. Moving scenes keep the normal bound.
     */
    fun focusTimeoutMs(sceneReading: OfflineSceneReading?): Long {
        if (sceneReading == null) return FOCUS_TIMEOUT_MS
        return if (sceneReading.averageLuminance < 65.0 && sceneReading.motionScore < 0.22) {
            LOW_LIGHT_FOCUS_TIMEOUT_MS
        } else {
            FOCUS_TIMEOUT_MS
        }
    }

    /** Allow one fresh AF trigger after an unsuccessful first attempt, but only
     * while the same camera request is still active. */
    fun shouldRetryUnsuccessfulFocus(
        attemptNumber: Int,
        cameraStillActive: Boolean,
        activityActive: Boolean
    ): Boolean = attemptNumber == 1 && cameraStillActive && activityActive

    fun isAfConverged(afState: Int?): Boolean =
        afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
            afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
}
