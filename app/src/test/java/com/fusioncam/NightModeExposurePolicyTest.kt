package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightModeExposurePolicyTest {
    @Test
    fun acceptsFramesWithMatchingIsoAndShutterExposure() {
        val result = NightModeExposurePolicy.assess(
            listOf(
                StillCaptureExposure(iso = 400, exposureTimeNs = 10_000_000L, flashFired = false),
                StillCaptureExposure(iso = 400, exposureTimeNs = 10_500_000L, flashFired = false),
                StillCaptureExposure(iso = 400, exposureTimeNs = 9_500_000L, flashFired = false)
            )
        )
        assertTrue(result.consistent)
        assertTrue(result.maximumDeviationStops!! <= NightModeExposurePolicy.MAX_EXPOSURE_DEVIATION_STOPS)
    }

    @Test
    fun rejectsAFrameWithAnExposureChangeBeyondTheAllowedTolerance() {
        val result = NightModeExposurePolicy.assess(
            listOf(
                StillCaptureExposure(iso = 400, exposureTimeNs = 10_000_000L, flashFired = false),
                StillCaptureExposure(iso = 200, exposureTimeNs = 10_000_000L, flashFired = false),
                StillCaptureExposure(iso = 400, exposureTimeNs = 10_000_000L, flashFired = false)
            )
        )
        assertFalse(result.consistent)
        assertEquals(
            "Burst exposure changed too much between frames.",
            result.reason
        )
    }

    @Test
    fun rejectsMissingOrInvalidExifExposureMetadata() {
        assertFalse(
            NightModeExposurePolicy.areConsistent(
                listOf(
                    StillCaptureExposure(400, 10_000_000L, false),
                    StillCaptureExposure(null, 10_000_000L, false),
                    StillCaptureExposure(400, 10_000_000L, false)
                )
            )
        )
        assertFalse(
            NightModeExposurePolicy.areConsistent(
                listOf(
                    StillCaptureExposure(400, 10_000_000L, false),
                    StillCaptureExposure(400, 0L, false),
                    StillCaptureExposure(400, 10_000_000L, false)
                )
            )
        )
    }

    @Test
    fun rejectsUnexpectedFrameCountsAndFlashFiring() {
        val normal = StillCaptureExposure(400, 10_000_000L, false)
        assertFalse(NightModeExposurePolicy.areConsistent(listOf(normal, normal)))
        assertFalse(
            NightModeExposurePolicy.areConsistent(
                listOf(
                    normal,
                    normal.copy(flashFired = true),
                    normal
                )
            )
        )
    }

    @Test
    fun rejectsUnknownFlashExifWhenExposureMetadataIsValid() {
        val normal = StillCaptureExposure(400, 10_000_000L, false)
        val unknownFlash = normal.copy(flashFired = null)
        val result = NightModeExposurePolicy.assess(
            listOf(normal, unknownFlash, normal)
        )
        assertFalse(result.consistent)
        assertEquals(
            "Flash state was not confirmed off for every burst frame.",
            result.reason
        )
    }
}
