package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RawVideoTimestampClockTest {
    @Test
    fun mapsSensorClockToZeroBasedMicroseconds() {
        val clock = RawVideoTimestampClock()
        assertEquals(0L, clock.toPresentationTimeUs(1_000_000_000L))
        assertEquals(33_333L, clock.toPresentationTimeUs(1_033_333_333L))
        assertEquals(66_666L, clock.toPresentationTimeUs(1_066_666_666L))
    }

    @Test
    fun preservesGapsInsteadOfInventingConstantFrameRate() {
        val clock = RawVideoTimestampClock()
        assertEquals(0L, clock.toPresentationTimeUs(2_000_000_000L))
        assertEquals(100_000L, clock.toPresentationTimeUs(2_100_000_000L))
    }

    @Test
    fun rejectsInvalidDuplicateAndRegressingTimestamps() {
        val clock = RawVideoTimestampClock()
        assertNull(clock.toPresentationTimeUs(0L))
        assertEquals(0L, clock.toPresentationTimeUs(3_000_000_000L))
        assertNull(clock.toPresentationTimeUs(3_000_000_000L))
        assertNull(clock.toPresentationTimeUs(2_999_000_000L))
        assertEquals(33_333L, clock.toPresentationTimeUs(3_033_333_333L))
    }

    @Test
    fun resetStartsANewTimeline() {
        val clock = RawVideoTimestampClock()
        assertEquals(0L, clock.toPresentationTimeUs(4_000_000_000L))
        assertEquals(10_000L, clock.toPresentationTimeUs(4_010_000_000L))
        clock.reset()
        assertEquals(0L, clock.toPresentationTimeUs(8_000_000_000L))
        assertEquals(0L, clock.lastPresentationTimeUs())
    }

    @Test
    fun rejectsDistinctNanosecondFramesThatCollapseToSameMicrosecond() {
        val clock = RawVideoTimestampClock()
        assertEquals(0L, clock.toPresentationTimeUs(9_000_000_000L))
        assertNull(clock.toPresentationTimeUs(9_000_000_500L))
    }
    @Test
    fun recoversAfterTimestampRoundsToAnAlreadyUsedMicrosecond() {
        val clock = RawVideoTimestampClock()
        assertEquals(0L, clock.toPresentationTimeUs(10_000L))
        assertNull(clock.toPresentationTimeUs(10_500L))
        // The rejected sub-microsecond frame must not move the accepted
        // sensor-clock baseline; the next representable PTS remains usable.
        assertEquals(1L, clock.toPresentationTimeUs(11_500L))
        assertEquals(1L, clock.lastPresentationTimeUs())
    }

    @Test
    fun handlesLargePositiveSensorTimestampsWithoutOverflow() {
        val clock = RawVideoTimestampClock()
        val first = Long.MAX_VALUE - 1_000_000L
        assertEquals(0L, clock.toPresentationTimeUs(first))
        assertEquals(1_000L, clock.toPresentationTimeUs(Long.MAX_VALUE))
    }

}
