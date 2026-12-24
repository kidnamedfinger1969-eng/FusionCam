package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionHdrCapturePolicyTest {
    @Test
    fun allowsAutomaticHdrOnlyInRegularPhotoModeWithFlashOff() {
        assertTrue(FusionHdrCapturePolicy.canStart(proCameraActive = false, flashEnabled = false))
    }

    @Test
    fun neverAllowsAutomaticHdrToOverrideProControls() {
        assertFalse(FusionHdrCapturePolicy.canStart(proCameraActive = true, flashEnabled = false))
    }

    @Test
    fun rejectsHdrWhenFlashIsEnabled() {
        assertFalse(FusionHdrCapturePolicy.canStart(proCameraActive = false, flashEnabled = true))
    }

    @Test
    fun rejectsHdrWhenBothProModeAndFlashAreActive() {
        assertFalse(FusionHdrCapturePolicy.canStart(proCameraActive = true, flashEnabled = true))
    }
}
