package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraGridGeometryTest {
    @Test
    fun dividesPreviewDimensionIntoThreeEqualSections() {
        assertEquals(listOf(100f, 200f), CameraGridGeometry.positionsFor(300))
    }

    @Test
    fun returnsNoGuidesForZeroOrNegativeDimensions() {
        assertTrue(CameraGridGeometry.positionsFor(0).isEmpty())
        assertTrue(CameraGridGeometry.positionsFor(-10).isEmpty())
    }
}
