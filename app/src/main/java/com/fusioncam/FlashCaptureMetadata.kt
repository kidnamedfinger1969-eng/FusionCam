package com.fusioncam

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Read-only formatter for the completed Camera2 still-capture result.
 *
 * The result tells us which AE/flash mode was actually used by the HAL, the
 * actual sensor ISO/shutter values reported for the saved frame, and whether
 * flash state/strength metadata was reported. It does not imply that the app
 * requested or controlled flash power.
 */
internal object FlashCaptureMetadata {
    fun format(
        apiLevel: Int,
        aeMode: Int?,
        flashMode: Int?,
        flashState: Int?,
        flashStrengthLevel: Int?,
        aeState: Int? = null,
        sensorSensitivity: Int? = null,
        sensorExposureTimeNs: Long? = null,
        autofocusState: Int? = null,
        lensFocusDistanceDiopters: Float? = null,
        aeExposureCompensationRequestIndex: Int? = null,
        aeExposureCompensationResultIndex: Int? = null,
        aeExposureCompensationStepEv: Float? = null
    ): String {
        val ae = when (aeMode) {
            CaptureRequest.CONTROL_AE_MODE_OFF -> "OFF"
            CaptureRequest.CONTROL_AE_MODE_ON -> "ON"
            CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH -> "ON_AUTO_FLASH"
            CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH -> "ON_ALWAYS_FLASH"
            CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE -> "ON_AUTO_FLASH_REDEYE"
            CaptureRequest.CONTROL_AE_MODE_ON_EXTERNAL_FLASH -> "ON_EXTERNAL_FLASH"
            else -> "NOT REPORTED"
        }
        val flash = when (flashMode) {
            CaptureRequest.FLASH_MODE_OFF -> "OFF"
            CaptureRequest.FLASH_MODE_SINGLE -> "SINGLE"
            CaptureRequest.FLASH_MODE_TORCH -> "TORCH"
            else -> "NOT REPORTED"
        }
        val state = when (flashState) {
            CameraMetadata.FLASH_STATE_UNAVAILABLE -> "UNAVAILABLE"
            CameraMetadata.FLASH_STATE_CHARGING -> "CHARGING"
            CameraMetadata.FLASH_STATE_READY -> "READY"
            CameraMetadata.FLASH_STATE_FIRED -> "FIRED"
            CameraMetadata.FLASH_STATE_PARTIAL -> "PARTIAL"
            else -> "NOT REPORTED"
        }
        val strength = when {
            apiLevel < 35 -> "API < 35"
            flashStrengthLevel != null -> "LEVEL $flashStrengthLevel"
            else -> "NOT REPORTED"
        }
        val aeStateLabel = when (aeState) {
            CaptureResult.CONTROL_AE_STATE_INACTIVE -> "INACTIVE"
            CaptureResult.CONTROL_AE_STATE_SEARCHING -> "SEARCHING"
            CaptureResult.CONTROL_AE_STATE_CONVERGED -> "CONVERGED"
            CaptureResult.CONTROL_AE_STATE_LOCKED -> "LOCKED"
            CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED -> "FLASH REQUIRED"
            CaptureResult.CONTROL_AE_STATE_PRECAPTURE -> "PRECAPTURE"
            else -> "NOT REPORTED"
        }
        val isoLabel = sensorSensitivity
            ?.takeIf { it > 0 }
            ?.let { "ISO $it" }
            ?: "ISO NOT REPORTED"
        val shutterLabel = "SHUTTER " + formatExposureTime(sensorExposureTimeNs)
        val autofocusLabel = when (autofocusState) {
            CaptureResult.CONTROL_AF_STATE_INACTIVE -> "INACTIVE"
            CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN -> "PASSIVE SCAN"
            CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED -> "PASSIVE FOCUSED"
            CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN -> "ACTIVE SCAN"
            CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED -> "FOCUSED LOCKED"
            CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> "NOT FOCUSED LOCKED"
            CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> "PASSIVE UNFOCUSED"
            else -> "NOT REPORTED"
        }
        val focusDistanceLabel = lensFocusDistanceDiopters
            ?.takeIf { it.isFinite() && it >= 0f }
            ?.let { String.format(Locale.US, "FOCUS DISTANCE %.2f D", it) }
            ?: "FOCUS DISTANCE NOT REPORTED"
        val exposureCompensationLabel = formatExposureCompensation(
            requestIndex = aeExposureCompensationRequestIndex,
            resultIndex = aeExposureCompensationResultIndex,
            stepEv = aeExposureCompensationStepEv
        )

        val behavior = when (aeMode) {
            CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH,
            CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH,
            CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE,
            CaptureRequest.CONTROL_AE_MODE_ON_EXTERNAL_FLASH ->
                "AUTO-FLASH AE OVERRIDES MANUAL STRENGTH"
            CaptureRequest.CONTROL_AE_MODE_ON,
            CaptureRequest.CONTROL_AE_MODE_OFF -> when (flashMode) {
                CaptureRequest.FLASH_MODE_SINGLE,
                CaptureRequest.FLASH_MODE_TORCH -> "MANUAL FLASH CONTROL MODE"
                else -> "MANUAL FLASH NOT ACTIVE"
            }
            else -> "FLASH CONTROL MODE NOT CONFIRMED"
        }

        return "CAM2 STILL · AE $ae · FLASH $flash · STATE $state · STRENGTH $strength · " +
            "AE STATE $aeStateLabel · $exposureCompensationLabel · " +
            "AF STATE $autofocusLabel · $focusDistanceLabel · " +
            "$isoLabel · $shutterLabel · $behavior"
    }

    private fun formatExposureCompensation(
        requestIndex: Int?,
        resultIndex: Int?,
        stepEv: Float?
    ): String {
        val requestLabel = requestIndex?.toString() ?: "NOT REPORTED"
        val resultIndexLabel = resultIndex?.toString() ?: "NOT REPORTED"
        val resultEv = resultIndex?.let { index ->
            stepEv
                ?.takeIf { it.isFinite() && it > 0f }
                ?.let { index * it }
                ?.takeIf { it.isFinite() }
        }
        val resultLabel = resultEv?.let {
            "$resultIndexLabel (${String.format(Locale.US, "%.2f EV", it)})"
        } ?: resultIndexLabel
        val verification = when {
            requestIndex == null || resultIndex == null -> "UNVERIFIED"
            requestIndex == resultIndex -> "MATCH"
            else -> "MISMATCH"
        }
        return "AE COMP REQ $requestLabel / RESULT $resultLabel · $verification"
    }

    private fun formatExposureTime(exposureTimeNs: Long?): String {
        val value = exposureTimeNs?.takeIf { it > 0L } ?: return "NOT REPORTED"
        return if (value >= 1_000_000_000L) {
            String.format(Locale.US, "%.2fs", value / 1_000_000_000.0)
        } else {
            val denominator = (1_000_000_000.0 / value.toDouble())
                .roundToLong()
                .coerceAtLeast(1L)
            "1/${denominator}s"
        }
    }
}
