package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraSensorReadoutTest {
    @Test
    fun formatsAdvertisedIsoReadbackWithoutClaimingManualControl() {
        assertEquals(
            "SENSOR READOUT · ISO 400",
            CameraSensorReadout.format(iso = 400, exposureTimeNs = null)
        )
    }

    @Test
    fun formatsIsoAndShutterReadbackTogether() {
        assertEquals(
            "SENSOR READOUT · ISO 800 · 1/125 s",
            CameraSensorReadout.format(iso = 800, exposureTimeNs = 8_000_000L)
        )
    }

    @Test
    fun formatsLongExposureAsSeconds() {
        assertEquals("1.00 s", CameraSensorReadout.formatShutterSpeed(1_000_000_000L))
        assertEquals("0.50 s", CameraSensorReadout.formatShutterSpeed(500_000_000L))
    }

    @Test
    fun roundsShortExposureToReadableShutterFraction() {
        assertEquals("1/250 s", CameraSensorReadout.formatShutterSpeed(4_000_000L))
    }

    @Test
    fun appendsCaptureCadenceWithoutClaimingEncodedVideoFrameRate() {
        assertEquals(
            "SENSOR READOUT · ISO 400 · 1/125 s · FRAME CADENCE ~29.9 FPS",
            CameraSensorReadout.format(
                iso = 400,
                exposureTimeNs = 8_000_000L,
                captureCadenceFps = 29.9
            )
        )
    }

    @Test
    fun ignoresInvalidCaptureCadence() {
        assertEquals(
            "SENSOR READOUT · ISO 400",
            CameraSensorReadout.format(iso = 400, exposureTimeNs = null, captureCadenceFps = 0.0)
        )
        assertEquals(
            "SENSOR READOUT · ISO 400",
            CameraSensorReadout.format(iso = 400, exposureTimeNs = null, captureCadenceFps = Double.NaN)
        )
    }

    @Test
    fun ignoresMissingAndInvalidReadbackValues() {
        assertEquals(
            "SENSOR READOUT · NOT REPORTED",
            CameraSensorReadout.format(iso = null, exposureTimeNs = null)
        )
        assertEquals(
            "SENSOR READOUT · NOT REPORTED",
            CameraSensorReadout.format(iso = 0, exposureTimeNs = -1L)
        )
        assertNull(CameraSensorReadout.formatShutterSpeed(0L))
        assertNull(CameraSensorReadout.formatShutterSpeed(null))
    }
}
