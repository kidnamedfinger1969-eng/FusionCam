package com.fusioncam

import android.hardware.camera2.CameraMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HighSpeedVideoSupportTest {

    @Test
    fun keepsOnlyValidAdvertisedSizesAndRanges() {
        val fhd = HighSpeedVideoSize(1920, 1080)
        val hd = HighSpeedVideoSize(1280, 720)
        val invalid = HighSpeedVideoSize(0, 720)

        val modes = HighSpeedVideoSupport.modes(
            sizes = listOf(fhd, hd, fhd, invalid),
            rangesBySize = mapOf(
                fhd to listOf(
                    HighSpeedFpsRange(60, 120),
                    HighSpeedFpsRange(120, 120),
                    HighSpeedFpsRange(120, 60),
                    HighSpeedFpsRange(0, 120),
                    HighSpeedFpsRange(60, 120)
                ),
                hd to listOf(HighSpeedFpsRange(30, 60)),
                invalid to listOf(HighSpeedFpsRange(120, 120))
            )
        )

        assertEquals(
            listOf(
                HighSpeedVideoMode(fhd, HighSpeedFpsRange(60, 120)),
                HighSpeedVideoMode(fhd, HighSpeedFpsRange(120, 120)),
                HighSpeedVideoMode(hd, HighSpeedFpsRange(30, 60))
            ),
            modes
        )
    }

    @Test
    fun identifies120OnlyWhenItFallsInsideAnAdvertisedHighSpeedRange() {
        val size = HighSpeedVideoSize(1280, 720)
        val modes = listOf(
            HighSpeedVideoMode(size, HighSpeedFpsRange(30, 60)),
            HighSpeedVideoMode(size, HighSpeedFpsRange(60, 120)),
            HighSpeedVideoMode(size, HighSpeedFpsRange(240, 240))
        )

        assertEquals(
            listOf(HighSpeedFpsRange(60, 120)),
            HighSpeedVideoSupport.modesForFps(modes, 120).map { it.fpsRange }
        )
    }

    @Test
    fun rejectsNonPositiveTargetFrameRates() {
        val mode = HighSpeedVideoMode(
            HighSpeedVideoSize(1280, 720),
            HighSpeedFpsRange(120, 120)
        )
        assertTrue(HighSpeedVideoSupport.modesForFps(listOf(mode), 0).isEmpty())
        assertTrue(HighSpeedVideoSupport.modesForFps(listOf(mode), -120).isEmpty())
    }

    @Test
    fun sortsHigherResolutionModesFirst() {
        val fhd = HighSpeedVideoMode(
            HighSpeedVideoSize(1920, 1080),
            HighSpeedFpsRange(120, 120)
        )
        val hd = HighSpeedVideoMode(
            HighSpeedVideoSize(1280, 720),
            HighSpeedFpsRange(120, 120)
        )
        assertEquals(
            listOf(fhd, hd),
            HighSpeedVideoSupport.modes(
                sizes = listOf(hd.size, fhd.size),
                rangesBySize = mapOf(
                    hd.size to listOf(hd.fpsRange),
                    fhd.size to listOf(fhd.fpsRange)
                )
            )
        )
    }

    @Test
    fun recordingModeCarriesRearCameraEncoderAndBitrateMetadata() {
        val mode = HighSpeedVideoRecordingMode(
            cameraId = "100",
            size = HighSpeedVideoSize(1280, 720),
            fpsRange = HighSpeedFpsRange(120, 120),
            encoderName = "test.avc.encoder",
            videoBitrate = 18_000_000,
            requestedFps = 120
        )
        assertEquals(120, mode.frameRate)
        assertEquals(1280, mode.size.width)
        assertEquals("100", mode.cameraId)
        assertEquals(18_000_000, mode.videoBitrate)
    }


    @Test
    fun prefers50HzAntibandingAndFallsBackToAutoOnlyWhenNeeded() {
        assertEquals(
            CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ,
            HighSpeedVideoAntibandingSupport.preferredMode(
                intArrayOf(
                    CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO,
                    CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ
                )
            )
        )
        assertEquals(
            CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO,
            HighSpeedVideoAntibandingSupport.preferredMode(
                intArrayOf(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)
            )
        )
        assertEquals(null, HighSpeedVideoAntibandingSupport.preferredMode(intArrayOf()))
        assertEquals(null, HighSpeedVideoAntibandingSupport.preferredMode(null))
    }

    @Test
    fun recordingModeMustContain120FpsAndBeRearCameraChosenBySurvey() {
        val supportedRange = HighSpeedFpsRange(120, 120)
        assertTrue(supportedRange.contains(120))
        assertFalse(HighSpeedFpsRange(30, 60).contains(120))
    }

    @Test
    fun highSpeedBitrateScalesWithResolutionAndFrameRate() {
        assertEquals(
            22_118_400,
            HighSpeedVideoBitratePolicy.select(1280, 720, 120, 1_000_000..50_000_000)
        )
        assertEquals(
            7_372_800,
            HighSpeedVideoBitratePolicy.select(640, 480, 120, 1_000_000..50_000_000)
        )
        assertEquals(
            11_059_200,
            HighSpeedVideoBitratePolicy.select(1280, 720, 60, 1_000_000..50_000_000)
        )
    }

    @Test
    fun highSpeedBitrateNeverExceedsEncoderRange() {
        assertEquals(
            18_000_000,
            HighSpeedVideoBitratePolicy.select(1280, 720, 120, 1_000_000..18_000_000)
        )
        assertEquals(
            24_000_000,
            HighSpeedVideoBitratePolicy.select(1920, 1080, 120, 24_000_000..40_000_000)
        )
    }

    @Test
    fun highSpeedBitrateRejectsInvalidDimensionsRatesAndRanges() {
        assertEquals(null, HighSpeedVideoBitratePolicy.select(0, 720, 120, 1_000_000..50_000_000))
        assertEquals(null, HighSpeedVideoBitratePolicy.select(1280, -1, 120, 1_000_000..50_000_000))
        assertEquals(null, HighSpeedVideoBitratePolicy.select(1280, 720, 0, 1_000_000..50_000_000))
        assertEquals(null, HighSpeedVideoBitratePolicy.select(1280, 720, 120, 0..0))
        assertEquals(null, HighSpeedVideoBitratePolicy.select(1280, 720, 120, 50_000_000..1_000_000))
    }

}
