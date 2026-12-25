package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression coverage for the Camera2 capability report collected on the
 * Samsung Galaxy A54 5G (Android API 36). These are advertised-metadata
 * expectations, not a substitute for exercising the Samsung camera HAL.
 */
class GalaxyA54CapabilityProfileTest {
    @Test
    fun reportedRearCameraProfileDoesNotOfferGenuineRawDngCapture() {
        // The SM-A546E Camera2 report collected for this project showed two
        // rear logical cameras, neither advertising RAW nor RAW_SENSOR sizes.
        assertEquals(
            RearRawAvailability.UNSUPPORTED,
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(
                        isRearCamera = true,
                        querySucceeded = true,
                        rawCapabilityAdvertised = false,
                        rawOutputSizeCount = 0
                    ),
                    CameraRawProbe(
                        isRearCamera = true,
                        querySucceeded = true,
                        rawCapabilityAdvertised = false,
                        rawOutputSizeCount = 0
                    )
                )
            )
        )
    }

    @Test
    fun mainRearCameraDoesNotExposeManualExposureOrManualFocus() {
        assertFalse(
            CameraManualControlSupport.supportsManualExposure(
                manualSensorCapability = false,
                hasIsoRange = true,
                hasExposureTimeRange = true,
                hasAeModeKey = true,
                hasIsoRequestKey = false,
                hasExposureTimeRequestKey = false
            )
        )

        // Camera 0 advertises AF_MODE_OFF, but no positive minimum focus
        // distance or LENS_FOCUS_DISTANCE request key.
        assertFalse(
            CameraManualControlSupport.supportsManualFocus(
                minimumFocusDistanceDiopters = 10.0f,
                hasAfModeOff = true,
                hasAfModeRequestKey = true,
                hasFocusDistanceRequestKey = false
            )
        )
    }

    @Test
    fun mainRearCameraAdvertisesSelectableWhiteBalanceIndependently() {
        assertTrue(
            CameraManualControlSupport.supportsSelectableWhiteBalance(
                hasAwbModeRequestKey = true,
                nonAutoModeCount = 4
            )
        )
    }

    @Test
    fun secondaryRearCameraDoesNotExposeManualFocus() {
        assertFalse(
            CameraManualControlSupport.supportsManualFocus(
                minimumFocusDistanceDiopters = 0.0f,
                hasAfModeOff = true,
                hasAfModeRequestKey = true,
                hasFocusDistanceRequestKey = false
            )
        )
    }

    @Test
    fun secondaryRearCameraKeepsWhiteBalanceIndependentOfManualExposure() {
        assertFalse(
            CameraManualControlSupport.supportsManualExposure(
                manualSensorCapability = false,
                hasIsoRange = true,
                hasExposureTimeRange = true,
                hasAeModeKey = true,
                hasIsoRequestKey = false,
                hasExposureTimeRequestKey = false
            )
        )
        assertTrue(
            CameraManualControlSupport.supportsSelectableWhiteBalance(
                hasAwbModeRequestKey = true,
                nonAutoModeCount = 4
            )
        )
    }
}

/**
 * Regression coverage for the latest supplied Galaxy A54 Android 17 / API 37
 * report. Only the active rear logical camera 0 is represented here; this
 * does not assert refreshed characteristics for logical camera 2.
 */
class GalaxyA54Android17CapabilityProfileTest {
    @Test
    fun activeRearCameraDoesNotExposeManualExposureOrManualFocus() {
        assertFalse(
            CameraManualControlSupport.supportsManualExposure(
                manualSensorCapability = false,
                hasIsoRange = true,
                hasExposureTimeRange = true,
                hasAeModeKey = true,
                hasIsoRequestKey = false,
                hasExposureTimeRequestKey = false
            )
        )
        assertFalse(
            CameraManualControlSupport.supportsManualFocus(
                minimumFocusDistanceDiopters = null,
                hasAfModeOff = false,
                hasAfModeRequestKey = false,
                hasFocusDistanceRequestKey = false
            )
        )
    }

    @Test
    fun activeRearCameraKeepsAdvertisedWhiteBalanceAvailableIndependently() {
        assertTrue(
            CameraManualControlSupport.supportsSelectableWhiteBalance(
                hasAwbModeRequestKey = true,
                nonAutoModeCount = 1
            )
        )
    }

    @Test
    fun activeRearCameraDoesNotOfferRawDng() {
        assertEquals(
            RearRawAvailability.UNSUPPORTED,
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(
                        isRearCamera = true,
                        querySucceeded = true,
                        rawCapabilityAdvertised = false,
                        rawOutputSizeCount = 0
                    )
                )
            )
        )
    }
}
