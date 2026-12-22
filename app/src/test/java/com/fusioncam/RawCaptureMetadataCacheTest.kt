package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RawCaptureMetadataCacheTest {
    private fun metadata(timestamp: Long) = RawCaptureMetadata(
        sensorTimestampNs = timestamp,
        exposureTimeNs = 8_000_000L,
        sensitivityIso = 400,
        frameDurationNs = 33_333_333L,
        rollingShutterSkewNs = 1_000_000L,
        aperture = 1.8f,
        focalLengthMm = 5.4f,
        aeState = 2,
        afState = 4,
        awbState = 2
    )

    @Test
    fun matchesOnlyExactSensorTimestampAndConsumesResult() {
        val cache = RawCaptureMetadataCache()
        cache.record(metadata(100L))

        assertNull(cache.take(101L))
        assertNotNull(cache.take(100L))
        assertNull(cache.take(100L))
        assertEquals(1L, cache.stats().matchedFrames)
        assertEquals(2L, cache.stats().unmatchedFrames)
    }

    @Test
    fun handlesOutOfOrderCaptureResultArrival() {
        val cache = RawCaptureMetadataCache()
        cache.record(metadata(300L))
        cache.record(metadata(100L))
        cache.record(metadata(200L))

        assertEquals(100L, cache.take(100L)?.sensorTimestampNs)
        assertEquals(200L, cache.take(200L)?.sensorTimestampNs)
        assertEquals(300L, cache.take(300L)?.sensorTimestampNs)
    }

    @Test
    fun evictsOldestPendingResultAtCapacity() {
        val cache = RawCaptureMetadataCache(maxEntries = 2)
        cache.record(metadata(1L))
        cache.record(metadata(2L))
        cache.record(metadata(3L))

        assertNull(cache.take(1L))
        assertNotNull(cache.take(2L))
        assertNotNull(cache.take(3L))
        assertEquals(1L, cache.stats().evictedResults)
    }

    @Test
    fun clearReleasesPendingMetadataWithoutResettingDiagnostics() {
        val cache = RawCaptureMetadataCache()
        cache.record(metadata(50L))
        cache.clear()

        assertNull(cache.take(50L))
        assertEquals(0, cache.stats().pendingResults)
        assertEquals(1L, cache.stats().unmatchedFrames)
    }

    @Test
    fun recordsInvalidMetadataAndRejectsInvalidCapacity() {
        val cache = RawCaptureMetadataCache()
        cache.record(null)
        assertEquals(1L, cache.stats().invalidResults)
        assertTrue(cache.stats().pendingResults == 0)
    }

    @Test
    fun earlyImageLookupDoesNotCountAsPermanentlyUnmatched() {
        val cache = RawCaptureMetadataCache()
        assertNull(cache.takeIfAvailable(900L))
        assertEquals(0L, cache.stats().unmatchedFrames)

        cache.record(metadata(900L))
        assertEquals(900L, cache.takeIfAvailable(900L)?.sensorTimestampNs)
        assertEquals(1L, cache.stats().matchedFrames)
        assertEquals(0L, cache.stats().unmatchedFrames)
    }

    @Test
    fun sanitizesImpossibleOptionalCameraValuesBeforeStorage() {
        val raw = metadata(2_000L).copy(
            exposureTimeNs = 0L,
            sensitivityIso = -1,
            frameDurationNs = -5L,
            rollingShutterSkewNs = -1L,
            aperture = Float.NaN,
            focalLengthMm = Float.POSITIVE_INFINITY,
            dynamicBlackLevel = listOf(64f, Float.NaN),
            dynamicWhiteLevel = 0,
            colorCorrectionGains = listOf(1f, 0f, 1f, 1f),
            colorCorrectionTransform = List(9) { if (it == 4) Float.NaN else 1f }
        ).sanitizedForStorage()

        assertEquals(2_000L, raw.sensorTimestampNs)
        assertNull(raw.exposureTimeNs)
        assertNull(raw.sensitivityIso)
        assertNull(raw.frameDurationNs)
        assertNull(raw.rollingShutterSkewNs)
        assertNull(raw.aperture)
        assertNull(raw.focalLengthMm)
        assertNull(raw.dynamicBlackLevel)
        assertNull(raw.dynamicWhiteLevel)
        assertNull(raw.colorCorrectionGains)
        assertNull(raw.colorCorrectionTransform)
    }

    @Test
    fun sanitizationPreservesValidOptionalCameraValues() {
        val original = metadata(2_001L).copy(
            dynamicBlackLevel = listOf(64f, 65f, 66f, 67f),
            dynamicWhiteLevel = 4_095,
            colorCorrectionGains = listOf(1f, 1.1f, 1.1f, 1.2f),
            colorCorrectionTransform = List(9) { if (it % 4 == 0) 1f else 0f }
        )

        assertEquals(original, original.sanitizedForStorage())
    }

    @Test
    fun duplicateTimestampDoesNotReplaceOriginalCaptureMetadata() {
        val cache = RawCaptureMetadataCache()
        val original = metadata(1_000L)
        val duplicate = original.copy(sensitivityIso = 1_600)

        cache.record(original)
        cache.record(duplicate)

        assertEquals(original, cache.take(1_000L))
        assertEquals(1L, cache.stats().duplicateResults)
        assertEquals(1L, cache.stats().matchedFrames)
        assertEquals(0, cache.stats().pendingResults)
    }
}
