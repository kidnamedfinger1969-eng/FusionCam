package com.fusioncam

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashCaptureMetadataTest {
    @Test
    fun autoFlashAeModeExplicitlyReportsThatManualStrengthIsOverridden() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH,
            flashMode = CaptureRequest.FLASH_MODE_OFF,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = 2
        )
        assertTrue(report.contains("AE ON_AUTO_FLASH"))
        assertTrue(report.contains("STATE FIRED"))
        assertTrue(report.contains("STRENGTH LEVEL 2"))
        assertTrue(report.contains("AUTO-FLASH AE OVERRIDES MANUAL STRENGTH"))
    }

    @Test
    fun alwaysFlashAeModeAlsoReportsStrengthOverride() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH,
            flashMode = CaptureRequest.FLASH_MODE_OFF,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null
        )
        assertTrue(report.contains("AE ON_ALWAYS_FLASH"))
        assertTrue(report.contains("AUTO-FLASH AE OVERRIDES MANUAL STRENGTH"))
    }

    @Test
    fun singleFlashAndTorchModesAreIdentifiedAsManualFlashControlModes() {
        val single = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = 3
        )
        assertTrue(single.contains("FLASH SINGLE"))
        assertTrue(single.contains("STRENGTH LEVEL 3"))
        assertTrue(single.contains("MANUAL FLASH CONTROL MODE"))

        val torch = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_OFF,
            flashMode = CaptureRequest.FLASH_MODE_TORCH,
            flashState = CameraMetadata.FLASH_STATE_READY,
            flashStrengthLevel = 1
        )
        assertTrue(torch.contains("FLASH TORCH"))
        assertTrue(torch.contains("MANUAL FLASH CONTROL MODE"))
    }

    @Test
    fun stillResultIncludesActualAeStateIsoAndShutterTime() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH,
            flashMode = CaptureRequest.FLASH_MODE_OFF,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null,
            aeState = CaptureResult.CONTROL_AE_STATE_CONVERGED,
            sensorSensitivity = 1600,
            sensorExposureTimeNs = 20_000_000L,
            autofocusState = CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
            lensFocusDistanceDiopters = 2.5f
        )

        assertTrue(report.contains("AE STATE CONVERGED"))
        assertTrue(report.contains("AF STATE FOCUSED LOCKED"))
        assertTrue(report.contains("FOCUS DISTANCE 2.50 D"))
        assertTrue(report.contains("ISO 1600"))
        assertTrue(report.contains("SHUTTER 1/50s"))
    }

    @Test
    fun longShutterAndFlashRequiredStateAreFormattedClearly() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null,
            aeState = CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED,
            sensorSensitivity = 800,
            sensorExposureTimeNs = 1_500_000_000L,
            autofocusState = CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED,
            lensFocusDistanceDiopters = 0.0f
        )

        assertTrue(report.contains("AE STATE FLASH REQUIRED"))
        assertTrue(report.contains("AF STATE NOT FOCUSED LOCKED"))
        assertTrue(report.contains("FOCUS DISTANCE 0.00 D"))
        assertTrue(report.contains("ISO 800"))
        assertTrue(report.contains("SHUTTER 1.50s"))
    }

    @Test
    fun absentOrInvalidExposureMetadataIsNeverGuessed() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = null,
            flashStrengthLevel = null,
            aeState = null,
            sensorSensitivity = 0,
            sensorExposureTimeNs = -1L
        )

        assertTrue(report.contains("AE STATE NOT REPORTED"))
        assertTrue(report.contains("AF STATE NOT REPORTED"))
        assertTrue(report.contains("FOCUS DISTANCE NOT REPORTED"))
        assertTrue(report.contains("ISO NOT REPORTED"))
        assertTrue(report.contains("SHUTTER NOT REPORTED"))
        assertTrue(report.contains("STATE NOT REPORTED"))
    }


    @Test
    fun stillResultReportsRequestedAndReturnedAeCompensationInEv() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null,
            aeExposureCompensationRequestIndex = -1,
            aeExposureCompensationResultIndex = -2,
            aeExposureCompensationStepEv = 1f / 3f
        )

        assertTrue(report.contains("AE COMP REQ -1 / RESULT -2 (-0.67 EV)"))
    }

    @Test
    fun missingAeCompensationResultIsReportedWithoutGuessing() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH,
            flashMode = CaptureRequest.FLASH_MODE_OFF,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null,
            aeExposureCompensationRequestIndex = -2,
            aeExposureCompensationResultIndex = null,
            aeExposureCompensationStepEv = 1f / 3f
        )

        assertTrue(report.contains("AE COMP REQ -2 / RESULT NOT REPORTED"))
    }

    @Test
    fun invalidAeCompensationStepStillReportsTheReturnedIndex() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null,
            aeExposureCompensationRequestIndex = 1,
            aeExposureCompensationResultIndex = 2,
            aeExposureCompensationStepEv = Float.NaN
        )

        assertTrue(report.contains("AE COMP REQ 1 / RESULT 2"))
        assertTrue(!report.contains("2 ("))
    }


    @Test
    fun matchingAeCompensationRequestAndResultAreExplicitlyVerified() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null,
            aeExposureCompensationRequestIndex = -2,
            aeExposureCompensationResultIndex = -2,
            aeExposureCompensationStepEv = 1f / 3f
        )

        assertTrue(report.contains("· MATCH"))
    }

    @Test
    fun differingAeCompensationRequestAndResultAreExplicitlyFlagged() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null,
            aeExposureCompensationRequestIndex = -1,
            aeExposureCompensationResultIndex = -2,
            aeExposureCompensationStepEv = 1f / 3f
        )

        assertTrue(report.contains("· MISMATCH"))
    }

    @Test
    fun missingAeCompensationRequestIsUnverifiedRatherThanMismatch() {
        val report = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = CameraMetadata.FLASH_STATE_FIRED,
            flashStrengthLevel = null,
            aeExposureCompensationRequestIndex = null,
            aeExposureCompensationResultIndex = -2,
            aeExposureCompensationStepEv = 1f / 3f
        )

        assertTrue(report.contains("· UNVERIFIED"))
    }

    @Test
    fun missingOrUnsupportedMetadataIsReportedWithoutGuessing() {
        val oldApi = FlashCaptureMetadata.format(
            apiLevel = 34,
            aeMode = null,
            flashMode = null,
            flashState = null,
            flashStrengthLevel = null
        )
        assertTrue(oldApi.contains("STRENGTH API < 35"))
        assertTrue(oldApi.contains("FLASH NOT REPORTED"))
        assertTrue(oldApi.contains("FLASH CONTROL MODE NOT CONFIRMED"))

        val missing = FlashCaptureMetadata.format(
            apiLevel = 37,
            aeMode = CaptureRequest.CONTROL_AE_MODE_ON,
            flashMode = CaptureRequest.FLASH_MODE_SINGLE,
            flashState = null,
            flashStrengthLevel = null
        )
        assertTrue(missing.contains("STATE NOT REPORTED"))
        assertTrue(missing.contains("STRENGTH NOT REPORTED"))
        assertTrue(missing.contains("MANUAL FLASH CONTROL MODE"))
    }
}

