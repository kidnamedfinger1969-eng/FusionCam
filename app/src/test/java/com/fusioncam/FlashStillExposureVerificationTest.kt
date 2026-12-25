package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class FlashStillExposureVerificationTest {
    @Test
    fun matchingCamera2AndExifValuesAreReportedAsMatch() {
        assertEquals(
            "CAM2/EXIF EXPOSURE MATCH · ISO Δ0% · SHUTTER Δ0%",
            FlashStillExposureVerification.format(
                camera2Iso = 200,
                camera2ExposureTimeNs = 8_000_000L,
                savedExposure = StillCaptureExposure(200, 8_000_000L, true)
            )
        )
    }

    @Test
    fun smallExifRoundingDifferencesStayWithinTolerance() {
        assertEquals(
            "CAM2/EXIF EXPOSURE MATCH · ISO Δ13% · SHUTTER Δ13%",
            FlashStillExposureVerification.format(
                camera2Iso = 100,
                camera2ExposureTimeNs = 8_000_000L,
                savedExposure = StillCaptureExposure(115, 9_200_000L, true)
            )
        )
    }

    @Test
    fun materialIsoOrShutterDifferencesAreReportedAsMismatch() {
        val saved = StillCaptureExposure(100, 10_000_000L, true)
        assertEquals(
            "CAM2/EXIF EXPOSURE MISMATCH · ISO Δ33% · SHUTTER Δ0%",
            FlashStillExposureVerification.format(150, 10_000_000L, saved)
        )
        assertEquals(
            "CAM2/EXIF EXPOSURE MISMATCH · ISO Δ0% · SHUTTER Δ50%",
            FlashStillExposureVerification.format(100, 20_000_000L, saved)
        )
    }

    @Test
    fun absentOrInvalidSensorMetadataIsReportedAsUnverified() {
        val valid = StillCaptureExposure(100, 10_000_000L, true)
        assertEquals(
            "CAM2/EXIF EXPOSURE UNVERIFIED · SAVED EXIF NOT REPORTED",
            FlashStillExposureVerification.format(100, 10_000_000L, null)
        )
        assertEquals(
            "CAM2/EXIF EXPOSURE UNVERIFIED · CAMERA2 ISO NOT REPORTED",
            FlashStillExposureVerification.format(null, 10_000_000L, valid)
        )
        assertEquals(
            "CAM2/EXIF EXPOSURE UNVERIFIED · CAMERA2 SHUTTER NOT REPORTED",
            FlashStillExposureVerification.format(100, 0L, valid)
        )
        assertEquals(
            "CAM2/EXIF EXPOSURE UNVERIFIED · EXIF ISO NOT REPORTED",
            FlashStillExposureVerification.format(
                100, 10_000_000L, valid.copy(iso = null)
            )
        )
        assertEquals(
            "CAM2/EXIF EXPOSURE UNVERIFIED · EXIF SHUTTER NOT REPORTED",
            FlashStillExposureVerification.format(
                100, 10_000_000L, valid.copy(exposureTimeNs = null)
            )
        )
    }

    @Test
    fun waitsOnlyForTheCurrentlyActiveUncompletedFlashCapture() {
        assertEquals(
            true,
            FlashStillMetadataAwaitPolicy.shouldAwait(
                captureId = 7L,
                activeCaptureId = 7L,
                completedCaptureId = 0L
            )
        )
    }

    @Test
    fun skipsWaitWhenTheMatchingResultHasAlreadyArrived() {
        assertEquals(
            false,
            FlashStillMetadataAwaitPolicy.shouldAwait(
                captureId = 7L,
                activeCaptureId = 7L,
                completedCaptureId = 7L
            )
        )
    }

    @Test
    fun refusesToWaitForCancelledOrSupersededCaptures() {
        assertEquals(
            false,
            FlashStillMetadataAwaitPolicy.shouldAwait(
                captureId = 7L,
                activeCaptureId = 8L,
                completedCaptureId = 0L
            )
        )
        assertEquals(
            false,
            FlashStillMetadataAwaitPolicy.shouldAwait(
                captureId = 0L,
                activeCaptureId = 0L,
                completedCaptureId = 0L
            )
        )
    }

    @Test
    fun cameraResultWaitRemainsStrictlyBounded() {
        assertEquals(500L, FlashStillMetadataAwaitPolicy.RESULT_TIMEOUT_MS)
    }
}
