package com.fusioncam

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
}
