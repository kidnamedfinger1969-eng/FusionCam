package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class StillCaptureExposureTest {
    @Test
    fun reportsTheActualFlashShutterIsoAndFlashStatus() {
        val exposure = StillCaptureExposure(
            iso = 400,
            exposureTimeNs = 8_000_000L,
            flashFired = true
        )

        assertEquals("1/125 s · ISO 400 · FLASH FIRED", exposure.format())
    }

    @Test
    fun reportsWhenTheFlashDidNotActuallyFire() {
        val exposure = StillCaptureExposure(
            iso = 100,
            exposureTimeNs = 20_000_000L,
            flashFired = false
        )

        assertEquals("1/50 s · ISO 100 · FLASH NOT FIRED", exposure.format())
    }

    @Test
    fun handlesMissingStillMetadataWithoutInventingValues() {
        val exposure = StillCaptureExposure(
            iso = null,
            exposureTimeNs = null,
            flashFired = null
        )

        assertEquals("FLASH STATE UNKNOWN", exposure.format())
    }

    @Test
    fun handlesLongExposureTimes() {
        val exposure = StillCaptureExposure(
            iso = 800,
            exposureTimeNs = 1_000_000_000L,
            flashFired = true
        )

        assertEquals("1.00 s · ISO 800 · FLASH FIRED", exposure.format())
    }
}
