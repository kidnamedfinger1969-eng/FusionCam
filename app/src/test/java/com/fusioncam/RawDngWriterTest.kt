package com.fusioncam

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawDngWriterTest {
    @Test
    fun dngMetadataMustMatchThePositiveRawImageTimestamp() {
        assertTrue(hasMatchingSensorTimestamp(123_456L, 123_456L))
        assertFalse(hasMatchingSensorTimestamp(0L, 0L))
        assertFalse(hasMatchingSensorTimestamp(123_456L, null))
        assertFalse(hasMatchingSensorTimestamp(123_456L, 123_457L))
        assertFalse(hasMatchingSensorTimestamp(-1L, -1L))
    }

    @Test
    fun rawJpegAndCaptureResultMustBelongToOneSensorFrame() {
        assertTrue(hasMatchingRawPairTimestamps(90L, 90L, 90L))
        assertFalse(hasMatchingRawPairTimestamps(90L, 91L, 90L))
        assertFalse(hasMatchingRawPairTimestamps(90L, 90L, 91L))
        assertFalse(hasMatchingRawPairTimestamps(0L, 0L, 0L))
        assertFalse(hasMatchingRawPairTimestamps(90L, 90L, null))
    }

    @Test
    fun acceptsLittleEndianAndBigEndianTiffDngHeaders() {
        assertTrue(hasValidTiffDngHeader(byteArrayOf(0x49, 0x49, 0x2A, 0x00), 8L))
        assertTrue(hasValidTiffDngHeader(byteArrayOf(0x4D, 0x4D, 0x00, 0x2A), 8L))
    }

    @Test
    fun rejectsNonTiffOrTruncatedDngOutput() {
        assertFalse(hasValidTiffDngHeader(byteArrayOf(0x00, 0x00, 0x00, 0x00), 128L))
        assertFalse(hasValidTiffDngHeader(byteArrayOf(0x49, 0x49, 0x2A), 128L))
        assertFalse(hasValidTiffDngHeader(byteArrayOf(0x49, 0x49, 0x2A, 0x00), 7L))
    }

    @Test
    fun emptyCameraPayloadsAreRejected() {
        assertFalse(isNonEmptyCapturePayload(0))
        assertFalse(isNonEmptyCapturePayload(-1))
        assertTrue(isNonEmptyCapturePayload(1))
    }

    @Test
    fun jpegCopyWritesEveryByteInSmallChunksAndPreservesSourcePosition() {
        val source = ByteBuffer.wrap(byteArrayOf(10, 11, 12, 13, 14, 15, 16))
        source.position(2)
        source.limit(6)
        val output = ByteArrayOutputStream()

        writeBufferInChunks(output, source, chunkSize = 2)

        assertArrayEquals(byteArrayOf(12, 13, 14, 15), output.toByteArray())
        assertEquals(2, source.position())
        assertEquals(6, source.limit())
    }

    @Test
    fun emptyBufferProducesEmptyOutput() {
        val output = ByteArrayOutputStream()
        writeBufferInChunks(output, ByteBuffer.allocate(0), chunkSize = 4)
        assertArrayEquals(byteArrayOf(), output.toByteArray())
    }

    @Test
    fun nonPositiveChunkSizeIsRejected() {
        val output = ByteArrayOutputStream()
        try {
            writeBufferInChunks(output, ByteBuffer.wrap(byteArrayOf(1)), chunkSize = 0)
            throw AssertionError("Expected invalid chunk size to be rejected.")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
