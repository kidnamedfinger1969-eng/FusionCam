package com.fusioncam

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RawDngWriterBufferTest {
    @Test
    fun writesLargeBufferInChunksWithoutChangingSourcePosition() {
        val payload = ByteArray(150_000) { (it % 251).toByte() }
        val source = ByteBuffer.wrap(payload)
        source.position(17)
        source.limit(payload.size - 23)
        val originalPosition = source.position()
        val originalLimit = source.limit()
        val expected = payload.copyOfRange(originalPosition, originalLimit)
        val output = ByteArrayOutputStream()

        writeBufferInChunks(output, source, chunkSize = 4096)

        assertArrayEquals(expected, output.toByteArray())
        assertEquals(originalPosition, source.position())
        assertEquals(originalLimit, source.limit())
    }

    @Test
    fun writesSinglePartialChunkAndEmptyBuffersSafely() {
        val output = ByteArrayOutputStream()
        val source = ByteBuffer.wrap(byteArrayOf(9, 8, 7, 6, 5))
        source.position(2)

        writeBufferInChunks(output, source, chunkSize = 16)
        writeBufferInChunks(output, ByteBuffer.allocate(0), chunkSize = 16)

        assertArrayEquals(byteArrayOf(7, 6, 5), output.toByteArray())
        assertEquals(2, source.position())
    }

    @Test
    fun rejectsNonPositiveChunkSizeBeforeWriting() {
        val output = ByteArrayOutputStream()
        val source = ByteBuffer.wrap(byteArrayOf(1, 2, 3))

        assertThrows(IllegalArgumentException::class.java) {
            writeBufferInChunks(output, source, chunkSize = 0)
        }
        assertEquals(0, output.size())
        assertEquals(0, source.position())
    }
}
