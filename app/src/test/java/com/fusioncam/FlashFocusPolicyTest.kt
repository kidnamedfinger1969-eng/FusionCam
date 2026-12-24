package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult

class FlashFocusPolicyTest {
    @Test
    fun preCaptureAutofocusRunsOnlyForRegularRearFlashPhotos() {
        assertTrue(FlashFocusPolicy.shouldRunPreCaptureFocus(true, true, true, false))
        assertFalse(FlashFocusPolicy.shouldRunPreCaptureFocus(false, true, true, false))
        assertFalse(FlashFocusPolicy.shouldRunPreCaptureFocus(true, false, true, false))
        assertFalse(FlashFocusPolicy.shouldRunPreCaptureFocus(true, true, false, false))
        assertFalse(FlashFocusPolicy.shouldRunPreCaptureFocus(true, true, true, true))
    }

    @Test
    fun successfulFlashFocusGetsASettleWindowBeforeCapture() {
        assertEquals(200L, FlashFocusPolicy.POST_FOCUS_SETTLE_MS)
    }

    @Test
    fun meteredAutofocusRequiresAnAdvertisedModeAndSupportedAfRegion() {
        assertTrue(
            FlashFocusPolicy.supportsMeteredAutofocus(
                availableAfModes = setOf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE),
                hasAfModeRequestKey = true,
                hasAfRegionsRequestKey = true,
                maximumAfRegions = 1
            )
        )
        assertTrue(
            FlashFocusPolicy.supportsMeteredAutofocus(
                availableAfModes = setOf(CaptureRequest.CONTROL_AF_MODE_AUTO),
                hasAfModeRequestKey = true,
                hasAfRegionsRequestKey = true,
                maximumAfRegions = 3
            )
        )
        assertFalse(
            FlashFocusPolicy.supportsMeteredAutofocus(
                availableAfModes = setOf(CaptureRequest.CONTROL_AF_MODE_OFF),
                hasAfModeRequestKey = true,
                hasAfRegionsRequestKey = true,
                maximumAfRegions = 1
            )
        )
        assertFalse(
            FlashFocusPolicy.supportsMeteredAutofocus(
                availableAfModes = setOf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE),
                hasAfModeRequestKey = true,
                hasAfRegionsRequestKey = false,
                maximumAfRegions = 1
            )
        )
        assertFalse(
            FlashFocusPolicy.supportsMeteredAutofocus(
                availableAfModes = setOf(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE),
                hasAfModeRequestKey = true,
                hasAfRegionsRequestKey = true,
                maximumAfRegions = 0
            )
        )
        assertFalse(
            FlashFocusPolicy.supportsMeteredAutofocus(
                availableAfModes = emptySet(),
                hasAfModeRequestKey = false,
                hasAfRegionsRequestKey = false,
                maximumAfRegions = 0
            )
        )
    }

    @Test
    fun recentTapFocusIsUsedOnlyWithinTheRetentionWindow() {
        assertTrue(FlashFocusPolicy.shouldUseRecentTapFocus(5_000L, 1_000L))
        assertFalse(FlashFocusPolicy.shouldUseRecentTapFocus(7_000L, 1_000L))
        assertFalse(FlashFocusPolicy.shouldUseRecentTapFocus(999L, 1_000L))
        assertFalse(FlashFocusPolicy.shouldUseRecentTapFocus(5_000L, 0L))
    }
    @Test
    fun keepsAppliedFaceAutofocusUnlessTheUserRecentlyTappedToFocus() {
        assertTrue(FlashFocusPolicy.shouldUseAppliedFaceAf(true, true, true, false))
        assertFalse(FlashFocusPolicy.shouldUseAppliedFaceAf(true, true, true, true))
        assertFalse(FlashFocusPolicy.shouldUseAppliedFaceAf(false, true, true, false))
        assertFalse(FlashFocusPolicy.shouldUseAppliedFaceAf(true, false, true, false))
        assertFalse(FlashFocusPolicy.shouldUseAppliedFaceAf(true, true, false, false))
    }

    @Test
    fun darkStaticPreviewGetsAExtendedButBoundedAutofocusWindow() {
        val darkStatic = OfflineSceneReading(
            averageLuminance = 50.0,
            shadowFraction = 0.8,
            highlightFraction = 0.0,
            motionScore = 0.05,
            recommendedExposureEv = 0.8f,
            sceneKind = OfflineSceneKind.LOW_LIGHT
        )
        assertEquals(2_800L, FlashFocusPolicy.focusTimeoutMs(darkStatic, readingAgeMs = 500L))
    }

    @Test
    fun movingOrUnmeteredScenesKeepTheNormalAutofocusWindow() {
        val darkMoving = OfflineSceneReading(
            averageLuminance = 50.0,
            shadowFraction = 0.8,
            highlightFraction = 0.0,
            motionScore = 0.35,
            recommendedExposureEv = 0.3f,
            sceneKind = OfflineSceneKind.LOW_LIGHT_MOTION
        )
        assertEquals(FlashFocusPolicy.FOCUS_TIMEOUT_MS, FlashFocusPolicy.focusTimeoutMs(darkMoving, readingAgeMs = 500L))
        assertEquals(FlashFocusPolicy.FOCUS_TIMEOUT_MS, FlashFocusPolicy.focusTimeoutMs(null, readingAgeMs = 0L))
    }

    @Test
    fun staleOrInvalidSceneReadingsNeverExtendTheFocusWindow() {
        val darkStatic = OfflineSceneReading(
            averageLuminance = 40.0,
            shadowFraction = 0.9,
            highlightFraction = 0.0,
            motionScore = 0.05,
            recommendedExposureEv = 0.9f,
            sceneKind = OfflineSceneKind.LOW_LIGHT
        )
        assertEquals(
            FlashFocusPolicy.FOCUS_TIMEOUT_MS,
            FlashFocusPolicy.focusTimeoutMs(darkStatic, readingAgeMs = 1_201L)
        )
        assertEquals(
            FlashFocusPolicy.FOCUS_TIMEOUT_MS,
            FlashFocusPolicy.focusTimeoutMs(darkStatic, readingAgeMs = -1L)
        )
        assertEquals(
            FlashFocusPolicy.LOW_LIGHT_FOCUS_TIMEOUT_MS,
            FlashFocusPolicy.focusTimeoutMs(
                darkStatic,
                readingAgeMs = FlashFocusPolicy.MAX_SCENE_READING_AGE_MS
            )
        )
    }

    @Test
    fun malformedSceneReadingsUseTheNormalFocusWindow() {
        val invalidLuminance = OfflineSceneReading(
            averageLuminance = Double.NEGATIVE_INFINITY,
            shadowFraction = 1.0,
            highlightFraction = 0.0,
            motionScore = 0.0,
            recommendedExposureEv = 1.0f,
            sceneKind = OfflineSceneKind.LOW_LIGHT
        )
        val invalidMotion = invalidLuminance.copy(
            averageLuminance = 20.0,
            motionScore = Double.NaN
        )
        val outOfRangeMotion = invalidLuminance.copy(
            averageLuminance = 20.0,
            motionScore = -0.1
        )
        assertEquals(
            FlashFocusPolicy.FOCUS_TIMEOUT_MS,
            FlashFocusPolicy.focusTimeoutMs(invalidLuminance, readingAgeMs = 100L)
        )
        assertEquals(
            FlashFocusPolicy.FOCUS_TIMEOUT_MS,
            FlashFocusPolicy.focusTimeoutMs(invalidMotion, readingAgeMs = 100L)
        )
        assertEquals(
            FlashFocusPolicy.FOCUS_TIMEOUT_MS,
            FlashFocusPolicy.focusTimeoutMs(outOfRangeMotion, readingAgeMs = 100L)
        )
    }

    @Test
    fun brightScenesKeepTheNormalAutofocusWindow() {
        val bright = OfflineSceneReading(
            averageLuminance = 190.0,
            shadowFraction = 0.0,
            highlightFraction = 0.1,
            motionScore = 0.0,
            recommendedExposureEv = -0.5f,
            sceneKind = OfflineSceneKind.BRIGHT
        )
        assertEquals(FlashFocusPolicy.FOCUS_TIMEOUT_MS, FlashFocusPolicy.focusTimeoutMs(bright, readingAgeMs = 500L))
    }

    @Test
    fun flashFocusLockOutlivesTheFullLowLightRetryAndShutterHandoff() {
        assertTrue(
            FlashFocusPolicy.FLASH_AF_AUTO_CANCEL_MS >=
                FlashFocusPolicy.LOW_LIGHT_FOCUS_TIMEOUT_MS +
                FlashFocusPolicy.FOCUS_RETRY_TIMEOUT_MS +
                FlashFocusPolicy.POST_FOCUS_SETTLE_MS + 500L
        )
    }

    @Test
    fun unsuccessfulFlashFocusGetsOnlyOneRetryWhileCameraRequestIsActive() {
        assertEquals(1_200L, FlashFocusPolicy.FOCUS_RETRY_TIMEOUT_MS)
        assertTrue(FlashFocusPolicy.shouldRetryUnsuccessfulFocus(1, true, true))
        assertFalse(FlashFocusPolicy.shouldRetryUnsuccessfulFocus(2, true, true))
        assertFalse(FlashFocusPolicy.shouldRetryUnsuccessfulFocus(1, false, true))
        assertFalse(FlashFocusPolicy.shouldRetryUnsuccessfulFocus(1, true, false))
    }

    @Test
    fun timedOutFocusAttemptCannotStartAQueuedAutofocusRequest() {
        assertTrue(FlashFocusPolicy.canContinueFocusAttempt(true, true, true))
        assertFalse(FlashFocusPolicy.canContinueFocusAttempt(false, true, true))
        assertFalse(FlashFocusPolicy.canContinueFocusAttempt(true, false, true))
        assertFalse(FlashFocusPolicy.canContinueFocusAttempt(true, true, false))
    }

    @Test
    fun delayedFlashCaptureRequiresCurrentCameraFocusRequestAndForegroundActivity() {
        assertTrue(FlashFocusPolicy.canRunScheduledCapture(true, true, true))
        assertFalse(FlashFocusPolicy.canRunScheduledCapture(false, true, true))
        assertFalse(FlashFocusPolicy.canRunScheduledCapture(true, false, true))
        assertFalse(FlashFocusPolicy.canRunScheduledCapture(true, true, false))
    }

    @Test
    fun faceAutofocusRequiresARecentCamera2State() {
        assertEquals(500L, FlashFocusPolicy.MAX_AF_STATE_AGE_MS)
        assertTrue(
            FlashFocusPolicy.isFreshAfConverged(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                stateAgeMs = 0L
            )
        )
        assertTrue(
            FlashFocusPolicy.isFreshAfConverged(
                CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED,
                afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                stateAgeMs = FlashFocusPolicy.MAX_AF_STATE_AGE_MS
            )
        )
        assertFalse(
            FlashFocusPolicy.isFreshAfConverged(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                stateAgeMs = FlashFocusPolicy.MAX_AF_STATE_AGE_MS + 1L
            )
        )
        assertFalse(
            FlashFocusPolicy.isFreshAfConverged(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                stateAgeMs = -1L
            )
        )
        assertFalse(
            FlashFocusPolicy.isFreshAfConverged(
                CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN,
                afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                stateAgeMs = 100L
            )
        )
        assertFalse(FlashFocusPolicy.isFreshAfConverged(null, afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                stateAgeMs = 100L))
        assertFalse(
            FlashFocusPolicy.isFreshAfConverged(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                afMode = CaptureRequest.CONTROL_AF_MODE_AUTO,
                stateAgeMs = 100L
            )
        )
        assertFalse(
            FlashFocusPolicy.isFreshAfConverged(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                afMode = CaptureRequest.CONTROL_AF_MODE_OFF,
                stateAgeMs = 100L
            )
        )
        assertFalse(
            FlashFocusPolicy.isFreshAfConverged(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                afMode = null,
                stateAgeMs = 100L
            )
        )
    }

    @Test
    fun onlyFocusedAfStatesCountAsConverged() {
        assertTrue(FlashFocusPolicy.isAfConverged(CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED))
        assertTrue(FlashFocusPolicy.isAfConverged(CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED))
        assertFalse(FlashFocusPolicy.isAfConverged(CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN))
        assertFalse(FlashFocusPolicy.isAfConverged(CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED))
        assertFalse(FlashFocusPolicy.isAfConverged(null))
    }

    
    @Test
    fun unavailableMeteredAutofocusNeverReceivesAConfirmedFocusLabel() {
        assertEquals(
            "AF METERING UNAVAILABLE",
            FlashFocusPolicy.focusOutcomeLabel(
                attempted = false,
                confirmed = false,
                retried = false,
                meteredAutofocusSupported = false
            )
        )
        assertEquals(
            "AF PRECHECK NOT USED",
            FlashFocusPolicy.focusOutcomeLabel(
                attempted = false,
                confirmed = false,
                retried = false
            )
        )
    }

    @Test
    fun flashFocusDiagnosticsDistinguishEveryCaptureOutcome() {
        assertEquals(
            "AF PRECHECK NOT USED",
            FlashFocusPolicy.focusOutcomeLabel(
                attempted = false, confirmed = false, retried = false
            )
        )
        assertEquals(
            "AF CONFIRMED",
            FlashFocusPolicy.focusOutcomeLabel(
                attempted = true, confirmed = true, retried = false
            )
        )
        assertEquals(
            "AF CONFIRMED AFTER RETRY",
            FlashFocusPolicy.focusOutcomeLabel(
                attempted = true, confirmed = true, retried = true
            )
        )
        assertEquals(
            "AF UNCONFIRMED",
            FlashFocusPolicy.focusOutcomeLabel(
                attempted = true, confirmed = false, retried = false
            )
        )
        assertEquals(
            "AF UNCONFIRMED AFTER RETRY",
            FlashFocusPolicy.focusOutcomeLabel(
                attempted = true, confirmed = false, retried = true
            )
        )
    }

    
    @Test
    fun closeFocusLimitRequiresFreshValidLensPositionMetadata() {
        assertTrue(
            FlashFocusPolicy.isNearCloseFocusLimit(
                focusDistanceDiopters = 4.7f,
                minimumFocusDistanceDiopters = 5.0f,
                stateAgeMs = 100L
            )
        )
        assertFalse(
            FlashFocusPolicy.isNearCloseFocusLimit(
                focusDistanceDiopters = 4.0f,
                minimumFocusDistanceDiopters = 5.0f,
                stateAgeMs = 100L
            )
        )
        assertFalse(
            FlashFocusPolicy.isNearCloseFocusLimit(
                focusDistanceDiopters = 4.9f,
                minimumFocusDistanceDiopters = 5.0f,
                stateAgeMs = FlashFocusPolicy.MAX_AF_STATE_AGE_MS + 1L
            )
        )
        assertFalse(
            FlashFocusPolicy.isNearCloseFocusLimit(
                focusDistanceDiopters = Float.NaN,
                minimumFocusDistanceDiopters = 5.0f,
                stateAgeMs = 100L
            )
        )
        assertFalse(
            FlashFocusPolicy.isNearCloseFocusLimit(
                focusDistanceDiopters = 4.9f,
                minimumFocusDistanceDiopters = 0f,
                stateAgeMs = 100L
            )
        )
        assertFalse(
            FlashFocusPolicy.isNearCloseFocusLimit(
                focusDistanceDiopters = 6.0f,
                minimumFocusDistanceDiopters = 5.0f,
                stateAgeMs = 100L
            )
        )
    }

    @Test
    fun lensFocusDiagnosticDistinguishesNearLimitApproachAndNormalRange() {
        assertEquals(
            "LENS NEAR CLOSE-FOCUS LIMIT",
            FlashFocusPolicy.lensFocusDistanceDiagnostic(4.7f, 5.0f, 100L)
        )
        assertEquals(
            "LENS APPROACHING CLOSE-FOCUS LIMIT",
            FlashFocusPolicy.lensFocusDistanceDiagnostic(4.0f, 5.0f, 100L)
        )
        assertEquals(
            "LENS POSITION NOT NEAR LIMIT",
            FlashFocusPolicy.lensFocusDistanceDiagnostic(2.0f, 5.0f, 100L)
        )
        assertEquals(
            "LENS FOCUS POSITION UNAVAILABLE",
            FlashFocusPolicy.lensFocusDistanceDiagnostic(4.9f, 5.0f, 501L)
        )
        assertEquals(
            "LENS FOCUS POSITION UNAVAILABLE",
            FlashFocusPolicy.lensFocusDistanceDiagnostic(null, 5.0f, 100L)
        )
        assertEquals(
            "LENS FOCUS POSITION UNAVAILABLE",
            FlashFocusPolicy.lensFocusDistanceDiagnostic(4.9f, 0f, 100L)
        )
    }

    @Test
    fun flashFocusTargetDiagnosticIdentifiesFaceTapCenterAndFallbackPaths() {
        assertEquals(
            "NOT USED",
            FlashFocusPolicy.focusTargetDiagnostic(false, false, false, false)
        )
        assertEquals(
            "UNAVAILABLE",
            FlashFocusPolicy.focusTargetDiagnostic(true, false, false, false)
        )
        assertEquals(
            "FACE",
            FlashFocusPolicy.focusTargetDiagnostic(true, true, true, false)
        )
        assertEquals(
            "TAP",
            FlashFocusPolicy.focusTargetDiagnostic(true, true, false, true)
        )
        assertEquals(
            "CENTER",
            FlashFocusPolicy.focusTargetDiagnostic(true, true, false, false)
        )
        assertEquals(
            "FACE → CENTER",
            FlashFocusPolicy.focusTargetDiagnostic(
                true, true, false, false, faceFallbackToCenter = true
            )
        )
    }

    @Test
    fun cameraAfDiagnosticUsesOnlyFreshCamera2States() {
        assertEquals(
            "CAMERA2 AF FOCUSED · 100ms",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, 100L
            )
        )
        assertEquals(
            "CAMERA2 AF FOCUSED · 500ms",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, 500L
            )
        )
        assertEquals(
            "CAMERA2 AF SEARCHING · 50ms",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, 50L
            )
        )
        assertEquals(
            "CAMERA2 AF NOT FOCUSED · 0ms",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, 0L
            )
        )
        assertEquals(
            "CAMERA2 AF UNAVAILABLE",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, 501L
            )
        )
        assertEquals(
            "CAMERA2 AF UNAVAILABLE",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                null, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, 100L
            )
        )
        assertEquals(
            "CAMERA2 AF UNAVAILABLE",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, -1L
            )
        )
        assertEquals(
            "CAMERA2 AF OFF · 100ms",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_INACTIVE,
                CaptureRequest.CONTROL_AF_MODE_OFF, 100L
            )
        )
        assertEquals(
            "CAMERA2 AF MODE UNAVAILABLE",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                CaptureRequest.CONTROL_AF_MODE_EDOF, 100L
            )
        )
        assertEquals(
            "CAMERA2 AF MODE UNAVAILABLE",
            FlashFocusPolicy.cameraAfStateDiagnostic(
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                null, 100L
            )
        )
    }

}
