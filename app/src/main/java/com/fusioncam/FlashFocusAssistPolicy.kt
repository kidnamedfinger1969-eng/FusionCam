package com.fusioncam

/**
 * Strict gate for the temporary LED illumination used before a rear flash photo.
 *
 * A missing, stale, malformed, bright, or moving preview reading must never
 * switch on the torch. This helper does not claim that the light or AF is
 * physically effective; it only selects when the attempt is safe to try.
 */
internal object FlashFocusAssistPolicy {
    const val MAX_SCENE_READING_AGE_MS = 1_200L
    const val TORCH_ENABLE_TIMEOUT_MS = 350L
    const val STABILIZATION_MS = 120L
    const val MAX_ILLUMINATION_MS = 900L
    const val TORCH_DISABLE_TIMEOUT_MS = 300L
    const val TORCH_OFF_SETTLE_MS = 90L

    private const val MAX_DARK_SCENE_LUMINANCE = 65.0
    private const val MAX_STATIC_SCENE_MOTION = 0.22

    /**
     * A flash capture may start only after CameraX confirms that the temporary
     * focus-assist torch-off request completed before the hand-off timeout.
     */
    fun shouldContinueWithFlashCapture(
        torchOffRequestSucceeded: Boolean,
        timedOut: Boolean
    ): Boolean = torchOffRequestSucceeded && !timedOut
    /**
     * Retry torch-off on the current camera session when no assist camera is
     * retained but the previous session never confirmed that its LED stopped.
     */
    fun shouldRequestTorchOff(
        assistCameraAvailable: Boolean,
        torchOffConfirmed: Boolean
    ): Boolean = assistCameraAvailable || !torchOffConfirmed

    /**
     * A late successful enable callback can arrive after a prior off request.
     * If it belongs to the current camera, its success invalidates that off state.
     */
    fun shouldReassertTorchOffAfterLateEnable(
        enableSucceeded: Boolean,
        cameraStillActive: Boolean
    ): Boolean = enableSucceeded && cameraStillActive

    fun shouldUseTemporaryAssist(
        flashEnabled: Boolean,
        rearCamera: Boolean,
        photoMode: Boolean,
        proCameraActive: Boolean,
        flashUnitAvailable: Boolean,
        meteredAutofocusSupported: Boolean,
        sceneReading: OfflineSceneReading?,
        readingAgeMs: Long
    ): Boolean {
        if (!flashEnabled || !rearCamera || !photoMode || proCameraActive ||
            !flashUnitAvailable || !meteredAutofocusSupported
        ) return false

        if (sceneReading == null || readingAgeMs !in 0L..MAX_SCENE_READING_AGE_MS) {
            return false
        }

        val luminance = sceneReading.averageLuminance
        val motion = sceneReading.motionScore
        if (!luminance.isFinite() || luminance < 0.0 ||
            luminance >= MAX_DARK_SCENE_LUMINANCE ||
            !motion.isFinite() || motion < 0.0 ||
            motion >= MAX_STATIC_SCENE_MOTION
        ) return false

        return true
    }
}
