package com.fusioncam

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest

/**
 * Read-only formatter for the completed Camera2 still-capture result.
 *
 * The result tells us which AE/flash mode was actually used by the HAL and
 * whether a flash-state or strength-level value was reported. It does not
 * imply that the app requested or controlled flash power.
 */
internal object FlashCaptureMetadata {
    fun format(
        apiLevel: Int,
        aeMode: Int?,
        flashMode: Int?,
        flashState: Int?,
        flashStrengthLevel: Int?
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

        return "CAM2 STILL · AE $ae · FLASH $flash · STATE $state · STRENGTH $strength · $behavior"
    }
}
