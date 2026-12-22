package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawCaptureValidationTest {
    @Test
    fun acceptsOnlyNonEmptyRawPayloads() {
        assertFalse(isNonEmptyCapturePayload(0))
        assertFalse(isNonEmptyCapturePayload(-1))
        assertTrue(isNonEmptyCapturePayload(1))
        assertTrue(isNonEmptyCapturePayload(1024))
    }

    @Test
    fun requiresPositiveMatchingSensorTimestamps() {
        assertTrue(hasMatchingSensorTimestamp(42L, 42L))
        assertFalse(hasMatchingSensorTimestamp(42L, null))
        assertFalse(hasMatchingSensorTimestamp(42L, 43L))
        assertFalse(hasMatchingSensorTimestamp(0L, 0L))
        assertFalse(hasMatchingSensorTimestamp(-1L, -1L))
        assertFalse(hasMatchingSensorTimestamp(42L, 0L))
    }
}
