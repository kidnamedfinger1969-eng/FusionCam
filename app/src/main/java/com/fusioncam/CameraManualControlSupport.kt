package com.fusioncam

/**
 * Capability gates for optional Camera2 Pro controls.
 *
 * Manual ISO/shutter, manual focus, and white balance are independent
 * features. A camera may expose one without exposing the others.
 */
internal object CameraManualControlSupport {
    fun supportsManualExposure(
        manualSensorCapability: Boolean,
        hasIsoRange: Boolean,
        hasExposureTimeRange: Boolean,
        hasAeModeKey: Boolean,
        hasIsoRequestKey: Boolean,
        hasExposureTimeRequestKey: Boolean
    ): Boolean = manualSensorCapability &&
        hasIsoRange &&
        hasExposureTimeRange &&
        hasAeModeKey &&
        hasIsoRequestKey &&
        hasExposureTimeRequestKey

    fun supportsManualFocus(
        minimumFocusDistanceDiopters: Float?,
        hasAfModeOff: Boolean,
        hasAfModeRequestKey: Boolean,
        hasFocusDistanceRequestKey: Boolean
    ): Boolean = minimumFocusDistanceDiopters != null &&
        minimumFocusDistanceDiopters.isFinite() &&
        minimumFocusDistanceDiopters > 0f &&
        hasAfModeOff &&
        hasAfModeRequestKey &&
        hasFocusDistanceRequestKey

    fun supportsSelectableWhiteBalance(
        hasAwbModeRequestKey: Boolean,
        nonAutoModeCount: Int
    ): Boolean = hasAwbModeRequestKey && nonAutoModeCount > 0
}
