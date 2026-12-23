package com.fusioncam

import android.hardware.camera2.CaptureRequest

/**
 * Capability-gated access to Camera2's on-device face statistics.
 *
 * No face pixels leave the camera pipeline: FusionCam receives only the
 * confidence scores produced by the camera HAL. Unsupported devices safely
 * fall back to the existing luminance-only scene analysis.
 */
internal object OfflineFaceDetectionSupport {
    private const val MIN_CONFIDENT_FACE_SCORE = 50

    fun selectMode(
        availableModes: IntArray?,
        hasRequestKey: Boolean,
        hasResultKey: Boolean
    ): Int {
        if (!hasRequestKey || !hasResultKey) {
            return CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
        }

        val modes = availableModes?.toSet().orEmpty()
        return when {
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL in modes ->
                CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE in modes ->
                CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
            else -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
        }
    }

    fun countConfidentFaces(scores: List<Int>): Int =
        scores.count { it >= MIN_CONFIDENT_FACE_SCORE }
}
