package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashFocusAssistPolicyTest {
    private val darkStatic = OfflineSceneReading(
        averageLuminance = 42.0,
        shadowFraction = 0.82,
        highlightFraction = 0.0,
        motionScore = 0.08,
        recommendedExposureEv = 0.8f,
        sceneKind = OfflineSceneKind.LOW_LIGHT
    )

    private fun eligible(
        flashEnabled: Boolean = true,
        rearCamera: Boolean = true,
        photoMode: Boolean = true,
        proCameraActive: Boolean = false,
        flashUnitAvailable: Boolean = true,
        meteredAutofocusSupported: Boolean = true,
        sceneReading: OfflineSceneReading? = darkStatic,
        readingAgeMs: Long = 500L
    ) = FlashFocusAssistPolicy.shouldUseTemporaryAssist(
        flashEnabled = flashEnabled,
        rearCamera = rearCamera,
        photoMode = photoMode,
        proCameraActive = proCameraActive,
        flashUnitAvailable = flashUnitAvailable,
        meteredAutofocusSupported = meteredAutofocusSupported,
        sceneReading = sceneReading,
        readingAgeMs = readingAgeMs
    )

    @Test
    fun permitsOnlyFreshDarkStaticRearFlashPhotoWithUsableAutofocus() {
        assertTrue(eligible())
        assertFalse(eligible(flashEnabled = false))
        assertFalse(eligible(rearCamera = false))
        assertFalse(eligible(photoMode = false))
        assertFalse(eligible(proCameraActive = true))
        assertFalse(eligible(flashUnitAvailable = false))
        assertFalse(eligible(meteredAutofocusSupported = false))
    }

    @Test
    fun refusesMissingStaleFutureDatedOrMalformedSceneReadings() {
        assertFalse(eligible(sceneReading = null))
        assertFalse(eligible(readingAgeMs = -1L))
        assertFalse(eligible(readingAgeMs = FlashFocusAssistPolicy.MAX_SCENE_READING_AGE_MS + 1L))
        assertTrue(eligible(readingAgeMs = FlashFocusAssistPolicy.MAX_SCENE_READING_AGE_MS))

        val invalidLuminance = darkStatic.copy(averageLuminance = Double.NaN)
        val invalidMotion = darkStatic.copy(motionScore = Double.POSITIVE_INFINITY)
        assertFalse(eligible(sceneReading = invalidLuminance))
        assertFalse(eligible(sceneReading = invalidMotion))
    }

    @Test
    fun brightOrMovingScenesNeverEnableTheTorchAssist() {
        assertFalse(eligible(sceneReading = darkStatic.copy(averageLuminance = 65.0)))
        assertFalse(eligible(sceneReading = darkStatic.copy(averageLuminance = 180.0)))
        assertFalse(eligible(sceneReading = darkStatic.copy(motionScore = 0.22)))
        assertFalse(eligible(sceneReading = darkStatic.copy(motionScore = 0.75)))
    }

    @Test
    fun flashCaptureRequiresConfirmedTorchOffAndRejectsFailureOrTimeout() {
        assertTrue(
            FlashFocusAssistPolicy.shouldContinueWithFlashCapture(
                torchOffRequestSucceeded = true,
                timedOut = false
            )
        )
        assertFalse(
            FlashFocusAssistPolicy.shouldContinueWithFlashCapture(
                torchOffRequestSucceeded = false,
                timedOut = false
            )
        )
        assertFalse(
            FlashFocusAssistPolicy.shouldContinueWithFlashCapture(
                torchOffRequestSucceeded = true,
                timedOut = true
            )
        )
        assertFalse(
            FlashFocusAssistPolicy.shouldContinueWithFlashCapture(
                torchOffRequestSucceeded = false,
                timedOut = true
            )
        )
    }

    @Test
    fun retriesTorchOffAfterSessionRebindOnlyWhenPriorStateIsUnconfirmed() {
        assertTrue(
            FlashFocusAssistPolicy.shouldRequestTorchOff(
                assistCameraAvailable = false, torchOffConfirmed = false
            )
        )
        assertFalse(
            FlashFocusAssistPolicy.shouldRequestTorchOff(
                assistCameraAvailable = false, torchOffConfirmed = true
            )
        )
        assertTrue(
            FlashFocusAssistPolicy.shouldRequestTorchOff(
                assistCameraAvailable = true, torchOffConfirmed = false
            )
        )
        assertTrue(
            FlashFocusAssistPolicy.shouldRequestTorchOff(
                assistCameraAvailable = true, torchOffConfirmed = true
            )
        )
    }
    @Test
    fun lateTorchEnableInvalidatesOffConfirmationOnlyForTheActiveCamera() {
        assertTrue(
            FlashFocusAssistPolicy.shouldReassertTorchOffAfterLateEnable(
                enableSucceeded = true, cameraStillActive = true
            )
        )
        assertFalse(
            FlashFocusAssistPolicy.shouldReassertTorchOffAfterLateEnable(
                enableSucceeded = false, cameraStillActive = true
            )
        )
        assertFalse(
            FlashFocusAssistPolicy.shouldReassertTorchOffAfterLateEnable(
                enableSucceeded = true, cameraStillActive = false
            )
        )
    }
    @Test
    fun illuminationAndFallbackWindowsRemainStrictlyBounded() {
        assertEquals(350L, FlashFocusAssistPolicy.TORCH_ENABLE_TIMEOUT_MS)
        assertEquals(120L, FlashFocusAssistPolicy.STABILIZATION_MS)
        assertEquals(900L, FlashFocusAssistPolicy.MAX_ILLUMINATION_MS)
        assertTrue(FlashFocusAssistPolicy.MAX_ILLUMINATION_MS < 1_000L)
    }
}
