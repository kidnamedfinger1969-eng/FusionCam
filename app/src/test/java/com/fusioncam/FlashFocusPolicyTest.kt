package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
