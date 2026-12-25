package com.fusioncam

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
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
