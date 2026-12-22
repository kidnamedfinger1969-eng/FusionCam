package com.fusioncam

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
}

class CameraManualControlOptionsTest {
    @Test
    fun isoValuesKeepExactSensorLimitsAndOnlyInRangePresets() {
        val values = CameraManualControlOptions.isoValues(25, 3200)

        assertTrue(values.first() == 25)
        assertTrue(values.last() == 3200)
        assertTrue(values.all { it in 25..3200 })
        assertTrue(values.toList() == values.toList().distinct().sorted())
        assertTrue(100 in values)
        assertTrue(1600 in values)
    }

    @Test
    fun shutterValuesKeepExactSensorLimitsAndOnlyInRangePresets() {
        val values = CameraManualControlOptions.exposureTimesNs(20_419L, 142_857_142L)

        assertTrue(values.first() == 20_419L)
        assertTrue(values.last() == 142_857_142L)
        assertTrue(values.all { it in 20_419L..142_857_142L })
        assertTrue(values.toList() == values.toList().distinct().sorted())
        assertTrue(33_333_333L in values)
        assertTrue(125_000_000L in values)
    }

    @Test
    fun invalidSensorRangesAreRejected() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            CameraManualControlOptions.isoValues(0, 3200)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            CameraManualControlOptions.exposureTimesNs(0L, 1_000_000L)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            CameraManualControlOptions.isoValues(3200, 25)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            CameraManualControlOptions.exposureTimesNs(142_857_142L, 20_419L)
        }
    }
}

