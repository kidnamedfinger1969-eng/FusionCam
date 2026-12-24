package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOutputResolutionInspectorTest {
    @Test
    fun acceptsExactUhdDimensions() {
        assertTrue(VideoOutputResolutionInspector.matches(VideoDimensions(3840, 2160), VideoDimensions(3840, 2160)))
    }

    @Test
    fun acceptsRotatedUhdDimensions() {
        assertTrue(VideoOutputResolutionInspector.matches(VideoDimensions(3840, 2160), VideoDimensions(2160, 3840)))
    }

    @Test
    fun rejectsHdOutputWhenUhdWasRequested() {
        assertFalse(VideoOutputResolutionInspector.matches(VideoDimensions(3840, 2160), VideoDimensions(1280, 720)))
    }

    @Test
    fun rejectsInvalidDimensions() {
        assertFalse(VideoOutputResolutionInspector.matches(VideoDimensions(0, 2160), VideoDimensions(0, 2160)))
    }

    @Test
    fun reportsActualHighSpeedDimensionsInsteadOfAssumingRequestedSize() {
        assertEquals(
            "1920×1080",
            VideoOutputResolutionInspector.describeActualResolution(
                VideoDimensions(1920, 1080), VideoDimensions(1920, 1080)
            )
        )
        assertEquals(
            "1080×1920",
            VideoOutputResolutionInspector.describeActualResolution(
                VideoDimensions(1920, 1080), VideoDimensions(1080, 1920)
            )
        )
    }

    @Test
    fun exposesHighSpeedResolutionMismatchAndNeverClaimsUnknownDimensions() {
        assertEquals(
            "1280×720 (requested 1920×1080)",
            VideoOutputResolutionInspector.describeActualResolution(
                VideoDimensions(1920, 1080), VideoDimensions(1280, 720)
            )
        )
        assertEquals(
            "RESOLUTION UNVERIFIED",
            VideoOutputResolutionInspector.describeActualResolution(
                VideoDimensions(1920, 1080), null
            )
        )
    }

}
