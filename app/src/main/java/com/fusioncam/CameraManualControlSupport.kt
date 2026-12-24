package com.fusioncam

import android.hardware.camera2.CaptureRequest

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

    /** AWB locking is usable only when both the characteristic and request key are advertised. */
    fun supportsWhiteBalanceLock(
        awbLockAvailable: Boolean,
        hasAwbLockRequestKey: Boolean
    ): Boolean = awbLockAvailable && hasAwbLockRequestKey

    /**
     * Returns only white-balance modes advertised by the active camera.
     * Keep Auto first, then expose the complete standard Camera2 preset set.
     */
    fun whiteBalanceOptions(availableModes: Set<Int>): List<Pair<String, Int>> =
        listOf(
            "Auto" to CaptureRequest.CONTROL_AWB_MODE_AUTO,
            "Incandescent" to CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
            "Fluorescent" to CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT,
            "Warm fluorescent" to CaptureRequest.CONTROL_AWB_MODE_WARM_FLUORESCENT,
            "Daylight" to CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            "Cloudy" to CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
            "Twilight" to CaptureRequest.CONTROL_AWB_MODE_TWILIGHT,
            "Shade" to CaptureRequest.CONTROL_AWB_MODE_SHADE
        ).filter { (_, mode) -> mode in availableModes }

    /**
     * Prefer AUTO when the sensor advertises it, even if Camera2's filtered
     * mode list places another white-balance mode first. Fall back to the
     * first supported mode only when AUTO is genuinely unavailable.
     */
    fun defaultWhiteBalanceIndex(
        options: List<Pair<String, Int>>,
        autoMode: Int
    ): Int = options.indexOfFirst { it.second == autoMode }.let { index ->
        if (index >= 0) index else 0
    }

    /**
     * Restores a saved preset only when the active camera still advertises it.
     * If a lens does not support the saved mode, fall back to AUTO (or the
     * first advertised option) rather than selecting an invalid picker index.
     */
    fun whiteBalanceIndex(
        options: List<Pair<String, Int>>,
        preferredMode: Int,
        autoMode: Int
    ): Int = options.indexOfFirst { it.second == preferredMode }.let { index ->
        if (index >= 0) index else defaultWhiteBalanceIndex(options, autoMode)
    }

    /**
     * A saved mode is reusable only when the current sensor still advertises
     * the exact mode and exposes the Camera2 AWB request key.
     */
    fun supportedWhiteBalanceMode(
        preferredMode: Int,
        availableModes: Set<Int>,
        hasAwbModeRequestKey: Boolean
    ): Int? = if (hasAwbModeRequestKey && preferredMode in availableModes) preferredMode else null

}
