package com.fusioncam

import android.hardware.camera2.CaptureRequest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraManualControlSupportTest {
    @Test
    fun manualExposureRequiresCapabilityRangesAndAllRequestKeys() {
        assertTrue(
            CameraManualControlSupport.supportsManualExposure(
                manualSensorCapability = true,
                hasIsoRange = true,
                hasExposureTimeRange = true,
                hasAeModeKey = true,
                hasIsoRequestKey = true,
                hasExposureTimeRequestKey = true
            )
        )
        assertFalse(
            CameraManualControlSupport.supportsManualExposure(
                manualSensorCapability = false,
                hasIsoRange = true,
                hasExposureTimeRange = true,
                hasAeModeKey = true,
                hasIsoRequestKey = true,
                hasExposureTimeRequestKey = true
            )
        )
        assertFalse(
            CameraManualControlSupport.supportsManualExposure(
                manualSensorCapability = true,
                hasIsoRange = true,
                hasExposureTimeRange = true,
                hasAeModeKey = true,
                hasIsoRequestKey = true,
                hasExposureTimeRequestKey = false
            )
        )
    }

    @Test
    fun manualFocusRequiresAUsableLensAndBothFocusRequestKeys() {
        assertTrue(CameraManualControlSupport.supportsManualFocus(4.5f, true, true, true))
        assertFalse(CameraManualControlSupport.supportsManualFocus(0f, true, true, true))
        assertFalse(CameraManualControlSupport.supportsManualFocus(Float.NaN, true, true, true))
        assertFalse(CameraManualControlSupport.supportsManualFocus(4.5f, false, true, true))
        assertFalse(CameraManualControlSupport.supportsManualFocus(4.5f, true, false, true))
        assertFalse(CameraManualControlSupport.supportsManualFocus(4.5f, true, true, false))
        assertFalse(CameraManualControlSupport.supportsManualFocus(null, true, true, true))
    }

    @Test
    fun whiteBalanceRequiresARequestKeyAndAtLeastOneNonAutoMode() {
        assertTrue(CameraManualControlSupport.supportsSelectableWhiteBalance(true, 1))
        assertFalse(CameraManualControlSupport.supportsSelectableWhiteBalance(false, 3))
        assertFalse(CameraManualControlSupport.supportsSelectableWhiteBalance(true, 0))
        assertFalse(CameraManualControlSupport.supportsSelectableWhiteBalance(true, -1))
    }

    @Test
    fun autoWhiteBalanceLockRequiresAvailabilityAndRequestKey() {
        assertTrue(CameraManualControlSupport.supportsWhiteBalanceLock(true, true))
        assertFalse(CameraManualControlSupport.supportsWhiteBalanceLock(false, true))
        assertFalse(CameraManualControlSupport.supportsWhiteBalanceLock(true, false))
        assertFalse(CameraManualControlSupport.supportsWhiteBalanceLock(false, false))
    }

    @Test
    fun savedWhiteBalanceIsRestoredOnlyWhenModeAndRequestKeyAreAdvertised() {
        assertEquals(
            CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            CameraManualControlSupport.supportedWhiteBalanceMode(
                CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
                setOf(CaptureRequest.CONTROL_AWB_MODE_AUTO, CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT),
                true
            )
        )
        assertEquals(
            null,
            CameraManualControlSupport.supportedWhiteBalanceMode(
                CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
                setOf(CaptureRequest.CONTROL_AWB_MODE_AUTO),
                true
            )
        )
        assertEquals(
            null,
            CameraManualControlSupport.supportedWhiteBalanceMode(
                CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
                setOf(CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT),
                false
            )
        )
    }

    @Test
    fun whiteBalancePickerDefaultsToAutoWhenAutoIsNotFirst() {
        val options = listOf("Daylight" to 5, "Auto" to 1, "Cloudy" to 6)
        assertEquals(1, CameraManualControlSupport.defaultWhiteBalanceIndex(options, 1))
    }

    @Test
    fun whiteBalancePickerFallsBackToFirstAdvertisedModeWhenAutoIsUnavailable() {
        val options = listOf("Incandescent" to 2, "Daylight" to 5)
        assertEquals(0, CameraManualControlSupport.defaultWhiteBalanceIndex(options, 1))
    }

    @Test
    fun savedWhiteBalanceModeIsRestoredWhenAdvertisedByActiveLens() {
        val options = listOf("Auto" to 1, "Daylight" to 5, "Cloudy" to 6)
        assertEquals(2, CameraManualControlSupport.whiteBalanceIndex(options, 6, 1))
    }

    @Test
    fun unsupportedSavedWhiteBalanceModeFallsBackToAuto() {
        val options = listOf("Auto" to 1, "Daylight" to 5)
        assertEquals(0, CameraManualControlSupport.whiteBalanceIndex(options, 6, 1))
    }

    @Test
    fun unsupportedSavedWhiteBalanceModeFallsBackToFirstAvailableWhenAutoMissing() {
        val options = listOf("Daylight" to 5, "Cloudy" to 6)
        assertEquals(0, CameraManualControlSupport.whiteBalanceIndex(options, 2, 1))
    }

    @Test
    fun emptyWhiteBalanceOptionsKeepSafeZeroIndexForSavedMode() {
        assertEquals(0, CameraManualControlSupport.whiteBalanceIndex(emptyList(), 6, 1))
    }

    @Test
    fun emptyWhiteBalanceOptionsUseSafeZeroIndex() {
        assertEquals(0, CameraManualControlSupport.defaultWhiteBalanceIndex(emptyList(), 1))
    }
    @Test
    fun whiteBalanceOptionsExposeOnlyAdvertisedStandardModesInStableOrder() {
        val available = setOf(
            CaptureRequest.CONTROL_AWB_MODE_SHADE,
            CaptureRequest.CONTROL_AWB_MODE_AUTO,
            CaptureRequest.CONTROL_AWB_MODE_WARM_FLUORESCENT,
            CaptureRequest.CONTROL_AWB_MODE_TWILIGHT
        )
        assertEquals(
            listOf(
                "Auto" to CaptureRequest.CONTROL_AWB_MODE_AUTO,
                "Warm fluorescent" to CaptureRequest.CONTROL_AWB_MODE_WARM_FLUORESCENT,
                "Twilight" to CaptureRequest.CONTROL_AWB_MODE_TWILIGHT,
                "Shade" to CaptureRequest.CONTROL_AWB_MODE_SHADE
            ),
            CameraManualControlSupport.whiteBalanceOptions(available)
        )
    }

    @Test
    fun whiteBalanceOptionsCanBeEmptyWhenNoStandardModeIsAdvertised() {
        assertTrue(CameraManualControlSupport.whiteBalanceOptions(emptySet()).isEmpty())
    }

}
