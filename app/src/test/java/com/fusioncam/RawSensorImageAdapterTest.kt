package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class RawSensorImageAdapterTest {

    private fun metadata(timestampNs: Long) = RawCaptureMetadata(
        sensorTimestampNs = timestampNs,
        exposureTimeNs = 10_000_000L,
        sensitivityIso = 100,
        frameDurationNs = 33_000_000L,
        rollingShutterSkewNs = null,
        aperture = 1.8f,
        focalLengthMm = 4.2f,
        aeState = null,
        afState = null,
        awbState = null
    )

    @Test
    fun acceptsMetadataOnlyForExactPositiveImageTimestamp() {
        val matched = metadata(1234L)

        assertSame(matched, RawSensorImageAdapter.matchMetadata(1234L, matched))
        assertNull(RawSensorImageAdapter.matchMetadata(1235L, matched))
    }

    @Test
    fun rejectsMetadataWhenImageTimestampIsZeroOrNegative() {
        val candidate = metadata(1234L)

        assertNull(RawSensorImageAdapter.matchMetadata(0L, candidate))
        assertNull(RawSensorImageAdapter.matchMetadata(-1L, candidate))
    }

    @Test
    fun permitsMissingCaptureMetadataWithoutGuessing() {
        assertNull(RawSensorImageAdapter.matchMetadata(1234L, null))
    }

    @Test
    fun doesNotMatchMetadataFromAnotherSensorFrame() {
        val earlier = metadata(100L)
        val later = metadata(200L)

        assertNull(RawSensorImageAdapter.matchMetadata(200L, earlier))
        assertEquals(200L, RawSensorImageAdapter.matchMetadata(200L, later)?.sensorTimestampNs)
    }
    @Test
    fun acceptsPaddedRowsWithoutRequiringPaddingAfterFinalRow() {
        assertEquals(true, isValidRawPlaneLayout(
            width = 4, height = 3, rowStride = 12, pixelStride = 2,
            bufferBytes = 12 * 2 + 8
        ))
    }

    @Test
    fun rejectsBufferMissingFinalRawSample() {
        assertEquals(false, isValidRawPlaneLayout(
            width = 4, height = 3, rowStride = 12, pixelStride = 2,
            bufferBytes = 12 * 2 + 7
        ))
    }

    @Test
    fun acceptsRowsThatEndAtTheFinalPixelSampleWithoutTrailingPixelPadding() {
        // With a four-byte pixel stride, two pixels need only six bytes:
        // the second sample ends at byte six, not byte eight.
        assertEquals(true, isValidRawPlaneLayout(
            width = 2, height = 2, rowStride = 6, pixelStride = 4,
            bufferBytes = 12
        ))
    }

    @Test
    fun rejectsRowsTooShortForPixelStride() {
        assertEquals(false, isValidRawPlaneLayout(
            width = 4, height = 2, rowStride = 7, pixelStride = 2,
            bufferBytes = 32
        ))
    }

    @Test
    fun rejectsInvalidDimensionsAndPixelStrides() {
        assertEquals(false, isValidRawPlaneLayout(0, 2, 8, 2, 16))
        assertEquals(false, isValidRawPlaneLayout(2, -1, 8, 2, 16))
        assertEquals(false, isValidRawPlaneLayout(2, 2, 8, 1, 16))
    }

    @Test
    fun usesWideArithmeticForLargePlaneDimensions() {
        assertEquals(false, isValidRawPlaneLayout(
            Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, 2, Int.MAX_VALUE
        ))
    }

    @Test
    fun writesByteBufferInChunksWithoutChangingSourcePosition() {
        val bytes = ByteArray(150_000) { (it % 251).toByte() }
        val source = ByteBuffer.wrap(bytes)
        source.position(17)
        val originalPosition = source.position()
        val output = ByteArrayOutputStream()

        writeBufferInChunks(output, source, chunkSize = 4_096)

        assertArrayEquals(bytes.copyOfRange(17, bytes.size), output.toByteArray())
        assertEquals(originalPosition, source.position())
    }

    @Test
    fun rejectsNonPositiveJpegWriteChunkSize() {
        assertThrows(IllegalArgumentException::class.java) {
            writeBufferInChunks(ByteArrayOutputStream(), ByteBuffer.wrap(byteArrayOf(1)), 0)
        }
    }
}
