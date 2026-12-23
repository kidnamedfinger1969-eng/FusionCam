package com.fusioncam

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
        assertFalse(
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
                ) == RearRawAvailability.AVAILABLE
        )
        assertTrue(
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(true, true, false, 0),
                    CameraRawProbe(true, true, false, 0)
                )
            ) == RearRawAvailability.UNSUPPORTED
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
