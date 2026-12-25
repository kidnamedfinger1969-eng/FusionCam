package com.fusioncam

/** Bounded wait policy for correlating the saved still with its Camera2 result. */
internal object FlashStillMetadataAwaitPolicy {
    const val RESULT_TIMEOUT_MS = 500L

    fun shouldAwait(
        captureId: Long,
        activeCaptureId: Long,
        completedCaptureId: Long
    ): Boolean = captureId > 0L &&
        activeCaptureId == captureId &&
        completedCaptureId != captureId
}

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Cross-checks the Camera2 still-result sensor values against the saved JPEG's
 * EXIF values. EXIF may round the reported values, so small relative differences
 * are accepted. This is diagnostic only and never changes capture settings.
 */
internal object FlashStillExposureVerification {
    const val MAX_RELATIVE_DIFFERENCE = 0.15

    fun format(
        camera2Iso: Int?,
        camera2ExposureTimeNs: Long?,
        savedExposure: StillCaptureExposure?
    ): String {
        val saved = savedExposure ?: return "CAM2/EXIF EXPOSURE UNVERIFIED · SAVED EXIF NOT REPORTED"
        val cameraIso = camera2Iso?.takeIf { it > 0 }
            ?: return "CAM2/EXIF EXPOSURE UNVERIFIED · CAMERA2 ISO NOT REPORTED"
        val cameraTime = camera2ExposureTimeNs?.takeIf { it > 0L }
            ?: return "CAM2/EXIF EXPOSURE UNVERIFIED · CAMERA2 SHUTTER NOT REPORTED"
        val exifIso = saved.iso?.takeIf { it > 0 }
            ?: return "CAM2/EXIF EXPOSURE UNVERIFIED · EXIF ISO NOT REPORTED"
        val exifTime = saved.exposureTimeNs?.takeIf { it > 0L }
            ?: return "CAM2/EXIF EXPOSURE UNVERIFIED · EXIF SHUTTER NOT REPORTED"

        val isoDifference = relativeDifference(cameraIso.toLong(), exifIso.toLong())
        val shutterDifference = relativeDifference(cameraTime, exifTime)
        val status = if (
            isoDifference <= MAX_RELATIVE_DIFFERENCE &&
            shutterDifference <= MAX_RELATIVE_DIFFERENCE
        ) "MATCH" else "MISMATCH"

        return String.format(
            Locale.US,
            "CAM2/EXIF EXPOSURE $status · ISO Δ%.0f%% · SHUTTER Δ%.0f%%",
            isoDifference * 100.0,
            shutterDifference * 100.0
        )
    }

    private fun relativeDifference(first: Long, second: Long): Double {
        val larger = max(first, second).toDouble()
        if (larger <= 0.0) return Double.POSITIVE_INFINITY
        return abs(first.toDouble() - second.toDouble()) / larger
    }
}
