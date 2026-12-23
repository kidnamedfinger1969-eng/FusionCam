package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraFrameRateMonitorTest {

    @Test
    fun estimatesThirtyFramesPerSecondFromSensorTimestamps() {
        val monitor = CameraFrameRateMonitor()
        var fps: Double? = null
        repeat(7) { index ->
            fps = monitor.addTimestamp(index * 33_333_333L + 1L)
        }
        assertEquals(30.0, fps!!, 0.1)
    }

    @Test
    fun estimatesSixtyFramesPerSecondFromSensorTimestamps() {
        val monitor = CameraFrameRateMonitor()
        var fps: Double? = null
        repeat(7) { index ->
            fps = monitor.addTimestamp(index * 16_666_667L + 1L)
        }
        assertEquals(60.0, fps!!, 0.2)
    }

    @Test
    fun estimatesOneHundredTwentyFramesPerSecondFromSensorTimestamps() {
        val monitor = CameraFrameRateMonitor()
        var fps: Double? = null
        repeat(7) { index ->
            fps = monitor.addTimestamp(index * 8_333_333L + 1L)
        }
        assertEquals(120.0, fps!!, 0.1)
    }

    @Test
    fun ignoresDuplicateSensorTimestampsWithoutResettingTheWindow() {
        val monitor = CameraFrameRateMonitor(maxSamples = 10, minimumSamples = 3)
        monitor.addTimestamp(1L)
        monitor.addTimestamp(33_333_334L)
        assertNull(monitor.addTimestamp(33_333_334L))
        assertEquals(30.0, monitor.addTimestamp(66_666_667L)!!, 0.1)
    }

    @Test
    fun waitsForEnoughSamplesBeforeReporting() {
        val monitor = CameraFrameRateMonitor()
        repeat(6) { index ->
            assertNull(monitor.addTimestamp(index * 33_333_333L + 1L))
        }
    }

    @Test
    fun resetsWhenSensorTimestampMovesBackwards() {
        val monitor = CameraFrameRateMonitor()
        repeat(7) { index -> monitor.addTimestamp(index * 33_333_333L + 1L) }
        assertNull(monitor.addTimestamp(5L))
        repeat(5) { index ->
            assertNull(monitor.addTimestamp(index * 16_666_667L + 10L))
        }
    }

    @Test
    fun resetsAfterLongCaptureGap() {
        val monitor = CameraFrameRateMonitor()
        repeat(7) { index -> monitor.addTimestamp(index * 33_333_333L + 1L) }
        assertNull(monitor.addTimestamp(5_000_000_000L))
        repeat(5) { index ->
            assertNull(monitor.addTimestamp(5_000_000_000L + index * 16_666_667L + 1L))
        }
    }

    @Test
    fun ignoresMissingAndNonPositiveSensorTimestamps() {
        val monitor = CameraFrameRateMonitor()
        assertNull(monitor.addTimestamp(null))
        assertNull(monitor.addTimestamp(0L))
        assertNull(monitor.addTimestamp(-1L))
    }

    @Test
    fun keepsOnlyTheConfiguredRollingWindow() {
        val monitor = CameraFrameRateMonitor(maxSamples = 7, minimumSamples = 3)
        var fps: Double? = null
        repeat(30) { index ->
            fps = monitor.addTimestamp(index * 16_666_667L + 1L)
        }
        assertEquals(60.0, fps!!, 0.2)
    }
}
