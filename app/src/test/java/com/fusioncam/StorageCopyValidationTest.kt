package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageCopyValidationTest {
    @Test
    fun requiresNonEmptyCompleteCaptureCopy() {
        assertTrue(isVerifiedCaptureCopy(100L, 100L, 100L))
        assertTrue(isVerifiedCaptureCopy(100L, 100L, -1L))
        assertFalse(isVerifiedCaptureCopy(0L, 0L, 0L))
        assertFalse(isVerifiedCaptureCopy(99L, 100L, 99L))
        assertFalse(isVerifiedCaptureCopy(100L, 100L, 99L))
        assertFalse(isVerifiedCaptureCopy(101L, 100L, 101L))
    }

    @Test
    fun distinguishesUnknownSourceLengthFromEmptySource() {
        assertTrue(isAvailableCaptureSource(-1L, 0))
        assertTrue(isAvailableCaptureSource(100L, 0))
        assertFalse(isAvailableCaptureSource(0L, 65))
        assertFalse(isAvailableCaptureSource(-1L, -1))
    }

    @Test
    fun addsNumberedSuffixWithoutChangingExtension() {
        val existing = setOf("photo.jpg", "photo (1).jpg", "photo (2).jpg")
        val result = nextAvailableCaptureName("photo.jpg") { it in existing }
        assertEquals("photo (3).jpg", result)
    }

    @Test
    fun preservesNamesWhenNoCollisionExists() {
        assertEquals("capture.dng", nextAvailableCaptureName("capture.dng") { false })
    }
}
