package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraZoomRangeTest {
    @Test fun rejectsNonFiniteOrImpossibleBounds() {
        assertNull(CameraZoomRange.create(Float.NaN, 4f))
        assertNull(CameraZoomRange.create(1f, Float.POSITIVE_INFINITY))
        assertNull(CameraZoomRange.create(0f, 4f))
        assertNull(CameraZoomRange.create(3f, 2f))
    }

    @Test fun clampsFiniteValuesToAdvertisedBounds() {
        val range = CameraZoomRange.create(0.5f, 8f)!!
        assertEquals(0.5f, range.clamp(-2f)!!)
        assertEquals(8f, range.clamp(20f)!!)
        assertNull(range.clamp(Float.NaN))
        assertNull(range.clamp(Float.NEGATIVE_INFINITY))
    }

    @Test fun mapsZoomMultiplicativelyForFineLowZoomControl() {
        val range = CameraZoomRange.create(1f, 5f)!!
        assertEquals(0, range.progressFor(1f))
        assertEquals(683, range.progressFor(3f))
        assertEquals(1000, range.progressFor(5f))
        assertEquals(0, range.progressFor(Float.NaN))
        assertEquals(3f, range.valueFor(range.progressFor(3f)), 0.01f)
    }

    @Test fun roundsZoomProgressToNearestSliderStep() {
        val range = CameraZoomRange.create(1f, 4f)!!
        // 1.5x lies above the halfway point toward slider step 1 of 2.
        // Truncation would incorrectly leave the slider at step 0.
        assertEquals(1, range.progressFor(1.5f, steps = 2))
    }

    @Test fun mapsZoomMultiplicativelyForWideRangeCameras() {
        val range = CameraZoomRange.create(0.5f, 8f)!!
        assertEquals(500, range.progressFor(2f))
        assertEquals(2f, range.valueFor(500), 0.001f)
        assertEquals(0.5f, range.valueFor(-50), 0.001f)
        assertEquals(8f, range.valueFor(1500), 0.001f)
    }

    @Test fun handlesFixedZoomCamera() {
        val range = CameraZoomRange.create(1f, 1f)!!
        assertEquals(1f, range.clamp(9f)!!)
        assertEquals(0, range.progressFor(1f))
        assertEquals(1f, range.valueFor(500))
    }
    @Test fun logarithmicMappingRemainsStableAcrossExtremeFiniteBounds() {
        val range = CameraZoomRange.create(1e-30f, 1e30f)!!
        assertEquals(500, range.progressFor(1f))
        assertEquals(1f, range.valueFor(500), 0.0001f)
        assertEquals(1e-30f, range.valueFor(0), 1e-35f)
        assertEquals(1e30f, range.valueFor(1000), 1e25f)
    }

}
