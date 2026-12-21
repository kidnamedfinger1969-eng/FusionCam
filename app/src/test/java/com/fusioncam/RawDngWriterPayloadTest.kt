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
}
