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
                    rawSizes = listOf(RawCameraOutputSize(8_000, 6_000))
                ),
                RearRawCameraCandidate(
                    cameraId = "rear-without-raw-flag",
                    isRearCamera = true,
                    rawCapabilityAdvertised = false,
                    rawSizes = listOf(RawCameraOutputSize(8_000, 6_000))
                ),
                RearRawCameraCandidate(
                    cameraId = "rear-small",
                    isRearCamera = true,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(
                        RawCameraOutputSize(2_000, 1_500),
                        RawCameraOutputSize(1_000, 750)
                    )
                ),
                RearRawCameraCandidate(
                    cameraId = "rear-large",
                    isRearCamera = true,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(
                        RawCameraOutputSize(4_000, 3_000),
                        RawCameraOutputSize(2_000, 1_500)
                    )
                )
            )
        )

        assertEquals("rear-large", selected?.cameraId)
        assertEquals(
            listOf(RawCameraOutputSize(4_000, 3_000), RawCameraOutputSize(2_000, 1_500)),
            selected?.rawSizes
        )
    }

    @Test
    fun selectsPhysicalOnlyRearRawSensorThroughItsLogicalCameraRoute() {
        val selected = CameraRawSupport.selectBestRearRawCamera(
            listOf(
                RearRawCameraCandidate(
                    cameraId = "logical-rear",
                    isRearCamera = true,
                    rawCapabilityAdvertised = false,
                    rawSizes = emptyList()
                ),
                RearRawCameraCandidate(
                    cameraId = "logical-rear",
                    isRearCamera = true,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(RawCameraOutputSize(4_032, 3_024)),
                    physicalCameraId = "physical-main"
                )
            )
        )

        assertEquals("logical-rear", selected?.cameraId)
        assertEquals("physical-main", selected?.physicalCameraId)
        assertEquals(
            listOf(RawCameraOutputSize(4_032, 3_024)),
            selected?.rawSizes
        )
    }

    @Test
    fun prefersDirectlyOpenableCameraWhenDirectAndPhysicalRoutesHaveEqualResolution() {
        val selected = CameraRawSupport.selectBestRearRawCamera(
            listOf(
                RearRawCameraCandidate(
                    cameraId = "logical-parent",
                    isRearCamera = true,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(RawCameraOutputSize(4_000, 3_000)),
                    physicalCameraId = "physical-main"
                ),
                RearRawCameraCandidate(
                    cameraId = "standalone-main",
                    isRearCamera = true,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(RawCameraOutputSize(4_000, 3_000))
                )
            )
        )

        assertEquals("standalone-main", selected?.cameraId)
        assertEquals(null, selected?.physicalCameraId)
    }

    @Test
    fun ignoresPhysicalRawRouteWhenItsParentIsNotRearFacing() {
        val selected = CameraRawSupport.selectBestRearRawCamera(
            listOf(
                RearRawCameraCandidate(
                    cameraId = "front-logical",
                    isRearCamera = false,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(RawCameraOutputSize(8_000, 6_000)),
                    physicalCameraId = "front-physical"
                )
            )
        )

        assertEquals(null, selected)
    }

    @Test
    fun returnsNoRawSelectionWhenOnlyFrontCameraAdvertisesRaw() {
        val selected = CameraRawSupport.selectBestRearRawCamera(
            listOf(
                RearRawCameraCandidate(
                    cameraId = "front",
                    isRearCamera = false,
                    rawCapabilityAdvertised = true,
                    rawSizes = listOf(RawCameraOutputSize(4_000, 3_000))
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
                        RawCameraOutputSize(0, 3_000),
                        RawCameraOutputSize(4_000, -1),
                        RawCameraOutputSize(2_000, 1_500),
                        RawCameraOutputSize(2_000, 1_500)
                    )
                )
            )
        )

        assertEquals("rear", selected?.cameraId)
        assertEquals(listOf(RawCameraOutputSize(2_000, 1_500)), selected?.rawSizes)
    }

    @Test
    fun rearPhysicalSensorCanMakeRawAvailableWhenLogicalCameraDoesNotAdvertiseIt() {
        assertEquals(
            RearRawAvailability.AVAILABLE,
            CameraRawSupport.availability(
                listOf(
                    // The logical parent has no direct RAW stream.
                    CameraRawProbe(
                        isRearCamera = true,
                        querySucceeded = true,
                        rawCapabilityAdvertised = false,
                        rawOutputSizeCount = 0
                    ),
                    // Android exposes a physical rear sensor with a genuine RAW stream.
                    CameraRawProbe(
                        isRearCamera = true,
                        querySucceeded = true,
                        rawCapabilityAdvertised = true,
                        rawOutputSizeCount = 1
                    )
                )
            )
        )
    }

    @Test
    fun failedPhysicalSensorInspectionKeepsRawAvailabilityUnknown() {
        assertEquals(
            RearRawAvailability.UNKNOWN,
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(
                        isRearCamera = true,
                        querySucceeded = true,
                        rawCapabilityAdvertised = false,
                        rawOutputSizeCount = 0
                    ),
                    CameraRawProbe(isRearCamera = null, querySucceeded = false)
                )
            )
        )
    }

    @Test
    fun unknownLensFacingKeepsRearRawAvailabilityUnconfirmed() {
        assertEquals(
            RearRawAvailability.UNKNOWN,
            CameraRawSupport.availability(
                listOf(
                    CameraRawProbe(
                        isRearCamera = true,
                        querySucceeded = true,
                        rawCapabilityAdvertised = false,
                        rawOutputSizeCount = 0
                    ),
                    CameraRawProbe(isRearCamera = null, querySucceeded = true)
                )
            )
        )
    }

}
