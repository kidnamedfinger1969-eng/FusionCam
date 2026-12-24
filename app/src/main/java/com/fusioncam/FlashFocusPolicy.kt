package com.fusioncam

import android.hardware.camera2.CaptureRequest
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
    // Keep AF locked through the slowest initial wait, one retry, and shutter hand-off.
    const val FLASH_AF_AUTO_CANCEL_MS = 5_000L
    const val MAX_AF_STATE_AGE_MS = 500L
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

    /**
     * CameraX can report a successful focus future when AF is not supported.
     * Require an advertised AF mode and a usable AF metering region before
     * treating a flash preflight result as a real focus confirmation.
     */
    fun supportsMeteredAutofocus(
        availableAfModes: Set<Int>,
        hasAfModeRequestKey: Boolean,
        hasAfRegionsRequestKey: Boolean,
        maximumAfRegions: Int
    ): Boolean {
        if (!hasAfModeRequestKey || !hasAfRegionsRequestKey || maximumAfRegions <= 0) {
            return false
        }
        return availableAfModes.any { mode ->
            mode == CaptureRequest.CONTROL_AF_MODE_AUTO ||
                mode == CaptureRequest.CONTROL_AF_MODE_MACRO ||
                mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE ||
                mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
        }
    }

    fun shouldUseAppliedFaceAf(
        faceRegionApplied: Boolean,
        faceAfSupported: Boolean,
        continuousAfActive: Boolean,
        recentTapFocus: Boolean
    ): Boolean = faceRegionApplied && faceAfSupported &&
        continuousAfActive && !recentTapFocus

    const val MAX_SCENE_READING_AGE_MS = 1_200L

    /**
     * Give autofocus a little more time only when a recent offline preview
     * reading describes a valid, dark and mostly static scene. Stale or
     * malformed readings fall back to the normal timeout.
     */
    fun focusTimeoutMs(
        sceneReading: OfflineSceneReading?,
        readingAgeMs: Long
    ): Long {
        if (sceneReading == null || readingAgeMs < 0L ||
            readingAgeMs > MAX_SCENE_READING_AGE_MS
        ) return FOCUS_TIMEOUT_MS

        val luminance = sceneReading.averageLuminance
        val motion = sceneReading.motionScore
        if (!luminance.isFinite() || luminance !in 0.0..255.0 ||
            !motion.isFinite() || motion !in 0.0..1.0
        ) return FOCUS_TIMEOUT_MS

        return if (luminance < 65.0 && motion < 0.22) {
            LOW_LIGHT_FOCUS_TIMEOUT_MS
        } else {
            FOCUS_TIMEOUT_MS
        }
    }

    /** A queued AF request may begin only while its own attempt is still active. */
    fun canContinueFocusAttempt(
        attemptStillActive: Boolean,
        cameraStillActive: Boolean,
        activityActive: Boolean
    ): Boolean = attemptStillActive && cameraStillActive && activityActive

    /** A delayed shutter action is valid only while its camera, focus request and Activity remain current. */
    fun canRunScheduledCapture(
        cameraStillActive: Boolean,
        focusRequestStillCurrent: Boolean,
        activityActive: Boolean
    ): Boolean = cameraStillActive && focusRequestStillCurrent && activityActive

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

    /** A focused state is usable only while the Camera2 result stream remains fresh. */
    fun isFreshAfConverged(afState: Int?, afMode: Int?, stateAgeMs: Long): Boolean =
        afMode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE &&
            stateAgeMs in 0L..MAX_AF_STATE_AGE_MS && isAfConverged(afState)
    
    /**
     * Determine whether the latest reported lens position is close to the
     * advertised minimum focus distance (the nearest focusing limit).
     * On calibrated devices these values are diopters; on uncalibrated
     * devices they still run from far focus (zero) toward the nearest limit,
     * but are not physical distance measurements. Missing, stale, or malformed
     * metadata must never be interpreted as a close-subject warning.
     */
    fun isNearCloseFocusLimit(
        focusDistanceDiopters: Float?,
        minimumFocusDistanceDiopters: Float?,
        stateAgeMs: Long
    ): Boolean {
        if (stateAgeMs !in 0L..MAX_AF_STATE_AGE_MS) return false
        val current = focusDistanceDiopters ?: return false
        val minimum = minimumFocusDistanceDiopters ?: return false
        if (!current.isFinite() || !minimum.isFinite() ||
            current < 0f || minimum <= 0f || current > minimum * 1.10f
        ) return false
        return current / minimum >= 0.90f
    }

    /** Read-only lens-position summary for the saved flash-photo report. */
    fun lensFocusDistanceDiagnostic(
        focusDistanceDiopters: Float?,
        minimumFocusDistanceDiopters: Float?,
        stateAgeMs: Long
    ): String {
        if (stateAgeMs !in 0L..MAX_AF_STATE_AGE_MS) return "LENS FOCUS POSITION UNAVAILABLE"
        val current = focusDistanceDiopters ?: return "LENS FOCUS POSITION UNAVAILABLE"
        val minimum = minimumFocusDistanceDiopters ?: return "LENS FOCUS POSITION UNAVAILABLE"
        if (!current.isFinite() || !minimum.isFinite() ||
            current < 0f || minimum <= 0f || current > minimum * 1.10f
        ) return "LENS FOCUS POSITION UNAVAILABLE"
        return when {
            current / minimum >= 0.90f -> "LENS NEAR CLOSE-FOCUS LIMIT"
            current / minimum >= 0.75f -> "LENS APPROACHING CLOSE-FOCUS LIMIT"
            else -> "LENS POSITION NOT NEAR LIMIT"
        }
    }

    /** Describe which preview region supplied the flash-photo AF target. */
    fun focusTargetDiagnostic(
        preflightUsed: Boolean,
        targetAvailable: Boolean,
        faceAutofocus: Boolean,
        recentTapFocus: Boolean,
        faceFallbackToCenter: Boolean = false
    ): String = when {
        !preflightUsed -> "NOT USED"
        !targetAvailable -> "UNAVAILABLE"
        faceFallbackToCenter -> "FACE → CENTER"
        faceAutofocus -> "FACE"
        recentTapFocus -> "TAP"
        else -> "CENTER"
    }

    /** Stable wording for the AF result attached to a saved flash-photo report. */
    fun focusOutcomeLabel(
        attempted: Boolean,
        confirmed: Boolean,
        retried: Boolean,
        meteredAutofocusSupported: Boolean = true
    ): String = when {
        !meteredAutofocusSupported -> "AF METERING UNAVAILABLE"
        !attempted -> "AF PRECHECK NOT USED"
        confirmed && retried -> "AF CONFIRMED AFTER RETRY"
        confirmed -> "AF CONFIRMED"
        retried -> "AF UNCONFIRMED AFTER RETRY"
        else -> "AF UNCONFIRMED"
    }

    
    /**
     * Read-only Camera2 AF telemetry for the instant a flash capture is launched.
     * It is intentionally separate from the CameraX focus-future result.
     */
    fun cameraAfStateDiagnostic(
        afState: Int?,
        afMode: Int?,
        stateAgeMs: Long
    ): String {
        if (stateAgeMs !in 0L..MAX_AF_STATE_AGE_MS) return "CAMERA2 AF UNAVAILABLE"
        when (afMode) {
            CaptureRequest.CONTROL_AF_MODE_OFF -> return "CAMERA2 AF OFF · ${stateAgeMs}ms"
            CaptureRequest.CONTROL_AF_MODE_AUTO,
            CaptureRequest.CONTROL_AF_MODE_MACRO,
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE -> Unit
            else -> return "CAMERA2 AF MODE UNAVAILABLE"
        }
        if (afState == null) return "CAMERA2 AF UNAVAILABLE"
        val stateLabel = when {
            isAfConverged(afState) -> "FOCUSED"
            afState == CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN ||
                afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN -> "SEARCHING"
            afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> "NOT FOCUSED"
            afState == CaptureResult.CONTROL_AF_STATE_INACTIVE -> "INACTIVE"
            else -> "UNKNOWN"
        }
        return "CAMERA2 AF $stateLabel · ${stateAgeMs}ms"
    }

}
