package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HighSpeedVideoSupportTest {
    @Test
    fun keepsOnlyValidAdvertisedSizesAndRanges() {
        val fhd = HighSpeedVideoSize(1920, 1080)
        val hd = HighSpeedVideoSize(1280, 720)
        val invalid = HighSpeedVideoSize(0, 720)
        val modes = HighSpeedVideoSupport.modes(
            listOf(fhd, hd, fhd, invalid),
            mapOf(
                fhd to listOf(
                    HighSpeedFpsRange(60, 120), HighSpeedFpsRange(120, 120),
                    HighSpeedFpsRange(120, 60), HighSpeedFpsRange(0, 120),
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
    fun identifies120OnlyInsideAnAdvertisedHighSpeedRange() {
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
            HighSpeedVideoSize(1280, 720), HighSpeedFpsRange(120, 120)
        )
        assertTrue(HighSpeedVideoSupport.modesForFps(listOf(mode), 0).isEmpty())
        assertTrue(HighSpeedVideoSupport.modesForFps(listOf(mode), -120).isEmpty())
    }

    @Test
    fun sortsHigherResolutionModesFirst() {
        val fhd = HighSpeedVideoMode(
            HighSpeedVideoSize(1920, 1080), HighSpeedFpsRange(120, 120)
        )
        val hd = HighSpeedVideoMode(
            HighSpeedVideoSize(1280, 720), HighSpeedFpsRange(120, 120)
        )
        assertEquals(
            listOf(fhd, hd),
            HighSpeedVideoSupport.modes(
                listOf(hd.size, fhd.size),
                mapOf(hd.size to listOf(hd.fpsRange), fhd.size to listOf(fhd.fpsRange))
            )
        )
    }
}
