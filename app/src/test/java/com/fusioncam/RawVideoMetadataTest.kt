package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RawVideoMetadataTest {
    private fun metadata(timestamp: Long, exposure: Long? = 10_000_000L) = RawCaptureMetadata(
        sensorTimestampNs = timestamp,
        exposureTimeNs = exposure,
        sensitivityIso = 400,
        frameDurationNs = 33_333_333L,
        rollingShutterSkewNs = 1_000_000L,
        aperture = 1.8f,
        focalLengthMm = 5.2f,
        aeState = null,
        afState = null,
        awbState = null
    )

    @Test
    fun cacheJoinsResultsByExactTimestampRatherThanCallbackOrder() {
        val cache = RawCaptureMetadataCache()
        cache.record(metadata(100L))
        cache.record(metadata(200L))

        assertEquals(200L, cache.take(200L)?.sensorTimestampNs)
        assertEquals(100L, cache.take(100L)?.sensorTimestampNs)
        assertNull(cache.take(300L))
        assertEquals(2L, cache.stats().matchedFrames)
        assertEquals(1L, cache.stats().unmatchedFrames)
    }

    @Test
    fun cacheKeepsFirstResultWhenAFrameTimestampIsDuplicated() {
        val cache = RawCaptureMetadataCache()
        cache.record(metadata(100L, exposure = 9_000_000L))
        cache.record(metadata(100L, exposure = 20_000_000L))

        assertEquals(9_000_000L, cache.take(100L)?.exposureTimeNs)
        assertEquals(1L, cache.stats().duplicateResults)
    }

    @Test
    fun cacheEvictsOldestResultWhenItsBoundIsReached() {
        val cache = RawCaptureMetadataCache(maxEntries = 2)
        cache.record(metadata(100L))
        cache.record(metadata(200L))
        cache.record(metadata(300L))

        assertEquals(2, cache.stats().pendingResults)
        assertEquals(1L, cache.stats().evictedResults)
        assertNull(cache.take(100L))
        assertNotNull(cache.take(200L))
        assertNotNull(cache.take(300L))
    }

    @Test
    fun invalidMetadataIsCountedAndNotCached() {
        val cache = RawCaptureMetadataCache()
        cache.record(null)
        cache.record(metadata(0L))
        cache.record(metadata(-1L))

        assertEquals(0, cache.stats().pendingResults)
        assertEquals(3L, cache.stats().invalidResults)
    }

    @Test
    fun clearDropsPendingMetadataWithoutChangingHistoricalCounters() {
        val cache = RawCaptureMetadataCache()
        cache.record(metadata(100L))
        cache.clear()

        assertEquals(0, cache.stats().pendingResults)
        assertTrue(cache.stats().matchedFrames == 0L)
        assertNull(cache.take(100L))
    }

    @Test
    fun metadataSanitizationDropsImpossibleSensorValues() {
        val clean = metadata(100L).copy(
            exposureTimeNs = 0L,
            sensitivityIso = -5,
            frameDurationNs = 0L,
            rollingShutterSkewNs = -1L,
            aperture = Float.NaN,
            focalLengthMm = Float.POSITIVE_INFINITY,
            dynamicBlackLevel = listOf(0f, -1f),
            dynamicWhiteLevel = 0,
            colorCorrectionGains = listOf(1f, 1f, Float.NaN, 1f),
            colorCorrectionTransform = List(8) { 1f }
        ).sanitizedForStorage()

        assertNull(clean.exposureTimeNs)
        assertNull(clean.sensitivityIso)
        assertNull(clean.frameDurationNs)
        assertNull(clean.rollingShutterSkewNs)
        assertNull(clean.aperture)
        assertNull(clean.focalLengthMm)
        assertNull(clean.dynamicBlackLevel)
        assertNull(clean.dynamicWhiteLevel)
        assertNull(clean.colorCorrectionGains)
        assertNull(clean.colorCorrectionTransform)
    }
}
