package com.fusioncam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CameraManualControlOptionsTest {
    @Test
    fun isoPresetsAreFilteredToAdvertisedSensorRange() {
        assertArrayEquals(
            intArrayOf(100, 125, 160, 200, 250, 320, 400),
            CameraManualControlOptions.isoValues(100, 400)
        )
    }

    @Test
    fun shutterPresetsAreFilteredToAdvertisedSensorRange() {
        assertArrayEquals(
            longArrayOf(8_000_000L, 16_666_667L, 33_333_333L),
            CameraManualControlOptions.exposureTimesNs(8_000_000L, 33_333_333L)
        )
    }

    @Test
    fun unusualIsoRangesRetainExactEndpointsAlongsideAvailablePresets() {
        assertArrayEquals(
            intArrayOf(73, 80, 100, 125, 160, 200, 250, 320, 400, 450),
            CameraManualControlOptions.isoValues(73, 450)
        )
    }

    @Test
    fun unusualShutterRangesRetainExactEndpointsAlongsideAvailablePresets() {
        assertArrayEquals(
            longArrayOf(
                700_000L, 1_000_000L, 2_000_000L, 4_000_000L,
                8_000_000L, 16_666_667L, 33_333_333L, 40_000_000L
            ),
            CameraManualControlOptions.exposureTimesNs(700_000L, 40_000_000L)
        )
    }

    @Test
    fun fixedSensorRangesProduceOneChoice() {
        assertArrayEquals(intArrayOf(320), CameraManualControlOptions.isoValues(320, 320))
        assertArrayEquals(
            longArrayOf(12_000_000L),
            CameraManualControlOptions.exposureTimesNs(12_000_000L, 12_000_000L)
        )
    }

    @Test
    fun rejectsInvalidSensorRanges() {
        assertThrows(IllegalArgumentException::class.java) {
            CameraManualControlOptions.isoValues(0, 800)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CameraManualControlOptions.isoValues(800, 400)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CameraManualControlOptions.exposureTimesNs(0L, 1_000_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CameraManualControlOptions.exposureTimesNs(1_000_000L, 500_000L)
        }
    }
}
