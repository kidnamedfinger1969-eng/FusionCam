package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class StorageDestinationFilenameTest {
    @Test
    fun keepsRequestedNameWhenItDoesNotExist() {
        val result = nextAvailableCaptureName("IMG_20261222.jpg") { false }

        assertEquals("IMG_20261222.jpg", result)
    }

    @Test
    fun addsNumberBeforeExtensionWhenNameAlreadyExists() {
        val existing = setOf("IMG_20261222.jpg")

        val result = nextAvailableCaptureName("IMG_20261222.jpg") {
            it in existing
        }

        assertEquals("IMG_20261222 (1).jpg", result)
    }

    @Test
    fun advancesPastSeveralCollisionsWithoutChangingExtension() {
        val existing = setOf(
            "capture.dng",
            "capture (1).dng",
            "capture (2).dng"
        )

        val result = nextAvailableCaptureName("capture.dng") {
            it in existing
        }

        assertEquals("capture (3).dng", result)
    }

    @Test
    fun supportsNamesWithoutExtensions() {
        val result = nextAvailableCaptureName("capture") {
            it == "capture" || it == "capture (1)"
        }

        assertEquals("capture (2)", result)
    }

    @Test
    fun doesNotTreatLeadingDotAsAnExtension() {
        val result = nextAvailableCaptureName(".nomedia") {
            it == ".nomedia"
        }

        assertEquals(".nomedia (1)", result)
    }
}
