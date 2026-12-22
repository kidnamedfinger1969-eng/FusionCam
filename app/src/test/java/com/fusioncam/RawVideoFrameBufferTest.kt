package com.fusioncam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RawVideoFrameBufferTest {
    @Test
    fun evictsOldestFrameWhenFrameLimitIsReached() {
        val buffer = RawVideoFrameBuffer(maxFrames = 2, maxBytes = 32)
        assertTrue(buffer.offer(1L, byteArrayOf(1)))
        assertTrue(buffer.offer(2L, byteArrayOf(2)))
        assertTrue(buffer.offer(3L, byteArrayOf(3)))
        assertEquals(2L, buffer.poll()?.timestampNs)
        assertEquals(3L, buffer.poll()?.timestampNs)
        assertNull(buffer.poll())
        assertEquals(1L, buffer.stats().evictedFrames)
        buffer.close()
    }

    @Test
    fun rejectsOversizedFrameWithoutEvictingQueuedFrames() {
        val buffer = RawVideoFrameBuffer(maxFrames = 2, maxBytes = 4)
        assertTrue(buffer.offer(1L, byteArrayOf(1, 2)))
        assertFalse(buffer.offer(2L, byteArrayOf(1, 2, 3, 4, 5)))
        assertArrayEquals(byteArrayOf(1, 2), buffer.poll()?.data)
        assertEquals(1L, buffer.stats().rejectedFrames)
        buffer.close()
    }

    @Test
    fun preservesRawPlaneMetadataAndTransfersOwnedBytes() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 16)
        val bytes = byteArrayOf(7, 8, 9, 10, 11, 12, 13, 14)
        assertTrue(buffer.offerOwned(42L, bytes, 2, 2, 4, 2))
        val frame = buffer.poll()
        assertNotNull(frame)
        assertEquals(42L, frame?.timestampNs)
        assertEquals(2, frame?.width)
        assertEquals(2, frame?.height)
        assertEquals(4, frame?.rowStride)
        assertEquals(2, frame?.pixelStride)
        assertArrayEquals(bytes, frame?.data)
        buffer.close()
    }


    @Test
    fun offerCopiesCallerBytesSoLaterMutationCannotChangeQueuedFrame() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 16)
        val callerBytes = byteArrayOf(4, 5, 6)
        assertTrue(buffer.offer(7L, callerBytes))
        callerBytes[0] = 99
        assertArrayEquals(byteArrayOf(4, 5, 6), buffer.poll()?.data)
        buffer.close()
    }

    @Test
    fun evictsOldestFramesToRespectByteBudget() {
        val buffer = RawVideoFrameBuffer(maxFrames = 4, maxBytes = 6)
        assertTrue(buffer.offer(1L, byteArrayOf(1, 1, 1, 1)))
        assertTrue(buffer.offer(2L, byteArrayOf(2, 2, 2, 2)))
        assertEquals(1L, buffer.stats().evictedFrames)
        assertEquals(2L, buffer.poll()?.timestampNs)
        assertEquals(0L, buffer.stats().queuedBytes)
        buffer.close()
    }

    @Test
    fun closeRejectsNewFramesAndClearsQueue() {
        val buffer = RawVideoFrameBuffer(maxFrames = 2, maxBytes = 16)
        assertTrue(buffer.offer(1L, byteArrayOf(1)))
        buffer.close()
        assertFalse(buffer.offer(2L, byteArrayOf(2)))
        assertNull(buffer.poll())
        assertEquals(0, buffer.stats().queuedFrames)
    }

    @Test
    fun clearReleasesQueuedBytesAndAllowsBufferReuse() {
        val buffer = RawVideoFrameBuffer(maxFrames = 3, maxBytes = 8)
        assertTrue(buffer.offer(1L, byteArrayOf(1, 2, 3, 4)))
        assertTrue(buffer.offer(2L, byteArrayOf(5, 6)))
        assertEquals(6L, buffer.stats().queuedBytes)

        buffer.clear()

        assertEquals(0, buffer.stats().queuedFrames)
        assertEquals(0L, buffer.stats().queuedBytes)
        assertNull(buffer.poll())
        assertTrue(buffer.offer(3L, byteArrayOf(7, 8)))
        assertEquals(3L, buffer.poll()?.timestampNs)
        buffer.close()
    }

    @Test
    fun rejectsNonPositiveSensorTimestampsWithoutEvictingQueuedFrames() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 8)
        assertTrue(buffer.offer(10L, byteArrayOf(1)))
        assertFalse(buffer.offer(0L, byteArrayOf(2)))
        assertFalse(buffer.offer(-1L, byteArrayOf(3)))
        assertEquals(2L, buffer.stats().rejectedFrames)
        assertEquals(1, buffer.stats().queuedFrames)
        assertEquals(10L, buffer.poll()?.timestampNs)
        buffer.close()
    }

    @Test
    fun byteBudgetCheckDoesNotDependOnSignedAddition() {
        val buffer = RawVideoFrameBuffer(maxFrames = 2, maxBytes = Long.MAX_VALUE)
        assertTrue(buffer.offer(1L, ByteArray(8)))
        assertTrue(buffer.offer(2L, ByteArray(8)))
        assertEquals(16L, buffer.stats().queuedBytes)
        buffer.close()
    }

    @Test
    fun emptyFramesAreRejectedAndCounted() {
        val buffer = RawVideoFrameBuffer(maxFrames = 2, maxBytes = 8)
        assertFalse(buffer.offer(1L, byteArrayOf()))
        assertEquals(1L, buffer.stats().rejectedFrames)
        assertEquals(0, buffer.stats().queuedFrames)
        buffer.close()
    }

    @Test
    fun peakQueuedBytesNeverExceedsConfiguredBudget() {
        val buffer = RawVideoFrameBuffer(maxFrames = 10, maxBytes = 5)
        assertTrue(buffer.offer(1L, byteArrayOf(1, 1, 1)))
        assertTrue(buffer.offer(2L, byteArrayOf(2, 2, 2)))
        val stats = buffer.stats()
        assertTrue(stats.queuedBytes <= 5L)
        assertTrue(stats.peakQueuedBytes <= 5L)
        assertEquals(1L, stats.evictedFrames)
        buffer.close()
    }


    @Test
    fun rejectsIncompleteOrNegativeRawPlaneMetadata() {
        val buffer = RawVideoFrameBuffer(maxFrames = 3, maxBytes = 32)

        assertFalse(buffer.offerOwned(1L, byteArrayOf(1), width = 4))
        assertFalse(buffer.offerOwned(2L, byteArrayOf(2), width = 4, height = 4, rowStride = -1, pixelStride = 2))
        assertFalse(buffer.offerOwned(3L, byteArrayOf(3), width = 4, height = 4, rowStride = 8))
        assertFalse(buffer.offerOwned(4L, byteArrayOf(4), rowStride = 8, pixelStride = 2))
        assertFalse(buffer.offerOwned(5L, byteArrayOf(5), width = 4, height = 4))
        assertFalse(buffer.offerOwned(6L, byteArrayOf(6), pixelStride = 2))
        assertEquals(6L, buffer.stats().rejectedFrames)
        assertEquals(0, buffer.stats().queuedFrames)

        buffer.close()
    }

    @Test
    fun rejectsInvalidPlaneLayoutBeforeAcceptingCopiedFrame() {
        val buffer = RawVideoFrameBuffer(maxFrames = 2, maxBytes = 64)
        assertTrue(buffer.offer(1L, byteArrayOf(1, 2, 3, 4)))
        // Four 16-bit pixels require at least eight bytes per row.
        assertFalse(
            buffer.offer(
                2L,
                ByteArray(16),
                width = 4,
                height = 2,
                rowStride = 7,
                pixelStride = 2
            )
        )
        assertEquals(1, buffer.stats().queuedFrames)
        assertEquals(1L, buffer.stats().rejectedFrames)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), buffer.poll()?.data)
        buffer.close()
    }

    @Test
    fun rejectsHugeRawPlaneDimensionsWithoutOverflowingBoundsMath() {
        val buffer = RawVideoFrameBuffer(maxFrames = 2, maxBytes = 64)
        assertFalse(
            buffer.offerOwned(
                1L, ByteArray(16),
                width = 1,
                height = Int.MAX_VALUE,
                rowStride = Int.MAX_VALUE,
                pixelStride = 1
            )
        )
        assertEquals(1L, buffer.stats().rejectedFrames)
        assertEquals(0, buffer.stats().queuedFrames)
        buffer.close()
    }

    @Test
    fun rejectsRawPlanesWhoseStridesOrByteArrayCannotCoverAllPixels() {
        val buffer = RawVideoFrameBuffer(maxFrames = 4, maxBytes = 64)

        // Two 16-bit pixels need four bytes per row.
        assertFalse(buffer.offerOwned(1L, ByteArray(8), 2, 2, 3, 2))
        // The final row is truncated even though the first row is complete.
        assertFalse(buffer.offerOwned(2L, ByteArray(7), 2, 2, 4, 2))
        // Padding is allowed when the backing array covers the padded rows.
        assertTrue(buffer.offerOwned(3L, ByteArray(10), 2, 2, 6, 2))
        assertEquals(2L, buffer.stats().rejectedFrames)
        assertEquals(1, buffer.stats().queuedFrames)
        buffer.close()
    }

    @Test
    fun acceptsPlaneWithoutTrailingPixelPaddingOnFinalRow() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 32)
        // Two 16-bit samples four bytes apart. Each row needs six bytes,
        // not eight: no padding is required after the final sample.
        val bytes = ByteArray(12)
        assertTrue(buffer.offerOwned(
            timestampNs = 9L,
            ownedBytes = bytes,
            width = 2,
            height = 2,
            rowStride = 6,
            pixelStride = 4
        ))
        assertEquals(1, buffer.stats().queuedFrames)
        assertEquals(12L, buffer.stats().queuedBytes)
        buffer.close()
    }

    @Test
    fun rejectsPlaneMissingFinalSampleBytesEvenWithoutTrailingPadding() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 32)
        // The second row starts at byte 6, but its final 16-bit sample
        // would end at byte 12; byte 11 is the last available byte.
        assertFalse(buffer.offerOwned(
            timestampNs = 10L,
            ownedBytes = ByteArray(11),
            width = 2,
            height = 2,
            rowStride = 6,
            pixelStride = 4
        ))
        assertEquals(1L, buffer.stats().rejectedFrames)
        assertEquals(0, buffer.stats().queuedFrames)
        buffer.close()
    }

    @Test
    fun rejectsOneBytePixelStrideForRawSensorFrames() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 16)
        assertFalse(
            buffer.offerOwned(
                timestampNs = 11L,
                ownedBytes = ByteArray(4),
                width = 2,
                height = 2,
                rowStride = 2,
                pixelStride = 1
            )
        )
        assertEquals(1L, buffer.stats().rejectedFrames)
        assertEquals(0, buffer.stats().queuedFrames)
        buffer.close()
    }

    @Test
    fun acceptsMetadataFreeFramesForGenericBufferUsers() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 8)
        assertTrue(buffer.offer(1L, byteArrayOf(1, 2, 3)))
        assertArrayEquals(byteArrayOf(1, 2, 3), buffer.poll()?.data)
        assertEquals(0L, buffer.stats().rejectedFrames)
        buffer.close()
    }


    @Test
    fun statsTrackPolledFramesAndNonMonotonicSensorTimestamps() {
        val buffer = RawVideoFrameBuffer(maxFrames = 4, maxBytes = 16)

        assertTrue(buffer.offer(100L, byteArrayOf(1)))
        assertTrue(buffer.offer(200L, byteArrayOf(2)))
        assertTrue(buffer.offer(200L, byteArrayOf(3)))
        assertTrue(buffer.offer(150L, byteArrayOf(4)))

        assertEquals(4L, buffer.stats().acceptedFrames)
        assertEquals(2L, buffer.stats().nonMonotonicTimestampFrames)
        assertEquals(0L, buffer.stats().polledFrames)

        assertEquals(100L, buffer.poll()?.timestampNs)
        assertEquals(1L, buffer.stats().polledFrames)
        assertEquals(3, buffer.stats().queuedFrames)
        buffer.close()
    }

    @Test
    fun timestampDiagnosticsSurviveQueueClear() {
        val buffer = RawVideoFrameBuffer(maxFrames = 2, maxBytes = 8)
        assertTrue(buffer.offer(50L, byteArrayOf(1)))
        buffer.clear()
        assertTrue(buffer.offer(40L, byteArrayOf(2)))
        assertEquals(1L, buffer.stats().nonMonotonicTimestampFrames)
        buffer.close()
    }

    @Test
    fun stagedFrameRetainsMatchedCaptureMetadata() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 16)
        val metadata = RawCaptureMetadata(
            sensorTimestampNs = 77L,
            exposureTimeNs = 5_000_000L,
            sensitivityIso = 200,
            frameDurationNs = 33_333_333L,
            rollingShutterSkewNs = null,
            aperture = 1.8f,
            focalLengthMm = 5.4f,
            aeState = null,
            afState = null,
            awbState = null
        )
        assertTrue(buffer.offerOwned(77L, byteArrayOf(1, 2), 1, 1, 2, 2, metadata))
        assertEquals(metadata, buffer.poll()?.captureMetadata)
        buffer.close()
    }

    @Test
    fun lateCaptureMetadataAttachesToExactQueuedFrame() {
        val buffer = RawVideoFrameBuffer(maxFrames = 3, maxBytes = 32)
        val metadata = RawCaptureMetadata(
            sensorTimestampNs = 200L,
            exposureTimeNs = 7_000_000L,
            sensitivityIso = 320,
            frameDurationNs = 33_333_333L,
            rollingShutterSkewNs = null,
            aperture = 1.8f,
            focalLengthMm = 5.4f,
            aeState = null,
            afState = null,
            awbState = null
        )
        assertTrue(buffer.offerOwned(100L, byteArrayOf(1, 0), 1, 1, 2, 2))
        assertTrue(buffer.offerOwned(200L, byteArrayOf(2, 0), 1, 1, 2, 2))
        assertTrue(buffer.offerOwned(300L, byteArrayOf(3, 0), 1, 1, 2, 2))

        assertTrue(buffer.attachCaptureMetadata(metadata))
        assertEquals(null, buffer.poll()?.captureMetadata)
        assertEquals(metadata, buffer.poll()?.captureMetadata)
        assertEquals(null, buffer.poll()?.captureMetadata)
        assertFalse(buffer.attachCaptureMetadata(metadata))
        buffer.close()
    }

    @Test
    fun lateMetadataCannotAttachAfterFrameHasBeenPolledOrEvicted() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 8)
        assertTrue(buffer.offerOwned(10L, byteArrayOf(1, 0), 1, 1, 2, 2))
        assertEquals(10L, buffer.poll()?.timestampNs)
        val metadata = RawCaptureMetadata(
            sensorTimestampNs = 10L,
            exposureTimeNs = null,
            sensitivityIso = null,
            frameDurationNs = null,
            rollingShutterSkewNs = null,
            aperture = null,
            focalLengthMm = null,
            aeState = null,
            afState = null,
            awbState = null
        )
        assertFalse(buffer.attachCaptureMetadata(metadata))
        buffer.close()
    }

    @Test
    fun stagedFrameRetainsStaticRawSensorFormat() {
        val buffer = RawVideoFrameBuffer(maxFrames = 1, maxBytes = 16)
        val format = RawSensorFormat(
            pixelArrayWidth = 4000,
            pixelArrayHeight = 3000,
            activeArrayLeft = 0,
            activeArrayTop = 0,
            activeArrayRight = 4000,
            activeArrayBottom = 3000,
            colorFilterArrangement = 0,
            blackLevelOffsets = listOf(64, 65, 64, 65),
            whiteLevel = 4095,
            rawOutputWidth = 1000,
            rawOutputHeight = 750
        )
        assertTrue(
            buffer.offerOwned(
                88L, byteArrayOf(1, 2), 1, 1, 2, 2,
                captureMetadata = null,
                sensorFormat = format
            )
        )
        assertEquals(format, buffer.poll()?.sensorFormat)
        buffer.close()
    }

}
