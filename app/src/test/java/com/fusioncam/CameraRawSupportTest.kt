package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraRawSupportTest {
    @Test
    fun usableRawRequiresRearCameraRawCapabilityAndAtLeastOneOutputSize() {
        assertTrue(CameraRawSupport.hasUsableRearRaw(true, true, 1))
        assertFalse(CameraRawSupport.hasUsableRearRaw(false, true, 1))
        assertFalse(CameraRawSupport.hasUsableRearRaw(true, false, 1))
        assertFalse(CameraRawSupport.hasUsableRearRaw(true, true, 0))
    }

    @Test
    fun reportsUnsupportedOnlyWhenAllCameraQueriesSucceedAndNoRearRawPathExists() {
        assertEquals(
            RearRawAvailability.UNSUPPORTED,
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(false, true),
                    CameraRawProbe(true, true, rawCapabilityAdvertised = false)
                )
            )
        )
    }

    @Test
    fun reportsUnknownWhenCameraEnumerationIsEmpty() {
        assertEquals(RearRawAvailability.UNKNOWN, CameraRawSupport.availability(emptyList()))
    }

    @Test
    fun reportsUnknownWhenAnyCameraQueryFailsAndNoUsableRawCameraWasFound() {
        assertEquals(
            RearRawAvailability.UNKNOWN,
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(true, true, rawCapabilityAdvertised = false),
                    CameraRawProbe(null, false)
                )
            )
        )
    }

    @Test
    fun reportsAvailableWhenAnyRearCameraHasAUsableRawPath() {
        assertEquals(
            RearRawAvailability.AVAILABLE,
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(false, true),
                    CameraRawProbe(true, true, rawCapabilityAdvertised = true, rawOutputSizeCount = 3)
                )
            )
        )
    }

    @Test
    fun ignoresRawOutputSizesWhenCameraDoesNotAdvertiseRawCapability() {
        assertEquals(
            RearRawAvailability.UNSUPPORTED,
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(true, true, rawCapabilityAdvertised = false, rawOutputSizeCount = 5)
                )
            )
        )
    }
}
