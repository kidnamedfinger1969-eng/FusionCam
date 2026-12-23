package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineFaceMeteringTest {
    private val sensor = FaceSensorBounds(0, 0, 4000, 3000)

    @Test
    fun autofocusRegionsRequireRequestKeyRegionCapacityAndAfMode() {
        assertTrue(OfflineFaceMetering.supportsAutofocusRegion(true, 1, true))
        assertFalse(OfflineFaceMetering.supportsAutofocusRegion(false, 1, true))
        assertFalse(OfflineFaceMetering.supportsAutofocusRegion(true, 0, true))
        assertFalse(OfflineFaceMetering.supportsAutofocusRegion(true, 1, false))
    }

    @Test
    fun selectsTheLargestConfidentFaceAndAddsSafePadding() {
        val region = OfflineFaceMetering.selectRegion(
            faces = listOf(
                FaceObservation(300, 300, 500, 500, 99),
                FaceObservation(1500, 900, 2500, 2100, 75)
            ),
            sensor = sensor
        )

        assertEquals(FaceMeteringRegion(1280, 564, 2720, 2436), region)
    }

    @Test
    fun ignoresLowConfidenceAndInvalidFaces() {
        assertNull(
            OfflineFaceMetering.selectRegion(
                listOf(
                    FaceObservation(100, 100, 500, 500, 49),
                    FaceObservation(900, 900, 900, 1200, 100)
                ),
                sensor
            )
        )
    }

    @Test
    fun clampsMeteringRegionToSensorActiveArray() {
        val region = OfflineFaceMetering.selectRegion(
            listOf(FaceObservation(-500, -300, 700, 800, 80)),
            sensor
        )

        assertTrue(region != null)
        assertEquals(0, region!!.left)
        assertEquals(0, region.top)
        assertTrue(region.right <= sensor.right)
        assertTrue(region.bottom <= sensor.bottom)
    }

    @Test
    fun ignoresSmallFrameToFrameFaceBoxJitter() {
        val previous = FaceMeteringRegion(1000, 800, 2000, 1800)
        val jitter = FaceMeteringRegion(1080, 830, 2080, 1830)

        assertFalse(OfflineFaceMetering.isMateriallyDifferent(previous, jitter, sensor))
    }

    @Test
    fun followsMeaningfulSubjectMovement() {
        val previous = FaceMeteringRegion(1000, 800, 2000, 1800)
        val moved = FaceMeteringRegion(1400, 800, 2400, 1800)

        assertTrue(OfflineFaceMetering.isMateriallyDifferent(previous, moved, sensor))
    }

    @Test
    fun clearingOrAddingFaceTargetIsAlwaysMaterial() {
        val previous = FaceMeteringRegion(1000, 800, 2000, 1800)

        assertTrue(OfflineFaceMetering.isMateriallyDifferent(previous, null, sensor))
        assertTrue(OfflineFaceMetering.isMateriallyDifferent(null, previous, sensor))
        assertFalse(OfflineFaceMetering.isMateriallyDifferent(null, null, sensor))
    }
}
