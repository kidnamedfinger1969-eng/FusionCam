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

    @Test
    fun selectsLargestUsableRawOutputFromRearCamerasOnly() {
        val selected = CameraRawSupport.selectBestRearRawCamera(
            listOf(
                RearRawCameraCandidate(
                    cameraId = "front",
                    isRearCamera = false,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(android.util.Size(8_000, 6_000))
                ),
                RearRawCameraCandidate(
                    cameraId = "rear-without-raw-flag",
                    isRearCamera = true,
                    rawCapabilityAdvertised = false,
                    rawSizes = listOf(android.util.Size(8_000, 6_000))
                ),
                RearRawCameraCandidate(
                    cameraId = "rear-small",
                    isRearCamera = true,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(
                        android.util.Size(2_000, 1_500),
                        android.util.Size(1_000, 750)
                    )
                ),
                RearRawCameraCandidate(
                    cameraId = "rear-large",
                    isRearCamera = true,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(
                        android.util.Size(4_000, 3_000),
                        android.util.Size(2_000, 1_500)
                    )
                )
            )
        )

        assertEquals("rear-large", selected?.cameraId)
        assertEquals(
            listOf(android.util.Size(4_000, 3_000), android.util.Size(2_000, 1_500)),
            selected?.rawSizes
        )
    }

    @Test
    fun returnsNoRawSelectionWhenOnlyFrontCameraAdvertisesRaw() {
        val selected = CameraRawSupport.selectBestRearRawCamera(
            listOf(
                RearRawCameraCandidate(
                    cameraId = "front",
                    isRearCamera = false,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(android.util.Size(4_000, 3_000))
                )
            )
        )

        assertEquals(null, selected)
    }

    @Test
    fun ignoresInvalidAndDuplicateRawOutputSizes() {
        val selected = CameraRawSupport.selectBestRearRawCamera(
            listOf(
                RearRawCameraCandidate(
                    cameraId = "rear",
                    isRearCamera = true,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(
                        android.util.Size(0, 3_000),
                        android.util.Size(4_000, -1),
                        android.util.Size(2_000, 1_500),
                        android.util.Size(2_000, 1_500)
                    )
                )
            )
        )

        assertEquals("rear", selected?.cameraId)
        assertEquals(listOf(android.util.Size(2_000, 1_500)), selected?.rawSizes)
    }

}
