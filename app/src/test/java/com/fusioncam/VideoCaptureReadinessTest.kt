package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCaptureReadinessTest {
    @Test
    fun constructedRecorderIsNotEnoughWhilePhotoModeIsActive() {
        assertFalse(
            VideoCaptureReadiness.canStartRecording(
                videoMode = false,
                cameraAvailable = true,
                videoUseCaseBound = false,
                bindingInProgress = false
            )
        )
    }

    @Test
    fun waitsUntilVideoUseCaseBindingHasCompleted() {
        assertFalse(
            VideoCaptureReadiness.canStartRecording(
                videoMode = true,
                cameraAvailable = true,
                videoUseCaseBound = false,
                bindingInProgress = true
            )
        )
        assertFalse(
            VideoCaptureReadiness.canStartRecording(
                videoMode = true,
                cameraAvailable = true,
                videoUseCaseBound = true,
                bindingInProgress = true
            )
        )
    }

    @Test
    fun permitsRecordingOnlyForBoundVideoModeCamera() {
        assertTrue(
            VideoCaptureReadiness.canStartRecording(
                videoMode = true,
                cameraAvailable = true,
                videoUseCaseBound = true,
                bindingInProgress = false
            )
        )
    }

    @Test
    fun missingCameraNeverCountsAsReady() {
        assertFalse(
            VideoCaptureReadiness.canStartRecording(
                videoMode = true,
                cameraAvailable = false,
                videoUseCaseBound = true,
                bindingInProgress = false
            )
        )
    }
}
