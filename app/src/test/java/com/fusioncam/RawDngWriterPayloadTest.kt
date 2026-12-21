package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawDngWriterPayloadTest {
    @Test
    fun rejectsEmptyRawPayload() {
        assertFalse(isNonEmptyCapturePayload(0))
    }

    @Test
    fun rejectsNegativePayloadLength() {
        assertFalse(isNonEmptyCapturePayload(-1))
    }

    @Test
    fun acceptsNonEmptyRawOrJpegPayload() {
        assertTrue(isNonEmptyCapturePayload(1))
        assertTrue(isNonEmptyCapturePayload(4096))
    }

    @Test
    fun acceptsOnlyExactPositiveSensorTimestampMatches() {
        assertTrue(hasMatchingSensorTimestamp(123_456L, 123_456L))
        assertFalse(hasMatchingSensorTimestamp(123_456L, 123_457L))
        assertFalse(hasMatchingSensorTimestamp(0L, 0L))
        assertFalse(hasMatchingSensorTimestamp(-1L, -1L))
        assertFalse(hasMatchingSensorTimestamp(123_456L, null))
        assertFalse(hasMatchingSensorTimestamp(123_456L, 0L))
    }
}
