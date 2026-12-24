package com.fusioncam

/**
 * A Recorder/VideoCapture object may be constructed before it is attached to the
 * active CameraX lifecycle. Recording is allowed only after the video use case
 * has been included in a completed Video-mode camera binding.
 */
internal object VideoCaptureReadiness {
    fun canStartRecording(
        videoMode: Boolean,
        cameraAvailable: Boolean,
        videoUseCaseBound: Boolean,
        bindingInProgress: Boolean
    ): Boolean {
        return videoMode && cameraAvailable && videoUseCaseBound && !bindingInProgress
    }
}
