package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import android.hardware.camera2.CaptureResult

class FlashFocusPolicyTest {
    @Test
    fun preCaptureAutofocusRunsOnlyForRegularRearFlashPhotos() {
        assertTrue(FlashFocusPolicy.shouldRunPreCaptureFocus(true, true, true, false))
        assertFalse(FlashFocusPolicy.shouldRunPreCaptureFocus(false, true, true, false))
        assertFalse(FlashFocusPolicy.shouldRunPreCaptureFocus(true, false, true, false))
        assertFalse(FlashFocusPolicy.shouldRunPreCaptureFocus(true, true, false, false))
        assertFalse(FlashFocusPolicy.shouldRunPreCaptureFocus(true, true, true, true))
    }

    @Test
    fun successfulFlashFocusGetsASettleWindowBeforeCapture() {
        assertEquals(200L, FlashFocusPolicy.POST_FOCUS_SETTLE_MS)
    }

    @Test
    fun recentTapFocusIsUsedOnlyWithinTheRetentionWindow() {
        assertTrue(FlashFocusPolicy.shouldUseRecentTapFocus(5_000L, 1_000L))
        assertFalse(FlashFocusPolicy.shouldUseRecentTapFocus(7_000L, 1_000L))
        assertFalse(FlashFocusPolicy.shouldUseRecentTapFocus(999L, 1_000L))
        assertFalse(FlashFocusPolicy.shouldUseRecentTapFocus(5_000L, 0L))
    }
    @Test
    fun torchAssistIsLimitedToRegularRearFlashPhotosWithFlashHardware() {
        assertTrue(FlashFocusPolicy.shouldUseTorchAssist(true, true, true, false, true))
        assertFalse(FlashFocusPolicy.shouldUseTorchAssist(false, true, true, false, true))
        assertFalse(FlashFocusPolicy.shouldUseTorchAssist(true, false, true, false, true))
        assertFalse(FlashFocusPolicy.shouldUseTorchAssist(true, true, false, false, true))
        assertFalse(FlashFocusPolicy.shouldUseTorchAssist(true, true, true, true, true))
        assertFalse(FlashFocusPolicy.shouldUseTorchAssist(true, true, true, false, false))
    }

    @Test
    fun torchAssistHasWarmupAndReleaseWindows() {
        assertEquals(400L, FlashFocusPolicy.FLASH_FOCUS_ASSIST_WARMUP_MS)
        assertEquals(120L, FlashFocusPolicy.FLASH_FOCUS_ASSIST_RELEASE_MS)
    }

    @Test
    fun keepsAppliedFaceAutofocusUnlessTheUserRecentlyTappedToFocus() {
        assertTrue(FlashFocusPolicy.shouldUseAppliedFaceAf(true, true, true, false))
        assertFalse(FlashFocusPolicy.shouldUseAppliedFaceAf(true, true, true, true))
        assertFalse(FlashFocusPolicy.shouldUseAppliedFaceAf(false, true, true, false))
        assertFalse(FlashFocusPolicy.shouldUseAppliedFaceAf(true, false, true, false))
        assertFalse(FlashFocusPolicy.shouldUseAppliedFaceAf(true, true, false, false))
    }

    @Test
    fun onlyFocusedAfStatesCountAsConverged() {
        assertTrue(FlashFocusPolicy.isAfConverged(CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED))
        assertTrue(FlashFocusPolicy.isAfConverged(CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED))
        assertFalse(FlashFocusPolicy.isAfConverged(CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN))
        assertFalse(FlashFocusPolicy.isAfConverged(CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED))
        assertFalse(FlashFocusPolicy.isAfConverged(null))
    }

}
