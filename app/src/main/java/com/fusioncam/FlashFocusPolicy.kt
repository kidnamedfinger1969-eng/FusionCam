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
    const val FLASH_FOCUS_ASSIST_WARMUP_MS = 400L
    const val FLASH_FOCUS_ASSIST_RELEASE_MS = 120L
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

    fun shouldUseTorchAssist(
        flashEnabled: Boolean,
        rearCamera: Boolean,
        photoMode: Boolean,
        proCameraActive: Boolean,
        hasFlashUnit: Boolean
    ): Boolean = flashEnabled && rearCamera && photoMode &&
        !proCameraActive && hasFlashUnit

    fun shouldUseAppliedFaceAf(
        faceRegionApplied: Boolean,
        faceAfSupported: Boolean,
        continuousAfActive: Boolean,
        recentTapFocus: Boolean
    ): Boolean = faceRegionApplied && faceAfSupported &&
        continuousAfActive && !recentTapFocus

    fun isAfConverged(afState: Int?): Boolean =
        afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
            afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
}
