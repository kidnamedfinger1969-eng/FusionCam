package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawDngIntegrityTest {
    @Test
    fun dngRequiresTheExactPositiveSensorTimestamp() {
        assertTrue(hasMatchingSensorTimestamp(42L, 42L))
        assertFalse(hasMatchingSensorTimestamp(42L, 43L))
        assertFalse(hasMatchingSensorTimestamp(0L, 0L))
        assertFalse(hasMatchingSensorTimestamp(-1L, -1L))
        assertFalse(hasMatchingSensorTimestamp(42L, null))
        assertFalse(hasMatchingSensorTimestamp(42L, 0L))
    }

    @Test
    fun rawJpegAndCaptureResultMustAllMatchTheSameFrame() {
        assertTrue(hasMatchingRawPairTimestamps(42L, 42L, 42L))
        assertFalse(hasMatchingRawPairTimestamps(42L, 43L, 42L))
        assertFalse(hasMatchingRawPairTimestamps(42L, 42L, 43L))
        assertFalse(hasMatchingRawPairTimestamps(43L, 42L, 42L))
    }

    @Test
    fun rawPairRejectsMissingOrNonPositiveTimestamps() {
        assertFalse(hasMatchingRawPairTimestamps(0L, 0L, 0L))
        assertFalse(hasMatchingRawPairTimestamps(-1L, -1L, -1L))
        assertFalse(hasMatchingRawPairTimestamps(42L, 42L, null))
        assertFalse(hasMatchingRawPairTimestamps(42L, 0L, 42L))
        assertFalse(hasMatchingRawPairTimestamps(42L, 42L, 0L))
    }

    @Test
    fun aNonEmptyPayloadIsNotAcceptedAsDngWithoutTiffHeader() {
        assertFalse(hasValidTiffDngHeader(byteArrayOf(0x01, 0x02, 0x03, 0x04), 1024L))
        assertFalse(hasValidTiffDngHeader(byteArrayOf(0x49, 0x49, 0x2A, 0x00), 0L))
    }

    @Test
    fun emptyPayloadIsRejectedBeforeMediaStoreItemCreation() {
        assertFalse(isNonEmptyCapturePayload(0))
        assertFalse(isNonEmptyCapturePayload(-1))
        assertTrue(isNonEmptyCapturePayload(1))
        assertTrue(isNonEmptyCapturePayload(4096))
    }
}
