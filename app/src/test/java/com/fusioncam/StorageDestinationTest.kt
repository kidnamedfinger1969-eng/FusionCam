package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class StorageDestinationTest {


    @Test
    fun captureTimestampUsesMillisecondsToSeparateRapidCaptures() {
        val utc = TimeZone.getTimeZone("UTC")
        assertEquals("19700101_000000_000", formatCaptureTimestamp(0L, utc))
        assertEquals("19700101_000000_001", formatCaptureTimestamp(1L, utc))
    }

    @Test
    fun firstAvailableNameKeepsOriginalNameWhenNoCollision() {
        assertEquals(
            "FusionCam_20261222.jpg",
            nextAvailableCaptureName("FusionCam_20261222.jpg") { false }
        )
    }

    @Test
    fun collisionAddsNumberBeforeExtension() {
        val existing = setOf("photo.jpg")
        assertEquals(
            "photo (1).jpg",
            nextAvailableCaptureName("photo.jpg") { it in existing }
        )
    }

    @Test
    fun repeatedCollisionsChooseFirstFreeNumber() {
        val existing = setOf("clip.mp4", "clip (1).mp4", "clip (2).mp4")
        assertEquals(
            "clip (3).mp4",
            nextAvailableCaptureName("clip.mp4") { it in existing }
        )
    }

    @Test
    fun filenameWithoutExtensionGetsNumberAtEnd() {
        val existing = setOf("capture", "capture (1)")
        assertEquals(
            "capture (2)",
            nextAvailableCaptureName("capture") { it in existing }
        )
    }

    @Test
    fun copyVerificationRejectsEmptyTransfer() {
        assertFalse(isVerifiedCaptureCopy(0L, 0L, 0L))
    }

    @Test
    fun copyVerificationRejectsShortTransferWhenSourceLengthKnown() {
        assertFalse(isVerifiedCaptureCopy(99L, 100L, 99L))
    }

    @Test
    fun copyVerificationRejectsDestinationLengthMismatch() {
        assertFalse(isVerifiedCaptureCopy(100L, 100L, 99L))
    }


    @Test
    fun copyVerificationAcceptsProviderThatOmitsDestinationLengthAfterSuccessfulWrite() {
        // SAF providers may return zero when destination length is unsupported.
        assertTrue(isVerifiedCaptureCopy(100L, 100L, 0L))
    }

    @Test
    fun copyVerificationAcceptsExactTransfer() {
        assertTrue(isVerifiedCaptureCopy(100L, 100L, 100L))
    }

    @Test
    fun copyVerificationAllowsUnknownProviderLengths() {
        assertTrue(isVerifiedCaptureCopy(100L, -1L, -1L))
    }

    @Test
    fun availableSourceRequiresNonEmptyReadableContent() {
        assertTrue(isAvailableCaptureSource(-1L, 0x46))
        assertFalse(isAvailableCaptureSource(0L, 0x46))
        assertFalse(isAvailableCaptureSource(-1L, -1))
    }

}