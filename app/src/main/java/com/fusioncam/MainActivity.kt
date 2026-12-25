package com.fusioncam

import android.Manifest
import android.app.AlertDialog
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureResult
import android.content.ContentValues
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.hardware.camera2.params.MeteringRectangle
import android.media.MediaCodec
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.TextureView
import android.view.Surface
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionSessionConfig
import androidx.camera.extensions.ExtensionsManager
import android.hardware.camera2.CaptureRequest
import android.widget.NumberPicker
import android.widget.ScrollView
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private data class FlashStillMetadataReadback(
        val diagnostic: String,
        val sensorSensitivity: Int?,
        val exposureTimeNs: Long?
    )

    private lateinit var previewView: PreviewView
    private lateinit var highSpeedPreviewView: TextureView
    private lateinit var cameraRootView: FrameLayout
    private lateinit var cameraControlScroll: ScrollView
    private lateinit var cameraControlPanel: LinearLayout
    private lateinit var cameraTopBar: LinearLayout
    private lateinit var cameraPrimaryControls: LinearLayout
    private var lastCameraUiLandscape: Boolean? = null
    private var cameraUiLastWidth = 0
    private var previewUseCase: Preview? = null
    private lateinit var gridOverlay: CameraGridOverlay
    private lateinit var gridButton: Button
    private var gridEnabled = false
    private lateinit var focusIndicator: View
    private var focusIndicatorHideRunnable: Runnable? = null
    private var focusRequestId = 0
    private var lastUserFocusXFraction = 0.5f
    private var lastUserFocusYFraction = 0.5f
    private var lastUserFocusAtMs = 0L
    private lateinit var cameraExecutor: ExecutorService
    private val sceneAnalysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val offlineSceneAnalyzer = OfflineSceneAnalyzer()
    @Volatile private var aiDirectorEnabled = true
    @Volatile private var proCameraActive = false
    @Volatile private var lastAiAnalysisAtMs = 0L
    // Invalidates queued preview frames whenever AI analysis is stopped or restarted.
    @Volatile private var aiAnalysisGeneration = 0L
    private var aiExposureManualOverride = false
    @Volatile private var nightModeCaptureActive = false
    // Keep scene analysis live while freezing AI camera adjustments for HDR bracketing.
    @Volatile private var fusionHdrCaptureActive = false
    private var lastAiExposureApplyAtMs = 0L
    @Volatile private var latestAiSceneReading: OfflineSceneReading? = null
    @Volatile private var latestAiSceneReadingAtMs = 0L
    private var aiAnalysisAvailable = false
    @Volatile private var latestAiFaceCount = 0
    @Volatile private var aiFaceDetectionMode = CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
    @Volatile private var aiFaceAeMeteringSupported = false
    @Volatile private var aiFaceAfMeteringSupported = false
    @Volatile private var aiFaceMeteringSupported = false
    @Volatile private var latestDetectedAiFaceRegion: FaceMeteringRegion? = null
    @Volatile private var latestCameraAfState: Int? = null
    @Volatile private var latestCameraAfMode: Int? = null
    @Volatile private var latestCameraAfStateAtMs = 0L
    @Volatile private var cameraMinimumFocusDistanceDiopters: Float? = null
    @Volatile private var cameraLensFocusDistanceSupported = false
    @Volatile private var flashMeteredAutofocusSupported = false
    // A temporary rear LED torch pulse may assist AF in fresh, dark, static flash scenes.
    private var flashFocusAssistCamera: Camera? = null
    private var flashFocusAssistOffRunnable: Runnable? = null
    // Preserve the actual torch-off result beyond the assist timer: AF may
    // finish later and must not assume the LED has already switched off.
    private var flashFocusAssistTorchOffConfirmed = true
    private var flashFocusAssistGeneration = 0
    @Volatile private var nightModeAwbLockSupported = false
    @Volatile private var latestCameraLensFocusDistanceDiopters: Float? = null
    @Volatile private var latestCameraLensFocusDistanceAtMs = 0L
    @Volatile private var latestFlashCameraAfDiagnostic = "CAMERA2 AF UNAVAILABLE"
    @Volatile private var latestFlashLensFocusDiagnostic = "LENS FOCUS POSITION UNAVAILABLE"
    @Volatile private var aiUserFocusOverrideUntilMs = 0L
    private var aiFaceSensorBounds: FaceSensorBounds? = null
    private var appliedAiFaceMeteringRegion: FaceMeteringRegion? = null
    private var desiredAiFaceMeteringRegion: FaceMeteringRegion? = null
    private var aiFaceMeteringInFlight = false
    private var aiFaceMeteringGeneration = 0L
    private var lastAiFaceMeteringRequestAtMs = 0L
    private var aiFaceMeteringRetryRunnable: Runnable? = null
    private var aiFaceMeteringResumeRunnable: Runnable? = null
    private var sceneAnalysisUseCase: ImageAnalysis? = null
    private val storageExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    // Camera characteristics are queried off the UI thread and cached for this Activity.
    private val rawCapabilityExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var rawAvailability = RearRawAvailability.UNKNOWN
    private var rawAvailabilityChecked = false
    private var rawAvailabilityScanInProgress = false
    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var selectedAdvancedPhotoMode: Int? = null
    // JPEG_R output is kept untouched; the ordinary JPEG enhancer would remove its gain map.
    private var selectedUltraHdrPhotos = false
    // Fusion HDR uses a custom three-frame exposure bracket on the rear camera.
    private var selectedFusionHdrPhotos = false
    // FusionCam's own 5-frame low-light burst, separate from vendor NIGHT extension.
    private var selectedNightModePhotos = false
    private var advancedPhotoProbeInProgress = false
    private var rawCaptureController: RawCamera2CaptureController? = null
    // CameraX must not rebind until an exclusive Camera2 RAW session has fully closed.
    private var rawCameraClosing = false
    private var cameraStartRequestId = 0
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeHighSpeedMode: HighSpeedVideoRecordingMode? = null
    private var pendingHighSpeedModeAfterPermission: HighSpeedVideoRecordingMode? = null
    private var highSpeedController: HighSpeedVideoRecordingController? = null
    private var highSpeedOutputFile: File? = null
    private var highSpeedDisplayName: String? = null
    private var highSpeedRecordingActive = false
    // This is sensor cadence from Camera2 timestamps, not the encoded MP4 track rate.
    private var highSpeedSensorFps: Double? = null
    private var highSpeedStartWhenSurfaceAvailable = false
    private var highSpeedTimerRunnable: Runnable? = null
    private var recording: Recording? = null
    private var videoMode = false
    private var frontCamera = false
    private var flashOn = false
    private var zoomRatio = 1f
    private var exposureIndex = 0
    // Keep the Pro white-balance picker aligned with the last camera-accepted preset.
    private var selectedWhiteBalanceMode = CaptureRequest.CONTROL_AWB_MODE_AUTO
    private var exposureRequestId = 0
    private var pendingVideoStart = false
    // True only while replaying one automatically recovered pre-start failure.
    private var pendingVideoStartRetry = false
    // These track the actual bound use-case configuration; videoCapture can exist
    // even when the camera is still bound in Photo mode.
    private var videoCaptureBound = false
    private var cameraBindingInProgress = false
    // Permission can be granted before the asynchronous CameraX bind completes.
    private var pendingVideoStartAfterCameraReady = false
    private lateinit var modeButton: Button
    private lateinit var shutterButton: Button
    private lateinit var flashButton: Button
    private lateinit var zoomLabel: TextView
    private lateinit var zoomChoices: LinearLayout
    private lateinit var exposureLabel: TextView
    private lateinit var sensorReadoutLabel: TextView
    private lateinit var aiDirectorButton: Button
    private lateinit var aiDirectorStatusLabel: TextView
    private lateinit var moreControlsButton: Button
    private lateinit var advancedControlsPanel: LinearLayout
    private var liveSensorReadout = "SENSOR READOUT · WAITING"
    private var recentFlashCaptureReadouts: List<String> = emptyList()
    // Correlates Camera2 still-result metadata with the in-flight CameraX photo.
    private val flashStillMetadataLock = Any()
    private var nextFlashStillMetadataId = 0L
    private var activeFlashStillMetadataId = 0L
    private var completedFlashStillMetadataId = 0L
    private var latestFlashStillCamera2Metadata = "CAMERA2 STILL RESULT NOT REPORTED"
    private var latestFlashStillSensorSensitivity: Int? = null
    private var latestFlashStillExposureTimeNs: Long? = null
    private var flashStillMetadataLatch: CountDownLatch? = null
    @Volatile private var latestFlashFocusDiagnostic = "AF PRECHECK NOT USED"
    @Volatile private var latestFlashFocusTargetDiagnostic = "NOT USED"
    private lateinit var zoomSeekBar: SeekBar
    private lateinit var exposureSeekBar: SeekBar
    private var exposureStepEv = 0f
    private lateinit var videoQualityButton: Button
    private lateinit var videoBitrateButton: Button
    private lateinit var videoFpsButton: Button
    private lateinit var videoPauseButton: Button
    private lateinit var rawVideoSurveyButton: Button
    private lateinit var highSpeedSurveyButton: Button
    private lateinit var recordingStatsLabel: TextView
    private lateinit var videoToolsRow: LinearLayout
    private lateinit var photoQualityButton: Button
    private lateinit var advancedPhotoButton: Button
    private lateinit var rawCaptureButton: Button
    private lateinit var timerButton: Button
    private var selectedJpegQuality = 100
    private val mainHandler = Handler(Looper.getMainLooper())
    private var selectedTimerSeconds = 0
    private var timerRemaining = 0
    private var timerTriggered = false
    private var photoCaptureInProgress = false
    private var timerRunnable: Runnable? = null
    private var recordingStartedAt = 0L
    private var recordingTimerRunnable: Runnable? = null
    private var supportedVideoQualities: List<Quality> = emptyList()
    private var selectedVideoQuality: Quality = Quality.FHD
    private var selectedVideoExpectedResolution: VideoDimensions? = null
    @Volatile private var videoQualityBindingUnavailable = false
    private var supportedVideoFrameRates: List<Int> = emptyList()
    private var selectedVideoFps = 0 // Zero means automatic camera-selected frame rate.
    private var videoFpsRequestId = 0
    private var selectedBitrateMode = 0 // 0 = CameraX automatic, 1 = high, 2 = maximum target
    private var recordingPaused = false
    private var recordingStartReceived = false
    private var recordingStopRequested = false
    private var recordedDurationNanos = 0L
    private val externalStoragePicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val previousUri = StorageDestination.treeUri(this)
            val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            var persistableGrantTaken = false
            try {
                contentResolver.takePersistableUriPermission(uri, flags)
                persistableGrantTaken = true
                if (verifyExternalStorageWriteAccess(uri)) {
                    StorageDestination.setExternal(this, uri)
                    toast("External storage destination selected: ${StorageDestination.displayName(this)}")
                } else {
                    // Do not accumulate unused SAF grants when a provider returns
                    // a folder that cannot actually create, read, and delete files.
                    if (uri != previousUri) {
                        runCatching { contentResolver.releasePersistableUriPermission(uri, flags) }
                    }
                    toast("This folder could not be verified for writing. Your previous save location is unchanged.")
                }
            } catch (error: Exception) {
                // Preserve the active destination and release only the newly
                // acquired grant; never revoke access to the previous folder.
                if (persistableGrantTaken && uri != previousUri) {
                    runCatching { contentResolver.releasePersistableUriPermission(uri, flags) }
                }
                toast("Could not access that storage device: ${error.message ?: "permission unavailable"}")
            }
        }
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val requestedHighSpeedMode = pendingHighSpeedModeAfterPermission
        if (requestedHighSpeedMode != null) {
            pendingHighSpeedModeAfterPermission = null
            if (result[Manifest.permission.RECORD_AUDIO] == true &&
                hasCameraPermission() &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                !isFinishing && !isDestroyed
            ) {
                beginHighSpeedRecording(requestedHighSpeedMode)
            } else if (!isFinishing && !isDestroyed) {
                toast("120 FPS recording needs camera and microphone permission.")
            }
        } else {
            if (result[Manifest.permission.CAMERA] == true &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
            ) startCamera()
            else if (!hasCameraPermission()) toast("Camera permission is required for FusionCam.")
            if (pendingVideoStart) {
            pendingVideoStart = false
            if (result[Manifest.permission.RECORD_AUDIO] == true &&
                hasCameraPermission() &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                !isFinishing && !isDestroyed
            ) {
                // CameraX binding is asynchronous; wait for the new use cases.
                if (VideoCaptureReadiness.canStartRecording(videoMode, camera != null, videoCaptureBound, cameraBindingInProgress)) {
                    captureOrRecord()
                } else {
                    pendingVideoStartAfterCameraReady = true
                    if (!cameraBindingInProgress) startCamera()
                }
            } else if (!isFinishing && !isDestroyed) {
                toast("Video start cancelled because the camera screen is no longer active or microphone permission was denied.")
            }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        cameraExecutor = Executors.newSingleThreadExecutor()
        buildCameraUi()
        restoreUserSettings()
        if (!hasCameraPermission()) permissions.launch(arrayOf(Manifest.permission.CAMERA))
    }

    private fun restoreUserSettings() {
        val prefs = getSharedPreferences("camera_settings", MODE_PRIVATE)
        videoMode = prefs.getBoolean("video_mode", false)
        frontCamera = prefs.getBoolean("front_camera", false)
        flashOn = prefs.getBoolean("flash_on", false)
        gridEnabled = prefs.getBoolean("grid_enabled", false)
        aiDirectorEnabled = prefs.getBoolean("ai_director_enabled", true)
        selectedTimerSeconds = prefs.getInt("timer_seconds", 0).let {
            if (it in listOf(0, 3, 5, 10)) it else 0
        }
        selectedJpegQuality = prefs.getInt("jpeg_quality", 100).let {
            if (it in listOf(100, 95, 85)) it else 100
        }
        selectedBitrateMode = prefs.getInt("video_bitrate_mode", 0).coerceIn(0, 2)
        selectedVideoQuality = when (prefs.getString("video_quality", "FHD")) {
            "UHD" -> Quality.UHD
            "HD" -> Quality.HD
            "SD" -> Quality.SD
            else -> Quality.FHD
        }
        selectedVideoFps = prefs.getInt("video_fps", 0).let { stored ->
            if (stored == 0 || stored in VideoFpsSupport.STANDARD_FIXED_FRAME_RATES) stored else 0
        }
        zoomRatio = prefs.getFloat("zoom_ratio", 1f).coerceIn(0.5f, 20f)
        selectedWhiteBalanceMode = prefs.getInt(
            "pro_white_balance_mode", CaptureRequest.CONTROL_AWB_MODE_AUTO
        ).coerceIn(
            CaptureRequest.CONTROL_AWB_MODE_AUTO,
            CaptureRequest.CONTROL_AWB_MODE_SHADE
        )

        modeButton.text = if (videoMode) "VIDEO  ▾" else "PHOTO  ▾"
        modeButton.contentDescription = if (videoMode) "Video mode. Double tap to switch to photo mode." else "Photo mode. Double tap to switch to video mode."
        setRecordingVisual(false)
        videoQualityButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        photoQualityButton.visibility = if (videoMode) View.GONE else View.VISIBLE
        advancedPhotoButton.visibility = if (videoMode) View.GONE else View.VISIBLE
        updateAdvancedPhotoButton()
        videoToolsRow.visibility = if (videoMode) View.VISIBLE else View.GONE
        rawVideoSurveyButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        highSpeedSurveyButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        videoBitrateButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        videoFpsButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        videoPauseButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        recordingStatsLabel.visibility = if (videoMode) View.VISIBLE else View.GONE
        photoQualityButton.text = "PHOTO QUALITY  ·  " + when (selectedJpegQuality) {
            100 -> "MAX (100%)"
            95 -> "HIGH (95%)"
            else -> "STANDARD (85%)"
        }
        updateFlashButtonState()
        updateTimerButtonLabel()
        updateGridState()
        updateVideoBitrateLabel()
        updateVideoQualityLabel()
        updateVideoFpsLabel()
        updateAiDirectorUi()
    }

    private fun persistUserSettings() {
        getSharedPreferences("camera_settings", MODE_PRIVATE).edit()
            .putBoolean("video_mode", videoMode)
            .putBoolean("front_camera", frontCamera)
            .putBoolean("flash_on", flashOn)
            .putBoolean("grid_enabled", gridEnabled)
            .putBoolean("ai_director_enabled", aiDirectorEnabled)
            .putInt("timer_seconds", selectedTimerSeconds)
            .putInt("jpeg_quality", selectedJpegQuality)
            .putInt("video_bitrate_mode", selectedBitrateMode)
            .putInt("video_fps", selectedVideoFps)
            .putString("video_quality", when (selectedVideoQuality) {
                Quality.UHD -> "UHD"
                Quality.HD -> "HD"
                Quality.SD -> "SD"
                else -> "FHD"
            })
            .putFloat("zoom_ratio", zoomRatio)
            .putInt("pro_white_balance_mode", selectedWhiteBalanceMode)
            .apply()
    }

    private fun buildCameraUi() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        fun pill(label: String, action: () -> Unit): Button = button(label, action).apply {
            textSize = 11f
            minHeight = dp(42)
            setPadding(dp(12), 0, dp(12), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(0x66303030)
                setStroke(dp(1), 0x55FFFFFF)
            }
        }

        cameraRootView = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val root = cameraRootView
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        highSpeedPreviewView = TextureView(this).apply {
            visibility = View.GONE
            isOpaque = true
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(
                    surface: android.graphics.SurfaceTexture,
                    width: Int,
                    height: Int
                ) {
                    val mode = activeHighSpeedMode
                    if (highSpeedStartWhenSurfaceAvailable && mode != null) {
                        highSpeedStartWhenSurfaceAvailable = false
                        launchHighSpeedCamera(mode, surface)
                    }
                }

                override fun onSurfaceTextureSizeChanged(
                    surface: android.graphics.SurfaceTexture,
                    width: Int,
                    height: Int
                ) = Unit

                override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                    if (highSpeedController != null && highSpeedRecordingActive) {
                        highSpeedController?.stop()
                    }
                    return true
                }

                override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) = Unit
            }
        }
        root.addView(highSpeedPreviewView, FrameLayout.LayoutParams(-1, -1))

        // A lightweight overlay draws composition guides without touching captured pixels.
        gridOverlay = CameraGridOverlay(this).apply {
            visibility = if (gridEnabled) View.VISIBLE else View.GONE
        }
        root.addView(gridOverlay, FrameLayout.LayoutParams(-1, -1))

        // A compact focus reticle gives immediate feedback for tap-to-focus.
        focusIndicator = View(this).apply {
            visibility = View.GONE
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(8).toFloat()
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(focusIndicator, FrameLayout.LayoutParams(dp(64), dp(64)))

        // Floating top controls over the live camera preview.
        cameraTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }
        flashButton = pill("FLASH OFF") { cycleFlash() }.apply {
            contentDescription = "Turn flash on"
        }
        val title = text("FUSIONCAM", 15f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.12f
        }
        val switch = pill("↺") { switchCamera() }.apply {
            textSize = 22f
            contentDescription = "Switch between front and rear cameras"
        }
        cameraTopBar.addView(flashButton, LinearLayout.LayoutParams(0, dp(40), 1f))
        cameraTopBar.addView(title, LinearLayout.LayoutParams(0, dp(40), 1.4f))
        cameraTopBar.addView(switch, LinearLayout.LayoutParams(0, dp(40), 1f))
        root.addView(cameraTopBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // Compact zoom choices sit just above the main camera controls.
        zoomChoices = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(0x99000000.toInt())
            }
        }
        updateZoomPresets()
        cameraControlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xE6000000.toInt(), 0xF5000000.toInt())
            ).apply {
                cornerRadii = floatArrayOf(dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), 0f, 0f, 0f, 0f)
            }
        }

        // Keep the presets on one horizontally scrollable row on narrow screens.
        val zoomScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(zoomChoices, android.view.ViewGroup.LayoutParams(-2, dp(32)))
        }
        cameraControlPanel.addView(zoomScroll, LinearLayout.LayoutParams(-1, dp(32)))
        zoomLabel = text("1.0×", 12f, Color.WHITE)
        zoomLabel.alpha = 0.9f
        zoomLabel.gravity = Gravity.CENTER
        zoomLabel.textSize = 11f
        zoomLabel.contentDescription = "Current camera zoom: 1 times"
        zoomSeekBar = SeekBar(this).apply {
            contentDescription = "Camera zoom control. Swipe to adjust zoom."
            max = 1000
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) {
                    if (user) {
                        val state = camera?.cameraInfo?.zoomState?.value ?: return
                        val range = CameraZoomRange.create(state.minZoomRatio, state.maxZoomRatio) ?: return
                        setZoom(range.valueFor(p, CameraZoomRange.DEFAULT_STEPS))
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val zoomControlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        zoomControlRow.addView(zoomLabel, LinearLayout.LayoutParams(dp(42), dp(24)))
        zoomControlRow.addView(zoomSeekBar, LinearLayout.LayoutParams(0, dp(24), 1f))
        cameraControlPanel.addView(zoomControlRow, LinearLayout.LayoutParams(-1, dp(24)))

        exposureLabel = text("EXPOSURE  0.0 EV", 11f, Color.LTGRAY)
        exposureLabel.contentDescription = "Exposure compensation: zero EV"
        exposureLabel.textSize = 10f
        exposureLabel.gravity = Gravity.CENTER_VERTICAL
        exposureLabel.maxLines = 1
        exposureSeekBar = SeekBar(this).apply {
            contentDescription = "Exposure compensation control. Swipe to adjust exposure."
            max = 12
            progress = 6
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) {
                    if (user) {
                        val range = camera?.cameraInfo?.exposureState?.exposureCompensationRange ?: return
                        aiExposureManualOverride = true
                        setExposure(p + range.lower)
                        updateAiDirectorUi()
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val exposureControlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        exposureControlRow.addView(exposureLabel, LinearLayout.LayoutParams(dp(108), dp(24)))
        exposureControlRow.addView(exposureSeekBar, LinearLayout.LayoutParams(0, dp(24), 1f))
        cameraControlPanel.addView(exposureControlRow, LinearLayout.LayoutParams(-1, dp(24)))
        // Diagnostics and less-frequently-used modes start collapsed so the preview
        // and everyday camera controls take priority in portrait orientation.
        advancedControlsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        sensorReadoutLabel = text("SENSOR READOUT · WAITING", 8.5f, 0xFFB7C0C7.toInt()).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.025f
            maxLines = 3
            contentDescription = "Live sensor exposure plus the two most recent flash-photo shutter, ISO, flash, CameraX focus, and Camera2 autofocus-state results. Tap to copy this report."
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(
                    android.content.ClipData.newPlainText("FusionCam exposure report", sensorReadoutLabel.text)
                )
                toast("Camera exposure report copied.")
            }
        }
        advancedControlsPanel.addView(sensorReadoutLabel, LinearLayout.LayoutParams(-1, dp(44)))

        aiDirectorButton = pill("AI DIRECTOR · ON") { toggleAiDirector() }.apply {
            contentDescription = "Toggle the offline AI Camera Director"
            textSize = 10.5f
        }
        aiDirectorStatusLabel = text("AI · WAITING FOR LIVE VIEW", 8f, 0xFFB7C0C7.toInt()).apply {
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 2
            setPadding(dp(6), 0, 0, 0)
            contentDescription = "Offline AI scene analysis and automatic exposure status"
        }
        val aiDirectorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        aiDirectorRow.addView(aiDirectorButton, LinearLayout.LayoutParams(dp(132), dp(32)))
        aiDirectorRow.addView(aiDirectorStatusLabel, LinearLayout.LayoutParams(0, dp(32), 1f))
        cameraControlPanel.addView(aiDirectorRow, LinearLayout.LayoutParams(-1, dp(32)).apply {
            topMargin = dp(3)
        })
        updateAiDirectorUi()

        // Keep Pro Camera controls and RAW capture as two distinct features.
        val proActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val proCameraButton = pill("PRO CAMERA") { showProCameraCapabilities() }
        rawCaptureButton = pill("RAW · CHECK DEVICE") { captureRawDng() }
        val storageButton = pill("STORAGE") { showStorageReport() }
        proActions.addView(proCameraButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
            marginEnd = dp(3)
        })
        proActions.addView(rawCaptureButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
            marginStart = dp(3)
            marginEnd = dp(3)
        })
        proActions.addView(storageButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
            marginStart = dp(3)
        })
        advancedControlsPanel.addView(proActions, LinearLayout.LayoutParams(-1, dp(40)).apply {
            topMargin = dp(6)
            bottomMargin = dp(8)
        })

        val quickSettings = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        timerButton = pill("TIMER · OFF") { cyclePhotoTimer() }
        gridButton = pill("GRID OFF") { toggleGrid() }
        photoQualityButton = pill("PHOTO · MAX") { cyclePhotoQuality() }
        videoQualityButton = pill("VIDEO · AUTO") { cycleVideoQuality() }.apply { visibility = View.GONE }
        quickSettings.addView(timerButton, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(3) })
        quickSettings.addView(gridButton, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        quickSettings.addView(photoQualityButton, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginStart = dp(3) })
        quickSettings.addView(videoQualityButton, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginStart = dp(3) })
        cameraControlPanel.addView(quickSettings, LinearLayout.LayoutParams(-1, dp(34)))

        advancedPhotoButton = pill("ADV PHOTO · STANDARD") { showAdvancedPhotoOptions() }
        advancedControlsPanel.addView(advancedPhotoButton, LinearLayout.LayoutParams(-1, dp(38)).apply {
            topMargin = dp(5)
        })

        videoToolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = if (videoMode) View.VISIBLE else View.GONE
        }
        videoBitrateButton = pill("BITRATE · AUTO") { cycleVideoBitrate() }
        videoFpsButton = pill("FPS · AUTO") { showVideoFpsOptions() }
        videoPauseButton = pill("Ⅱ  PAUSE") { toggleVideoPause() }.apply {
            isEnabled = false
            alpha = 0.45f
            setOnClickListener { toggleVideoPause() }
        }
        videoToolsRow.addView(videoBitrateButton, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(3) })
        videoToolsRow.addView(videoFpsButton, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        videoToolsRow.addView(videoPauseButton, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(3) })
        advancedControlsPanel.addView(videoToolsRow)

        rawVideoSurveyButton = pill("RAW VIDEO · DIAGNOSTICS") {
            runRawVideoSurvey()
        }
        rawVideoSurveyButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        advancedControlsPanel.addView(rawVideoSurveyButton, LinearLayout.LayoutParams(-1, dp(38)).apply {
            topMargin = dp(4)
        })

        highSpeedSurveyButton = pill("120 FPS · CHECK / RECORD") {
            showHighSpeedVideoOptions()
        }
        highSpeedSurveyButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        advancedControlsPanel.addView(highSpeedSurveyButton, LinearLayout.LayoutParams(-1, dp(38)).apply {
            topMargin = dp(4)
        })

        moreControlsButton = pill("MORE CONTROLS  ▾") {
            val expanded = advancedControlsPanel.visibility != View.VISIBLE
            advancedControlsPanel.visibility = if (expanded) View.VISIBLE else View.GONE
            moreControlsButton.text = if (expanded) "FEWER CONTROLS  ▴" else "MORE CONTROLS  ▾"
            moreControlsButton.contentDescription =
                if (expanded) "Hide diagnostics and advanced camera controls"
                else "Show diagnostics and advanced camera controls"
        }.apply {
            contentDescription = "Show diagnostics and advanced camera controls"
        }
        cameraControlPanel.addView(moreControlsButton, LinearLayout.LayoutParams(-1, dp(32)).apply {
            topMargin = dp(3)
        })
        cameraControlPanel.addView(advancedControlsPanel, LinearLayout.LayoutParams(-1, -2))

        recordingStatsLabel = text("READY · MP4", 10f, Color.LTGRAY)
        recordingStatsLabel.gravity = Gravity.CENTER
        recordingStatsLabel.visibility = if (videoMode) View.VISIBLE else View.GONE
        cameraControlPanel.addView(recordingStatsLabel, LinearLayout.LayoutParams(-1, dp(18)))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        val gallery = pill("GALLERY") { openGallery() }
        modeButton = TextView(this).apply {
            text = "PHOTO"
            textSize = 13f
            letterSpacing = 0.08f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setOnClickListener { toggleMode() }
        }.let { view ->
            // Keep the existing Button reference used by mode switching.
            button("PHOTO") { toggleMode() }.apply {
                contentDescription = "Photo mode. Double tap to switch to video mode."
                textSize = 13f
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(22).toFloat()
                    setColor(0x55333333)
                    setStroke(dp(1), 0x66FFFFFF)
                }
            }
        }
        shutterButton = Button(this).apply {
            text = ""
            textSize = 32f
            setTextColor(Color.WHITE)
            minWidth = dp(68)
            minHeight = dp(68)
            background = circleBackground(false)
            setTextColor(Color.DKGRAY)
            setOnClickListener { captureOrRecord() }
        }
        controls.addView(gallery, LinearLayout.LayoutParams(0, dp(42), 1f))
        controls.addView(shutterButton, LinearLayout.LayoutParams(dp(72), dp(72)).apply {
            marginStart = dp(10); marginEnd = dp(10)
        })
        controls.addView(modeButton, LinearLayout.LayoutParams(0, dp(42), 1f))
        cameraPrimaryControls = controls
        cameraControlPanel.addView(controls)

        // Scrolling keeps every advanced setting reachable on the shorter landscape
        // display while the primary shutter controls can stay pinned at the top.
        cameraControlScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            addView(cameraControlPanel, FrameLayout.LayoutParams(-1, -2))
        }
        root.addView(cameraControlScroll, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        root.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            updateCameraUiForCurrentOrientation(right - left, bottom - top)
        }
        root.post {
            updateCameraUiForCurrentOrientation(root.width, root.height)
            updateCameraUseCaseTargetRotation()
        }

        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val state = camera?.cameraInfo?.zoomState?.value ?: return false
                setZoom((state.zoomRatio * detector.scaleFactor).coerceIn(state.minZoomRatio, state.maxZoomRatio))
                return true
            }
        })
        var scalingGesture = false
        var doubleTapDetected = false
        val previewGestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            // Delay focus until Android confirms this was a single tap. This
            // prevents the first half of a double-tap zoom from firing focus.
            override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
                focusAt(event.x, event.y)
                return true
            }

            override fun onDoubleTap(event: MotionEvent): Boolean {
                val state = camera?.cameraInfo?.zoomState?.value ?: return false
                val target = if (state.zoomRatio < 1.5f) {
                    2f.coerceIn(state.minZoomRatio, state.maxZoomRatio)
                } else {
                    1f.coerceIn(state.minZoomRatio, state.maxZoomRatio)
                }
                doubleTapDetected = true
                setZoom(target)
                previewView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                return true
            }
        })
        previewView.setOnTouchListener { _, event ->
            previewGestures.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> scalingGesture = true
                MotionEvent.ACTION_UP -> {
                    scalingGesture = false
                    doubleTapDetected = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    scalingGesture = false
                    doubleTapDetected = false
                }
            }
            scaleDetector.onTouchEvent(event)
            true
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::cameraRootView.isInitialized) return
        cameraRootView.post {
            updateCameraUiForCurrentOrientation(cameraRootView.width, cameraRootView.height)
            updateCameraUseCaseTargetRotation()
        }
    }

    /**
     * Portrait keeps the familiar bottom control tray. Landscape moves the same
     * controls into a scrollable side rail, leaving most of the viewfinder clear.
     */
    private fun updateCameraUiForCurrentOrientation(width: Int, height: Int) {
        if (!::cameraRootView.isInitialized || !::cameraControlScroll.isInitialized ||
            width <= 0 || height <= 0
        ) return
        val landscape = width > height
        if (lastCameraUiLandscape == landscape && cameraUiLastWidth == width) return

        lastCameraUiLandscape = landscape
        cameraUiLastWidth = width
        val sideWidth = minOf(dp(292), (width * 0.46f).toInt()).coerceAtLeast(dp(232))

        val controlsParams = cameraControlScroll.layoutParams as FrameLayout.LayoutParams
        controlsParams.width = if (landscape) sideWidth else FrameLayout.LayoutParams.MATCH_PARENT
        controlsParams.height = if (landscape) FrameLayout.LayoutParams.MATCH_PARENT else FrameLayout.LayoutParams.WRAP_CONTENT
        controlsParams.gravity = if (landscape) Gravity.END or Gravity.TOP else Gravity.BOTTOM
        controlsParams.setMargins(0, 0, 0, 0)
        cameraControlScroll.layoutParams = controlsParams
        cameraControlScroll.isFillViewport = landscape

        val topParams = cameraTopBar.layoutParams as FrameLayout.LayoutParams
        topParams.width = if (landscape) (width - sideWidth).coerceAtLeast(0) else FrameLayout.LayoutParams.MATCH_PARENT
        topParams.height = FrameLayout.LayoutParams.WRAP_CONTENT
        topParams.gravity = Gravity.TOP or Gravity.START
        cameraTopBar.layoutParams = topParams

        // Keep shutter/gallery/mode and the recording state visible without scrolling.
        cameraControlPanel.removeView(cameraPrimaryControls)
        cameraControlPanel.removeView(recordingStatsLabel)
        if (landscape) {
            cameraControlPanel.addView(cameraPrimaryControls, 0)
            cameraControlPanel.addView(recordingStatsLabel, 1)
            cameraControlPanel.setPadding(dp(8), dp(8), dp(8), dp(8))
        } else {
            cameraControlPanel.addView(recordingStatsLabel)
            cameraControlPanel.addView(cameraPrimaryControls)
            cameraControlPanel.setPadding(dp(16), dp(12), dp(16), dp(16))
        }

        (cameraControlPanel.background as? android.graphics.drawable.GradientDrawable)?.cornerRadii =
            if (landscape) {
                val radius = dp(22).toFloat()
                floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
            } else {
                val radius = dp(22).toFloat()
                floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            }
        cameraControlScroll.scrollTo(0, 0)
        cameraControlScroll.requestLayout()
    }

    /** Update CameraX metadata rotation without rebinding or stopping a recording. */
    private fun updateCameraUseCaseTargetRotation() {
        val rotation = windowManager.defaultDisplay.rotation
        runCatching { previewUseCase?.targetRotation = rotation }
        runCatching { sceneAnalysisUseCase?.targetRotation = rotation }
        runCatching { imageCapture?.targetRotation = rotation }
        runCatching { videoCapture?.targetRotation = rotation }
    }

    override fun onStart() {
        super.onStart()
        // Camera permission and Activity lifecycle are restored here, but the
        // PreviewView surface may not be attached yet. Bind from onResume after
        // the view has had a chance to attach to the foreground window.
    }

    override fun onResume() {
        super.onResume()
        // Keep the display awake while the camera screen is visible. This uses
        // the Activity window flag (not a partial wake lock), so Android's normal
        // screen timeout resumes as soon as FusionCam leaves the foreground.
        val shouldKeepCameraScreenAwake = hasCameraPermission() && ::previewView.isInitialized
        if (shouldKeepCameraScreenAwake) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (!shouldKeepCameraScreenAwake || recording != null || highSpeedController != null ||
            activeHighSpeedMode != null
        ) return

        // Waiting for the view's next UI turn avoids binding CameraX to a stale
        // surface left over from the previous foreground session. This also
        // handles returning from the lock screen or another full-screen app.
        previewView.post {
            if (!isFinishing && !isDestroyed &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                previewView.isAttachedToWindow && previewView.width > 0 && previewView.height > 0 &&
                hasCameraPermission() && recording == null
            ) {
                startCamera()
            }
        }
    }

    // Physical volume keys can act as a camera shutter, matching the behavior
    // users expect from a dedicated camera app. Long-press repeats are ignored.
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val cameraReady = if (videoMode) {
                VideoCaptureReadiness.canStartRecording(videoMode, camera != null, videoCaptureBound, cameraBindingInProgress) ||
                    highSpeedController != null
            } else imageCapture != null
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                hasCameraPermission() && (cameraReady || recording != null)
            ) return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val cameraReady = if (videoMode) {
                VideoCaptureReadiness.canStartRecording(videoMode, camera != null, videoCaptureBound, cameraBindingInProgress)
            } else imageCapture != null
            if (event.repeatCount == 0 &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                hasCameraPermission() &&
                (cameraReady || recording != null)
            ) {
                captureOrRecord()
                return true
            }
            // Leave volume control available until the camera is actually ready.
            return super.onKeyDown(keyCode, event)
        }
        return super.onKeyDown(keyCode, event)
    }

    /**
     * Some device camera HALs can leave the preview stream stalled after a
     * flash still capture. Rebinding CameraX after the still has been saved
     * gives the preview a fresh repeating request without losing user settings.
     */
    private fun recoverPreviewAfterFlashCapture() {
        if (isFinishing || isDestroyed ||
            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) ||
            !hasCameraPermission()
        ) return
        previewView.postDelayed({
            if (!isFinishing && !isDestroyed &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                !photoCaptureInProgress && recording == null
            ) {
                startCamera()
            }
        }, 350L)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun startCamera() {
        // CameraX rebinding must wait for both CameraX still-image writes and
        // the exclusive Camera2 RAW session to release the physical camera.
        if (photoCaptureInProgress || rawCaptureController != null || rawCameraClosing ||
            activeHighSpeedMode != null || highSpeedController != null
        ) return
        if (isFinishing || isDestroyed ||
            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) ||
            !hasCameraPermission()
        ) return

        val requestId = ++cameraStartRequestId
        cameraBindingInProgress = true
        videoCaptureBound = false
        shutterButton.isEnabled = false
        if (videoMode && ::recordingStatsLabel.isInitialized) {
            recordingStatsLabel.text = "CAMERA · PREPARING"
        }
        // A focus callback from the previous camera binding must not repaint
        // the reticle after a lens switch or camera restart.
        focusRequestId++
        focusIndicatorHideRunnable?.let(focusIndicator::removeCallbacks)
        focusIndicatorHideRunnable = null
        focusIndicator.visibility = View.GONE
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            // Ignore stale async results after a newer request or foreground transition.
            if (requestId != cameraStartRequestId || isFinishing || isDestroyed ||
                !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
            ) return@addListener

            val provider = try {
                future.get().also { cameraProvider = it }
            } catch (e: Exception) {
                // A provider failure happens before the bind try/catch below.
                // Clear deferred recording state here as well so a later
                // unrelated camera restart cannot unexpectedly start video.
                cameraBindingInProgress = false
                videoCaptureBound = false
                pendingVideoStartAfterCameraReady = false
                pendingVideoStartRetry = false
                toast("Camera initialization failed: ${e.message ?: "provider unavailable"}")
                return@addListener
            }
            try {
                // Keep every use-case construction step inside the same recovery
                // boundary as binding. A vendor-specific builder failure must not
                // escape the provider callback and crash the camera screen.
                liveSensorReadout = "SENSOR READOUT · WAITING"
                updateSensorReadoutLabel()
                val selector = if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val faceDetectionCharacteristics = runCatching {
                    val cameraId = Camera2CameraInfo.from(provider.getCameraInfo(selector)).cameraId
                    (getSystemService(CAMERA_SERVICE) as CameraManager)
                        .getCameraCharacteristics(cameraId)
                }.getOrNull()
                val faceRequestKeys = faceDetectionCharacteristics
                    ?.availableCaptureRequestKeys.orEmpty().toSet()
                nightModeAwbLockSupported = CameraManualControlSupport.supportsWhiteBalanceLock(
                    awbLockAvailable = faceDetectionCharacteristics?.get(
                        CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE
                    ) == true,
                    hasAwbLockRequestKey = CaptureRequest.CONTROL_AWB_LOCK in faceRequestKeys
                )
                val faceResultKeys = faceDetectionCharacteristics
                    ?.availableCaptureResultKeys.orEmpty().toSet()
                cameraMinimumFocusDistanceDiopters = faceDetectionCharacteristics
                    ?.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                    ?.takeIf { it.isFinite() && it > 0f }
                cameraLensFocusDistanceSupported =
                    cameraMinimumFocusDistanceDiopters != null &&
                    CaptureResult.LENS_FOCUS_DISTANCE in faceResultKeys
                latestCameraLensFocusDistanceDiopters = null
                latestCameraLensFocusDistanceAtMs = 0L
                aiFaceDetectionMode = faceDetectionCharacteristics?.let { characteristics ->
                    OfflineFaceDetectionSupport.selectMode(
                        availableModes = characteristics.get(
                            CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES
                        ),
                        hasRequestKey = CaptureRequest.STATISTICS_FACE_DETECT_MODE in faceRequestKeys,
                        hasResultKey = CaptureResult.STATISTICS_FACES in faceResultKeys
                    )
                } ?: CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
                val activeArray = faceDetectionCharacteristics?.get(
                    CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE
                )
                aiFaceSensorBounds = activeArray?.let {
                    FaceSensorBounds(it.left, it.top, it.right, it.bottom)
                }
                val availableAfModes = faceDetectionCharacteristics?.get(
                    CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES
                )?.toSet().orEmpty()
                flashMeteredAutofocusSupported = FlashFocusPolicy.supportsMeteredAutofocus(
                    availableAfModes = availableAfModes,
                    hasAfModeRequestKey = CaptureRequest.CONTROL_AF_MODE in faceRequestKeys,
                    hasAfRegionsRequestKey = CaptureRequest.CONTROL_AF_REGIONS in faceRequestKeys,
                    maximumAfRegions = faceDetectionCharacteristics?.get(
                        CameraCharacteristics.CONTROL_MAX_REGIONS_AF
                    ) ?: 0
                )
                val faceDetectionAvailable =
                    aiFaceDetectionMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF &&
                    aiFaceSensorBounds != null
                aiFaceAeMeteringSupported = faceDetectionAvailable &&
                    CaptureRequest.CONTROL_AE_REGIONS in faceRequestKeys &&
                    (faceDetectionCharacteristics?.get(
                        CameraCharacteristics.CONTROL_MAX_REGIONS_AE
                    ) ?: 0) > 0
                aiFaceAfMeteringSupported = faceDetectionAvailable &&
                    OfflineFaceMetering.supportsAutofocusRegion(
                        hasRequestKey = CaptureRequest.CONTROL_AF_REGIONS in faceRequestKeys,
                        maxRegions = faceDetectionCharacteristics?.get(
                            CameraCharacteristics.CONTROL_MAX_REGIONS_AF
                        ) ?: 0,
                        hasContinuousOrAutoMode =
                            CaptureRequest.CONTROL_AF_MODE_AUTO in availableAfModes ||
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in availableAfModes
                    )
                aiFaceMeteringSupported =
                    aiFaceAeMeteringSupported || aiFaceAfMeteringSupported
                resetAiFaceMeteringTracking()
                val faceMeteringSensorBounds = aiFaceSensorBounds
                latestAiFaceCount = 0
                val previewBuilder = Preview.Builder()
                val previewInterop = Camera2Interop.Extender(previewBuilder)
                if (aiDirectorEnabled && !proCameraActive &&
                    aiFaceDetectionMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
                ) {
                    previewInterop.setCaptureRequestOption(
                        CaptureRequest.STATISTICS_FACE_DETECT_MODE,
                        aiFaceDetectionMode
                    )
                }
                previewInterop.setSessionCaptureCallback(
                    object : CameraCaptureSession.CaptureCallback() {
                        private var lastReadout = ""
                        private var lastFaceCount = -1
                        private var lastFaceRegion: FaceMeteringRegion? = null
                        private var lastFaceAnalysisGeneration = aiAnalysisGeneration
                        private var noFaceResultCount = 0
                        private val frameRateMonitor = CameraFrameRateMonitor()

                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: TotalCaptureResult
                        ) {
                            if (lastFaceAnalysisGeneration != aiAnalysisGeneration) {
                                lastFaceAnalysisGeneration = aiAnalysisGeneration
                                lastFaceRegion = null
                                noFaceResultCount = 0
                            }
                            val captureCadenceFps = frameRateMonitor.addTimestamp(
                                result.get(CaptureResult.SENSOR_TIMESTAMP)
                            )
                            if (!proCameraActive) {
                                // Read-only AF telemetry remains available for flash diagnostics
                                // even when the automatic AI Director is toggled off.
                                latestCameraAfState = result.get(CaptureResult.CONTROL_AF_STATE)
                                latestCameraAfMode = result.get(CaptureResult.CONTROL_AF_MODE)
                                latestCameraAfStateAtMs = SystemClock.elapsedRealtime()
                                val lensFocusDistance = if (cameraLensFocusDistanceSupported) {
                                    result.get(CaptureResult.LENS_FOCUS_DISTANCE)
                                        ?.takeIf { it.isFinite() && it >= 0f }
                                } else null
                                latestCameraLensFocusDistanceDiopters = lensFocusDistance
                                latestCameraLensFocusDistanceAtMs =
                                    if (lensFocusDistance != null) SystemClock.elapsedRealtime() else 0L
                            } else {
                                latestCameraAfState = null
                                latestCameraAfMode = null
                                latestCameraAfStateAtMs = 0L
                                latestCameraLensFocusDistanceDiopters = null
                                latestCameraLensFocusDistanceAtMs = 0L
                            }
                            val detectedFaces = if (
                                aiFaceDetectionMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF &&
                                aiDirectorEnabled && !proCameraActive
                            ) result.get(CaptureResult.STATISTICS_FACES).orEmpty().toList()
                              else emptyList()
                            val faceCount = OfflineFaceDetectionSupport.countConfidentFaces(
                                detectedFaces.map { it.score }
                            )
                            val candidateFaceRegion = if (
                                aiFaceMeteringSupported && aiDirectorEnabled && !proCameraActive &&
                                faceMeteringSensorBounds != null
                            ) {
                                OfflineFaceMetering.selectRegion(
                                    detectedFaces.map { face ->
                                        FaceObservation(
                                            face.bounds.left,
                                            face.bounds.top,
                                            face.bounds.right,
                                            face.bounds.bottom,
                                            face.score
                                        )
                                    },
                                    faceMeteringSensorBounds
                                )
                            } else null
                            if (candidateFaceRegion == null) {
                                noFaceResultCount++
                            } else {
                                noFaceResultCount = 0
                            }
                            val stableFaceRegion = when {
                                candidateFaceRegion != null -> candidateFaceRegion
                                noFaceResultCount >= 5 -> null
                                else -> lastFaceRegion
                            }
                            if (faceMeteringSensorBounds != null &&
                                OfflineFaceMetering.isMateriallyDifferent(
                                    lastFaceRegion, stableFaceRegion, faceMeteringSensorBounds
                                )
                            ) {
                                lastFaceRegion = stableFaceRegion
                                latestDetectedAiFaceRegion = stableFaceRegion
                                val faceGeneration = aiAnalysisGeneration
                                mainHandler.post {
                                    if (!isFinishing && !isDestroyed &&
                                        requestId == cameraStartRequestId &&
                                        faceGeneration == aiAnalysisGeneration &&
                                        aiDirectorEnabled && !proCameraActive
                                    ) {
                                        updateAiFaceMetering(
                                            stableFaceRegion,
                                            requestId,
                                            faceGeneration
                                        )
                                    }
                                }
                            }
                            if (faceCount != lastFaceCount) {
                                lastFaceCount = faceCount
                                val faceGeneration = aiAnalysisGeneration
                                mainHandler.post {
                                    if (!isFinishing && !isDestroyed &&
                                        requestId == cameraStartRequestId &&
                                        faceGeneration == aiAnalysisGeneration &&
                                        aiDirectorEnabled && !proCameraActive
                                    ) {
                                        latestAiFaceCount = faceCount
                                        updateAiDirectorUi()
                                    }
                                }
                            }
                            val readout = CameraSensorReadout.format(
                                iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                                exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                                captureCadenceFps = captureCadenceFps
                            )
                            if (readout == lastReadout) return
                            lastReadout = readout
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed &&
                                    requestId == cameraStartRequestId &&
                                    ::sensorReadoutLabel.isInitialized
                                ) {
                                    liveSensorReadout = readout
                                    updateSensorReadoutLabel()
                                }
                            }
                        }
                    }
                )
                val outputFormats = runCatching {
                    ImageCapture.getImageCaptureCapabilities(provider.getCameraInfo(selector)).supportedOutputFormats
                }.getOrDefault(setOf(ImageCapture.OUTPUT_FORMAT_JPEG))
                if (selectedUltraHdrPhotos &&
                    ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR !in outputFormats
                ) {
                    selectedUltraHdrPhotos = false
                    updateAdvancedPhotoButton()
                    toast("Ultra HDR is no longer advertised by this camera. Standard JPEG will be used.")
                }
                val displayRotation = windowManager.defaultDisplay.rotation
                val preview = previewBuilder.build().also {
                    it.targetRotation = displayRotation
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                previewUseCase = preview
                val imageCaptureBuilder = ImageCapture.Builder()
                Camera2Interop.Extender(imageCaptureBuilder).setSessionCaptureCallback(
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: TotalCaptureResult
                        ) {
                            if (request.get(CaptureRequest.CONTROL_CAPTURE_INTENT) !=
                                CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE
                            ) return

                            val metadataId = synchronized(flashStillMetadataLock) {
                                activeFlashStillMetadataId
                            }
                            if (metadataId <= 0L) return

                            val strengthLevel = if (Build.VERSION.SDK_INT >= 35) {
                                result.get(CaptureResult.FLASH_STRENGTH_LEVEL)
                            } else null
                            val sensorSensitivity = result.get(CaptureResult.SENSOR_SENSITIVITY)
                            val sensorExposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                            val camera2Metadata = FlashCaptureMetadata.format(
                                apiLevel = Build.VERSION.SDK_INT,
                                aeMode = result.get(CaptureResult.CONTROL_AE_MODE),
                                flashMode = result.get(CaptureResult.FLASH_MODE),
                                flashState = result.get(CaptureResult.FLASH_STATE),
                                flashStrengthLevel = strengthLevel,
                                aeState = result.get(CaptureResult.CONTROL_AE_STATE),
                                sensorSensitivity = sensorSensitivity,
                                sensorExposureTimeNs = sensorExposureTimeNs,
                                autofocusState = result.get(CaptureResult.CONTROL_AF_STATE),
                                lensFocusDistanceDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                                aeExposureCompensationRequestIndex =
                                    request.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION),
                                aeExposureCompensationResultIndex =
                                    result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION),
                                aeExposureCompensationStepEv = camera?.cameraInfo
                                    ?.exposureState?.exposureCompensationStep?.toFloat()
                            )
                            synchronized(flashStillMetadataLock) {
                                // A timed-out/cancelled shot must not leak its late result
                                // into the next photo's diagnostics.
                                if (activeFlashStillMetadataId == metadataId) {
                                    latestFlashStillSensorSensitivity = sensorSensitivity
                                    latestFlashStillExposureTimeNs = sensorExposureTimeNs
                                    latestFlashStillCamera2Metadata = camera2Metadata
                                    completedFlashStillMetadataId = metadataId
                                    flashStillMetadataLatch?.countDown()
                                }
                            }
                        }
                    }
                )
                imageCapture = imageCaptureBuilder
                    .setTargetRotation(displayRotation)
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setJpegQuality(selectedJpegQuality)
                    .setOutputFormat(
                        if (selectedUltraHdrPhotos) ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR
                        else ImageCapture.OUTPUT_FORMAT_JPEG
                    )
                    .setFlashMode(if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
                    .build()
                val activeVideoCameraInfo = provider.getCameraInfo(selector)
                supportedVideoQualities = QualitySelector.getSupportedQualities(activeVideoCameraInfo)
                if (supportedVideoQualities.isEmpty()) {
                    selectedVideoQuality = Quality.FHD
                    videoQualityButton.text = "VIDEO QUALITY  ·  UNSUPPORTED"
                } else {
                    if (selectedVideoQuality !in supportedVideoQualities) {
                        selectedVideoQuality = when {
                            Quality.FHD in supportedVideoQualities -> Quality.FHD
                            Quality.HD in supportedVideoQualities -> Quality.HD
                            else -> supportedVideoQualities.first()
                        }
                        persistUserSettings()
                    }
                    updateVideoQualityLabel()
                }
                selectedVideoExpectedResolution = if (supportedVideoQualities.isEmpty()) {
                    null
                } else {
                    QualitySelector.getResolution(activeVideoCameraInfo, selectedVideoQuality)?.let {
                        VideoDimensions(it.width, it.height)
                    }
                }
                if (videoMode && selectedVideoExpectedResolution == null) {
                    throw IllegalStateException(
                        "The selected video resolution is not available from this camera. Choose another reported quality."
                    )
                }
                if (videoMode) {
                    videoQualityBindingUnavailable = false
                    updateVideoQualityLabel()
                }
                // Do not silently substitute a lower quality for the requested one.
                // QualitySelector.from(quality) uses the no-fallback strategy.
                val recorderSelector = QualitySelector.from(
                    if (supportedVideoQualities.isEmpty()) Quality.SD else selectedVideoQuality
                )
                val recorderBuilder = Recorder.Builder().setQualitySelector(recorderSelector)
                val targetBitrate = targetVideoBitrate()
                if (targetBitrate > 0) recorderBuilder.setTargetVideoEncodingBitRate(targetBitrate)
                val recorder = recorderBuilder.build()
                videoCapture = VideoCapture.withOutput(recorder).also {
                    it.targetRotation = displayRotation
                }
                // Detach the previous analysis stream before rebuilding the use cases.
                suspendAiAnalysis()
                provider.unbindAll()

                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build().also { it.targetRotation = displayRotation }
                sceneAnalysisUseCase = imageAnalysis
                if (aiDirectorEnabled) attachAiSceneAnalyzer(imageAnalysis, requestId)

                camera = if (!videoMode && selectedAdvancedPhotoMode != null) {
                    val managerForExtensions = extensionsManager
                        ?: throw IllegalStateException("Advanced photo extensions have not been initialized. Open ADV PHOTO and retry.")
                    val extensionMode = selectedAdvancedPhotoMode!!
                    if (!managerForExtensions.isExtensionAvailable(selector, extensionMode)) {
                        selectedAdvancedPhotoMode = null
                        updateAdvancedPhotoButton()
                        throw IllegalStateException("The selected photo extension is no longer available on this camera.")
                    }
                    val extensionConfig = ExtensionSessionConfig.Builder(
                        extensionMode,
                        managerForExtensions
                    ).addUseCase(preview)
                        .addUseCase(imageCapture!!)
                        .build()
                    imageAnalysis.clearAnalyzer()
                    sceneAnalysisUseCase = null
                    aiAnalysisAvailable = false
                    provider.bindToLifecycle(this, selector, extensionConfig)
                } else {
                    // Bind only the active capture use case. This keeps the
                    // preview + capture + analysis combination to three streams.
                    val analysedBinding = runCatching {
                        if (videoMode) {
                            provider.bindToLifecycle(this, selector, preview, videoCapture!!, imageAnalysis)
                        } else {
                            provider.bindToLifecycle(this, selector, preview, imageCapture!!, imageAnalysis)
                        }
                    }
                    if (analysedBinding.isSuccess) {
                        aiAnalysisAvailable = true
                        analysedBinding.getOrThrow()
                    } else {
                        // Preserve camera availability if this HAL cannot stream all
                        // use cases together; the ordinary preview/capture path wins.
                        imageAnalysis.clearAnalyzer()
                        sceneAnalysisUseCase = null
                        runCatching { provider.unbindAll() }
                        aiAnalysisAvailable = false
                        if (videoMode) {
                            val exactQualityBinding = runCatching {
                                provider.bindToLifecycle(this, selector, preview, videoCapture!!)
                            }
                            if (exactQualityBinding.isSuccess) {
                                videoQualityBindingUnavailable = false
                                shutterButton.isEnabled = true
                                exactQualityBinding.getOrThrow()
                            } else {
                                // A HAL/encoder may advertise UHD but still reject
                                // that exact stream combination. Keep live preview
                                // available, but never permit a lower-resolution
                                // recorder to masquerade as the selected quality.
                                val previewOnlyBinding = runCatching {
                                    provider.bindToLifecycle(this, selector, preview)
                                }
                                if (previewOnlyBinding.isSuccess) {
                                    videoCapture = null
                                    aiAnalysisAvailable = false
                                    videoQualityBindingUnavailable = true
                                    shutterButton.isEnabled = false
                                    updateVideoQualityLabel()
                                    toast(
                                        "The selected video quality could not be started. " +
                                            "Preview is available; choose a lower supported quality to record."
                                    )
                                    previewOnlyBinding.getOrThrow()
                                } else {
                                    throw exactQualityBinding.exceptionOrNull()
                                        ?: IllegalStateException("The selected video quality could not be bound.")
                                }
                            }
                        } else {
                            provider.bindToLifecycle(this, selector, preview, imageCapture!!)
                        }
                    }
                }
                // videoCapture is constructed for capability inspection in both modes,
                // but is recording-ready only when the successful binding actually
                // includes that use case.
                cameraBindingInProgress = false
                videoCaptureBound = videoMode && videoCapture != null && !videoQualityBindingUnavailable
                shutterButton.isEnabled = if (videoMode) videoCaptureBound else true
                if (videoMode) {
                    recordingStatsLabel.text = if (videoCaptureBound) "READY · MP4" else "VIDEO NOT READY"
                }
                updateAiDirectorUi()
                if (selectedAdvancedPhotoMode == null || videoMode) restoreSavedWhiteBalance(camera)
                refreshVideoFrameRateSupport()
                if (videoMode) applyVideoFrameRateRequest()
                refreshRawCaptureButton()
                val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true
                updateFlashButtonState(hasFlash)
                camera?.cameraControl?.enableTorch(videoMode && flashOn && hasFlash)
                val zoomState = camera?.cameraInfo?.zoomState?.value
                if (zoomState != null) {
                    val zoomRange = CameraZoomRange.create(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                    if (zoomRange != null) {
                        zoomSeekBar.isEnabled = true
                        zoomRatio = zoomRange.clamp(zoomRatio) ?: zoomRange.minimum
                        camera?.cameraControl?.setZoomRatio(zoomRatio)
                        zoomSeekBar.progress = zoomRange.progressFor(zoomRatio)
                        zoomLabel.text = String.format(Locale.US, "%.1f×", zoomRatio)
                    } else {
                        zoomRatio = 1f
                        zoomLabel.text = "ZOOM N/A"
                        zoomSeekBar.isEnabled = false
                    }
                }
                // Build presets only after restoring/clamping the zoom for this lens,
                // so the selected stop reflects the camera's actual starting ratio.
                updateZoomPresets()
                // Invalidate callbacks from adjustments made against the previous camera binding.
                exposureRequestId++
                val exposureState = camera?.cameraInfo?.exposureState
                val range = exposureState?.exposureCompensationRange
                val previousExposureEv = exposureIndex * exposureStepEv
                exposureStepEv = exposureState?.exposureCompensationStep?.toFloat() ?: 0f
                if (range != null) {
                    exposureSeekBar.max = (range.upper - range.lower).coerceAtLeast(0)
                    // Keep the user's exposure adjustment when rebinding or switching lenses.
                    exposureIndex = if (exposureStepEv > 0f) {
                        (previousExposureEv / exposureStepEv).let { kotlin.math.round(it).toInt() }.coerceIn(range.lower, range.upper)
                    } else {
                        0.coerceIn(range.lower, range.upper)
                    }
                    exposureSeekBar.progress = exposureIndex - range.lower
                    camera?.let { active ->
                        active.cameraControl.setExposureCompensationIndex(
                            cameraExposureCompensationIndex(active, exposureIndex)
                        )
                    }
                    updateExposureLabel()
                    exposureSeekBar.isEnabled = range.lower != range.upper
                } else {
                    exposureIndex = 0
                    exposureStepEv = 0f
                    exposureLabel.text = "EXPOSURE  N/A"
                    exposureSeekBar.isEnabled = false
                }
                // Start only after CameraX has finished binding the fresh use cases.
                if (pendingVideoStartAfterCameraReady) {
                    pendingVideoStartAfterCameraReady = false
                    // Allow the newly bound camera/encoder surfaces a short settling
                    // interval before retrying a permission-deferred first recording.
                    previewView.postDelayed({
                        if (!isFinishing && !isDestroyed &&
                            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                            VideoCaptureReadiness.canStartRecording(videoMode, camera != null, videoCaptureBound, cameraBindingInProgress)
                        ) {
                            captureOrRecord()
                        } else if (!isFinishing && !isDestroyed) {
                            pendingVideoStartRetry = false
                            toast("Video start cancelled because the video camera is not ready.")
                        }
                    }, 350L)
                }
            } catch (e: Exception) {
                cameraBindingInProgress = false
                videoCaptureBound = false
                pendingVideoStartAfterCameraReady = false
                pendingVideoStartRetry = false
                // A failed bind may leave some use cases attached. Release the
                // partial configuration and discard references before a retry.
                sceneAnalysisUseCase?.clearAnalyzer()
                sceneAnalysisUseCase = null
                aiAnalysisAvailable = false
                updateAiDirectorUi()
                runCatching { provider.unbindAll() }
                camera = null
                previewUseCase = null
                imageCapture = null
                videoCapture = null
                supportedVideoQualities = emptyList()
                flashButton.isEnabled = false
                videoPauseButton.isEnabled = false
                toast("Camera unavailable: ${e.message ?: "could not configure camera"}")
            }
        }, ContextCompat.getMainExecutor(this))
    }


    private fun suspendAiAnalysis() {
        aiAnalysisGeneration++
        sceneAnalysisUseCase?.clearAnalyzer()
        sceneAnalysisUseCase = null
        aiAnalysisAvailable = false
        latestAiSceneReading = null
        latestAiSceneReadingAtMs = 0L
        latestAiFaceCount = 0
        resetAiFaceMeteringTracking()
        aiFaceAeMeteringSupported = false
        aiFaceAfMeteringSupported = false
        aiFaceMeteringSupported = false
        aiFaceSensorBounds = null
        offlineSceneAnalyzer.reset()
        lastAiAnalysisAtMs = 0L
        updateAiDirectorUi()
    }

    private fun attachAiSceneAnalyzer(imageAnalysis: ImageAnalysis, requestId: Int) {
        val analysisGeneration = ++aiAnalysisGeneration
        lastAiAnalysisAtMs = 0L
        if (!aiDirectorEnabled || proCameraActive) {
            imageAnalysis.clearAnalyzer()
            return
        }
        imageAnalysis.setAnalyzer(sceneAnalysisExecutor) { frame ->
            try {
                if (analysisGeneration == aiAnalysisGeneration && aiDirectorEnabled && !proCameraActive) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastAiAnalysisAtMs >= 450L) {
                        lastAiAnalysisAtMs = now
                        val samples = samplePreviewLuma(frame)
                        if (samples != null) {
                            val reading = offlineSceneAnalyzer.analyze(samples)
                            mainHandler.post {
                                applyLiveSceneReading(reading, requestId, analysisGeneration)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Scene analysis must never interrupt the camera preview.
            } finally {
                frame.close()
            }
        }
    }

    /**
     * Samples a tiny, evenly spaced grid from the Y plane. No RGB conversion,
     * full-frame copy, face upload, or network request is involved.
     */
    private fun samplePreviewLuma(image: ImageProxy): ByteArray? {
        val plane = image.planes.firstOrNull() ?: return null
        val crop = image.cropRect
        return PreviewLumaSampler.sample(
            buffer = plane.buffer,
            imageWidth = image.width,
            imageHeight = image.height,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride,
            cropLeft = crop.left,
            cropTop = crop.top,
            cropRight = crop.right,
            cropBottom = crop.bottom
        )
    }

    private fun applyLiveSceneReading(
        reading: OfflineSceneReading,
        requestId: Int,
        analysisGeneration: Long
    ) {
        if (requestId != cameraStartRequestId || analysisGeneration != aiAnalysisGeneration ||
            !aiAnalysisAvailable || !aiDirectorEnabled || proCameraActive || isFinishing || isDestroyed
        ) return

        latestAiSceneReading = reading
        latestAiSceneReadingAtMs = SystemClock.elapsedRealtime()
        if (!aiExposureManualOverride && !nightModeCaptureActive && !fusionHdrCaptureActive &&
            SystemClock.elapsedRealtime() >= aiUserFocusOverrideUntilMs
        ) {
            val activeCamera = camera
            val state = activeCamera?.cameraInfo?.exposureState
            val stepEv = state?.exposureCompensationStep?.toFloat() ?: 0f
            if (activeCamera != null && state != null && stepEv > 0f) {
                // Preview metering sees ambient room light, not the illumination
                // that the flash will add at capture. Avoid applying a positive
                // ambient-only EV boost to a direct-flash portrait; retain negative
                // scene/highlight protection and the separate flash bias.
                val directorExposureEv = FlashExposureMath.directorExposureEv(
                    reading.recommendedExposureEv, flashEnabled = flashOn && !videoMode && !frontCamera
                )
                val targetIndex = (directorExposureEv / stepEv)
                    .roundToInt()
                    .coerceIn(state.exposureCompensationRange.lower, state.exposureCompensationRange.upper)
                val now = SystemClock.elapsedRealtime()
                // Hysteresis and a rate limit prevent visible exposure pumping.
                if (kotlin.math.abs(targetIndex - exposureIndex) >= 2 &&
                    now - lastAiExposureApplyAtMs >= 1_000L
                ) {
                    lastAiExposureApplyAtMs = now
                    setExposure(targetIndex)
                }
            }
        }
        updateAiDirectorUi()
    }

    private fun toggleAiDirector() {
        if (proCameraActive) {
            toast("AI is paused in Pro Camera. Use RESET AUTO to return to regular camera mode.")
            return
        }
        aiDirectorEnabled = !aiDirectorEnabled
        latestAiFaceCount = 0
        updateAiFaceDetectionRequest(aiDirectorEnabled)
        if (aiDirectorEnabled) {
            aiExposureManualOverride = false
            latestAiSceneReading = null
            latestAiSceneReadingAtMs = 0L
            offlineSceneAnalyzer.reset()
            lastAiExposureApplyAtMs = 0L
            if (camera != null) setExposure(0)
            sceneAnalysisUseCase?.let { analysis ->
                if (aiAnalysisAvailable && !proCameraActive) attachAiSceneAnalyzer(analysis, cameraStartRequestId)
            }
        } else {
            sceneAnalysisUseCase?.clearAnalyzer()
            if (!aiExposureManualOverride && camera != null) setExposure(0)
            latestAiSceneReading = null
            latestAiSceneReadingAtMs = 0L
        }
        getSharedPreferences("camera_settings", MODE_PRIVATE).edit()
            .putBoolean("ai_director_enabled", aiDirectorEnabled)
            .apply()
        updateAiDirectorUi()
    }

    private fun updateAiDirectorUi() {
        if (!::aiDirectorButton.isInitialized || !::aiDirectorStatusLabel.isInitialized) return
        aiDirectorButton.text = when {
            proCameraActive -> "AI DIRECTOR · PAUSED IN PRO"
            fusionHdrCaptureActive -> "AI DIRECTOR · HDR EXPOSURE HOLD"
            !aiDirectorEnabled -> "AI DIRECTOR · OFF"
            aiExposureManualOverride -> "AI DIRECTOR · ON · EV HOLD"
            else -> "AI DIRECTOR · ON"
        }
        aiDirectorButton.contentDescription = when {
            proCameraActive -> "The AI Camera Director is fully paused while Pro Camera controls are active"
            fusionHdrCaptureActive -> "AI scene analysis remains active; automatic exposure and face-metering adjustments are paused during Fusion HDR capture"
            !aiDirectorEnabled -> "Enable the fully offline AI Camera Director"
            aiExposureManualOverride -> "AI scene analysis is active; automatic exposure is paused because you adjusted exposure manually"
            else -> "Disable the fully offline AI Camera Director"
        }

        val reading = latestAiSceneReading
        val faceLabel = if (latestAiFaceCount > 0 && aiFaceDetectionMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF) {
            " · FACE ×$latestAiFaceCount"
        } else ""
        val faceMeteringLabel = if (
            aiFaceMeteringSupported && appliedAiFaceMeteringRegion != null && aiDirectorEnabled && !proCameraActive
        ) {
            when {
                aiFaceAeMeteringSupported && aiFaceAfMeteringSupported -> " · FACE AF+AE"
                aiFaceAfMeteringSupported -> " · FACE AF"
                else -> " · FACE AE"
            }
        } else ""
        aiDirectorStatusLabel.text = when {
            proCameraActive -> "PRO MODE · ALL CAMERA SETTINGS UNDER YOUR CONTROL · AI PAUSED"
            fusionHdrCaptureActive -> "FUSION HDR · EXPOSURE BRACKET LOCKED · AI SCENE ANALYSIS ACTIVE"
            !aiDirectorEnabled -> "AI DIRECTOR · OFF"
            !aiAnalysisAvailable && camera == null -> "AI · WAITING FOR CAMERA"
            !aiAnalysisAvailable -> "AI · SCENE ANALYSIS UNAVAILABLE$faceLabel$faceMeteringLabel"
            reading == null -> "AI · ANALYSING LIVE VIEW ON-DEVICE$faceLabel$faceMeteringLabel"
            aiExposureManualOverride -> "AI · ${reading.sceneKind.label}$faceLabel$faceMeteringLabel · EXPOSURE MANUAL"
            else -> "AI · ${reading.sceneKind.label}$faceLabel$faceMeteringLabel · TARGET ${String.format(Locale.US, "%+.1f", reading.recommendedExposureEv)} EV"
        }
    }

    /**
     * Keep face statistics strictly inside the automatic camera director.
     * Additive Camera2 options preserve unrelated camera controls.
     */
    private fun resetAiFaceMeteringTracking() {
        aiFaceMeteringGeneration++
        aiFaceMeteringRetryRunnable?.let(mainHandler::removeCallbacks)
        aiFaceMeteringRetryRunnable = null
        aiFaceMeteringInFlight = false
        desiredAiFaceMeteringRegion = null
        appliedAiFaceMeteringRegion = null
        latestDetectedAiFaceRegion = null
        latestCameraAfState = null
        latestCameraAfMode = null
        latestCameraAfStateAtMs = 0L
        latestCameraLensFocusDistanceDiopters = null
        latestCameraLensFocusDistanceAtMs = 0L
        aiUserFocusOverrideUntilMs = 0L
        aiFaceMeteringResumeRunnable?.let(mainHandler::removeCallbacks)
        aiFaceMeteringResumeRunnable = null
        lastAiFaceMeteringRequestAtMs = 0L
    }

    private fun updateAiFaceMetering(
        region: FaceMeteringRegion?,
        requestId: Int,
        analysisGeneration: Long
    ) {
        if (requestId != cameraStartRequestId || analysisGeneration != aiAnalysisGeneration ||
            !aiFaceMeteringSupported || !aiDirectorEnabled || proCameraActive ||
            nightModeCaptureActive || fusionHdrCaptureActive || isFinishing || isDestroyed
        ) return
        val activeCamera = camera ?: return
        val sensor = aiFaceSensorBounds ?: return
        desiredAiFaceMeteringRegion = region
        val now = SystemClock.elapsedRealtime()
        if (now < aiUserFocusOverrideUntilMs) return
        if (aiFaceMeteringInFlight ||
            !OfflineFaceMetering.isMateriallyDifferent(appliedAiFaceMeteringRegion, region, sensor)
        ) return

        val minimumIntervalMs = 850L
        if (region != null && now - lastAiFaceMeteringRequestAtMs < minimumIntervalMs) {
            if (aiFaceMeteringRetryRunnable == null) {
                val delay = (minimumIntervalMs - (now - lastAiFaceMeteringRequestAtMs)).coerceAtLeast(1L)
                val retry = Runnable {
                    aiFaceMeteringRetryRunnable = null
                    desiredAiFaceMeteringRegion?.let {
                        updateAiFaceMetering(it, requestId, analysisGeneration)
                    }
                }
                aiFaceMeteringRetryRunnable = retry
                mainHandler.postDelayed(retry, delay)
            }
            return
        }

        val meteringRectangles = if (region == null) {
            emptyArray()
        } else {
            arrayOf(
                MeteringRectangle(
                    Rect(region.left, region.top, region.right, region.bottom),
                    MeteringRectangle.METERING_WEIGHT_MAX
                )
            )
        }
        val optionsBuilder = CaptureRequestOptions.Builder()
        if (aiFaceAeMeteringSupported) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_REGIONS, meteringRectangles
            )
        }
        if (aiFaceAfMeteringSupported) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_REGIONS, meteringRectangles
            )
        }
        val options = optionsBuilder.build()
        val generation = aiFaceMeteringGeneration
        aiFaceMeteringInFlight = true
        lastAiFaceMeteringRequestAtMs = now
        try {
            val future = Camera2CameraControl.from(activeCamera.cameraControl)
                .addCaptureRequestOptions(options)
            future.addListener({
                if (generation != aiFaceMeteringGeneration) return@addListener
                aiFaceMeteringInFlight = false
                try {
                    future.get()
                    if (camera !== activeCamera || requestId != cameraStartRequestId ||
                        analysisGeneration != aiAnalysisGeneration || !aiDirectorEnabled || proCameraActive
                    ) return@addListener
                    appliedAiFaceMeteringRegion = region
                    updateAiDirectorUi()
                    val latestDesired = desiredAiFaceMeteringRegion
                    if (OfflineFaceMetering.isMateriallyDifferent(
                            appliedAiFaceMeteringRegion, latestDesired, sensor
                        )
                    ) {
                        updateAiFaceMetering(latestDesired, requestId, analysisGeneration)
                    }
                } catch (_: Exception) {
                    aiFaceAeMeteringSupported = false
                    aiFaceAfMeteringSupported = false
                    aiFaceMeteringSupported = false
                    desiredAiFaceMeteringRegion = null
                    appliedAiFaceMeteringRegion = null
                    updateAiDirectorUi()
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (_: Exception) {
            aiFaceMeteringInFlight = false
            aiFaceAeMeteringSupported = false
            aiFaceAfMeteringSupported = false
            aiFaceMeteringSupported = false
            desiredAiFaceMeteringRegion = null
            appliedAiFaceMeteringRegion = null
            updateAiDirectorUi()
        }
    }

    /**
     * A deliberate tap-to-focus temporarily owns AF/AE metering. Remove the
     * AI face AE region first, apply CameraX's touch target, then resume the
     * latest face target after CameraX's three-second auto-cancel.
     */
    private fun focusWithUserPriority(
        activeCamera: Camera,
        action: FocusMeteringAction,
        focusId: Int,
        shouldContinue: () -> Boolean = { true },
        onFocusResult: ((Boolean) -> Unit)? = null
    ) {
        if (!shouldContinue()) return
        if (!aiFaceMeteringSupported || !aiDirectorEnabled || proCameraActive) {
            startUserFocusAction(activeCamera, action, focusId, shouldContinue, onFocusResult)
            return
        }

        aiFaceMeteringResumeRunnable?.let(mainHandler::removeCallbacks)
        aiFaceMeteringResumeRunnable = null
        aiUserFocusOverrideUntilMs = SystemClock.elapsedRealtime() +
            TimeUnit.SECONDS.toMillis(3)
        aiFaceMeteringGeneration++
        aiFaceMeteringRetryRunnable?.let(mainHandler::removeCallbacks)
        aiFaceMeteringRetryRunnable = null
        aiFaceMeteringInFlight = false
        desiredAiFaceMeteringRegion = latestDetectedAiFaceRegion

        try {
            val clearOptions = CaptureRequestOptions.Builder()
            if (aiFaceAeMeteringSupported) {
                clearOptions.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_REGIONS,
                    emptyArray<MeteringRectangle>()
                )
            }
            if (aiFaceAfMeteringSupported) {
                clearOptions.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_REGIONS,
                    emptyArray<MeteringRectangle>()
                )
            }
            val clearFuture = Camera2CameraControl.from(activeCamera.cameraControl)
                .addCaptureRequestOptions(clearOptions.build())
            clearFuture.addListener({
                if (camera !== activeCamera || focusId != focusRequestId ||
                    isFinishing || isDestroyed
                ) return@addListener
                if (!shouldContinue()) {
                    // The caller's AF timeout may have fired while this Camera2
                    // interop request was queued. Do not launch the stale AF action.
                    aiUserFocusOverrideUntilMs = 0L
                    val clearSucceeded = runCatching { clearFuture.get() }.isSuccess
                    if (clearSucceeded) {
                        appliedAiFaceMeteringRegion = null
                        if (aiDirectorEnabled && !proCameraActive) {
                            updateAiFaceMetering(
                                latestDetectedAiFaceRegion,
                                cameraStartRequestId,
                                aiAnalysisGeneration
                            )
                        }
                    } else {
                        aiFaceAeMeteringSupported = false
                        aiFaceAfMeteringSupported = false
                        aiFaceMeteringSupported = false
                        appliedAiFaceMeteringRegion = null
                    }
                    updateAiDirectorUi()
                    return@addListener
                }
                val clearSucceeded = runCatching { clearFuture.get() }.isSuccess
                if (!clearSucceeded) aiFaceMeteringSupported = false
                appliedAiFaceMeteringRegion = null
                updateAiDirectorUi()
                startUserFocusAction(activeCamera, action, focusId, shouldContinue, onFocusResult)
                aiFaceMeteringResumeRunnable?.let(mainHandler::removeCallbacks)
                val resume = Runnable {
                    aiFaceMeteringResumeRunnable = null
                    if (focusId != focusRequestId) return@Runnable
                    aiUserFocusOverrideUntilMs = 0L
                    if (camera === activeCamera && aiDirectorEnabled && !proCameraActive) {
                        updateAiFaceMetering(
                            latestDetectedAiFaceRegion,
                            cameraStartRequestId,
                            aiAnalysisGeneration
                        )
                    }
                }
                aiFaceMeteringResumeRunnable = resume
                mainHandler.postDelayed(resume, 3_150L)
            }, ContextCompat.getMainExecutor(this))
        } catch (_: Exception) {
            aiFaceMeteringSupported = false
            aiUserFocusOverrideUntilMs = 0L
            if (shouldContinue()) {
                startUserFocusAction(activeCamera, action, focusId, shouldContinue, onFocusResult)
            } else if (camera === activeCamera && aiDirectorEnabled && !proCameraActive) {
                updateAiFaceMetering(
                    latestDetectedAiFaceRegion,
                    cameraStartRequestId,
                    aiAnalysisGeneration
                )
            }
        }
    }

    private fun startUserFocusAction(
        activeCamera: Camera,
        action: FocusMeteringAction,
        focusId: Int,
        shouldContinue: () -> Boolean = { true },
        onFocusResult: ((Boolean) -> Unit)? = null
    ) {
        // A result belongs to this attempt only while its timeout has not fired,
        // the same camera/request is active, and the Activity is still started.
        val isAttemptCurrent = {
            FlashFocusPolicy.canContinueFocusAttempt(
                attemptStillActive = shouldContinue(),
                cameraStillActive = camera === activeCamera && focusId == focusRequestId,
                activityActive = !isFinishing && !isDestroyed &&
                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
            )
        }
        if (!isAttemptCurrent()) return

        val focusFuture = activeCamera.cameraControl.startFocusAndMetering(action)
        if (focusFuture == null) {
            if (isAttemptCurrent()) onFocusResult?.invoke(false)
            return
        }

        focusFuture.addListener({
            val successful = runCatching { focusFuture.get().isFocusSuccessful }.getOrDefault(false)
            // The first AF future may complete after its own timeout and while a
            // retry is running. Never let that stale result change UI feedback
            // or call the completion handler for the newer attempt.
            if (!isAttemptCurrent()) return@addListener

            if (focusIndicator.visibility == View.VISIBLE) {
                val color = if (successful) 0xFF4CAF50.toInt() else 0xFFFF5252.toInt()
                (focusIndicator.background as? android.graphics.drawable.GradientDrawable)
                    ?.setStroke((2 * resources.displayMetrics.density).toInt().coerceAtLeast(1), color)
            }
            onFocusResult?.invoke(successful)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun updateAiFaceDetectionRequest(enabled: Boolean) {
        val activeCamera = camera ?: return
        if (aiFaceDetectionMode == CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF &&
            !aiFaceMeteringSupported
        ) return
        resetAiFaceMeteringTracking()
        val mode = if (enabled && aiDirectorEnabled && !proCameraActive) {
            aiFaceDetectionMode
        } else CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
        runCatching {
            val options = CaptureRequestOptions.Builder()
                .apply {
                    if (aiFaceDetectionMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF) {
                        setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, mode)
                    }
                    if (aiFaceAeMeteringSupported) {
                        setCaptureRequestOption(
                            CaptureRequest.CONTROL_AE_REGIONS,
                            emptyArray<MeteringRectangle>()
                        )
                    }
                    if (aiFaceAfMeteringSupported) {
                        setCaptureRequestOption(
                            CaptureRequest.CONTROL_AF_REGIONS,
                            emptyArray<MeteringRectangle>()
                        )
                    }
                }
                .build()
            Camera2CameraControl.from(activeCamera.cameraControl).addCaptureRequestOptions(options)
        }
    }

    /**
     * CameraX rebinds clear interop request options. Reapply a saved Pro
     * white-balance preset only when the newly bound rear sensor still
     * advertises both that mode and the AWB request key.
     */
    private fun restoreSavedWhiteBalance(activeCamera: Camera?) {
        val preferredMode = selectedWhiteBalanceMode
        if (frontCamera || preferredMode == CaptureRequest.CONTROL_AWB_MODE_AUTO || activeCamera == null) return
        val requestId = cameraStartRequestId
        try {
            val cameraId = androidx.camera.camera2.interop.Camera2CameraInfo
                .from(activeCamera.cameraInfo).cameraId
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val characteristics = manager.getCameraCharacteristics(cameraId)
            val requestKeys = characteristics.availableCaptureRequestKeys.toSet()
            val availableModes = characteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                ?.toSet().orEmpty()
            val supportedMode = CameraManualControlSupport.supportedWhiteBalanceMode(
                preferredMode, availableModes,
                CaptureRequest.CONTROL_AWB_MODE in requestKeys
            ) ?: return

            val future = Camera2CameraControl.from(activeCamera.cameraControl)
                .setCaptureRequestOptions(
                    CaptureRequestOptions.Builder()
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, supportedMode)
                        .build()
                )
            future.addListener({
                try {
                    future.get()
                } catch (_: Exception) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && requestId == cameraStartRequestId &&
                            camera === activeCamera && selectedWhiteBalanceMode == preferredMode
                        ) {
                            toast("Saved white-balance preset could not be restored on this camera.")
                        }
                    }
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (_: Exception) {
            // A capability read failure must never prevent normal preview startup.
        }
    }

    private fun showHighSpeedVideoOptions() {
        if (!videoMode) {
            toast("Switch to Video mode to use 120 FPS recording.")
            return
        }
        if (frontCamera) {
            toast("120 FPS recording is available only from the rear camera.")
            return
        }
        if (recording != null || highSpeedController != null ||
            photoCaptureInProgress || rawCaptureController != null
        ) {
            toast("Stop the current capture before changing to 120 FPS.")
            return
        }

        highSpeedSurveyButton.isEnabled = false
        highSpeedSurveyButton.text = "120 FPS · SCANNING"
        try {
            // Camera2 and codec enumeration can be slow on vendor devices.
            // Never run this capability survey on the camera UI thread.
            rawCapabilityExecutor.execute {
                val scan = runCatching {
                    val report = HighSpeedVideoFeasibility.inspectAllRearCameras(this)
                    val mode = HighSpeedVideoFeasibility.findBestRecordingMode(this)
                    report to mode
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    highSpeedSurveyButton.isEnabled = true
                    highSpeedSurveyButton.text = "120 FPS · CHECK / RECORD"

                    scan.onSuccess { (report, mode) ->
                        val selection = mode?.let {
                            "\\n\\nRECORDING MODE READY\\n" +
                                "Camera ID: ${it.cameraId}\\n" +
                                "${it.size.width} × ${it.size.height} · ${it.frameRate} FPS\\n" +
                                "Camera2 range: ${it.fpsRange.lower}–${it.fpsRange.upper} FPS\\n" +
                                "AVC encoder: ${it.encoderName}\\n" +
                                "Video bitrate target: ${it.videoBitrate / 1_000_000} Mbps\\n\\n" +
                                "This uses a separate Camera2 constrained-high-speed recording session. " +
                                "The actual Samsung camera HAL and sustained recording still need testing."
                        } ?: "\\n\\nNo rear camera + AVC encoder combination passed the 120 FPS size/rate check."

                        val reportText = report + selection
                        val reportView = TextView(this).apply {
                            text = reportText
                            textSize = 12f
                            setTextColor(Color.WHITE)
                            setPadding(18, 12, 18, 12)
                        }
                        val dialog = AlertDialog.Builder(this)
                            .setTitle("120 FPS · Camera2")
                            .setView(ScrollView(this).apply { addView(reportView) })
                            .setNeutralButton("COPY REPORT", null)
                            .setPositiveButton(
                                if (mode != null) "RECORD 720P 120 FPS" else "CLOSE",
                                if (mode != null) { _, _ -> requestHighSpeedRecording(mode) } else null
                            )
                            .setNegativeButton(if (mode != null) "CANCEL" else "CLOSE", null)
                            .create()
                        dialog.setOnShowListener {
                            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(
                                    android.content.ClipData.newPlainText("FusionCam 120 FPS report", reportText)
                                )
                                toast("120 FPS report copied")
                            }
                        }
                        dialog.show()
                    }.onFailure { error ->
                        toast("Could not inspect high-speed video support: ${error.message ?: error.javaClass.simpleName}")
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            highSpeedSurveyButton.isEnabled = true
            highSpeedSurveyButton.text = "120 FPS · CHECK / RECORD"
            toast("120 FPS capability inspection could not be queued. Reopen the camera screen and retry.")
        }
    }

    private fun requestHighSpeedRecording(mode: HighSpeedVideoRecordingMode) {
        if (!videoMode || frontCamera) {
            toast("Switch to the rear camera in Video mode before starting 120 FPS.")
            return
        }
        if (recording != null || highSpeedController != null ||
            photoCaptureInProgress || rawCaptureController != null
        ) {
            toast("Stop the current capture before starting 120 FPS.")
            return
        }
        val missingPermissions = buildList {
            if (!hasCameraPermission()) add(Manifest.permission.CAMERA)
            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.RECORD_AUDIO)
        }
        if (missingPermissions.isNotEmpty()) {
            pendingHighSpeedModeAfterPermission = mode
            permissions.launch(missingPermissions.toTypedArray())
            return
        }
        beginHighSpeedRecording(mode)
    }

    private fun beginHighSpeedRecording(mode: HighSpeedVideoRecordingMode) {
        if (isFinishing || isDestroyed || !videoMode || frontCamera) return
        if (highSpeedController != null || recording != null) return

        activeHighSpeedMode = mode
        highSpeedSensorFps = null
        cameraStartRequestId++
        suspendAiAnalysis()
        runCatching { cameraProvider?.unbindAll() }
        camera = null
        previewUseCase = null
        imageCapture = null
        videoCapture = null
        previewView.visibility = View.GONE
        highSpeedPreviewView.visibility = View.VISIBLE
        flashButton.isEnabled = false
        zoomSeekBar.isEnabled = false
        exposureSeekBar.isEnabled = false
        highSpeedSurveyButton.text = "120 FPS · STARTING"
        videoQualityButton.text = "VIDEO QUALITY · 720P 120 FPS"
        videoQualityButton.isEnabled = false
        videoBitrateButton.isEnabled = false
        videoFpsButton.isEnabled = false
        highSpeedSurveyButton.isEnabled = false
        recordingStatsLabel.text = "PREPARING · 720P 120 FPS"
        shutterButton.isEnabled = false
        setRecordingVisual(false)
        highSpeedStartWhenSurfaceAvailable = true

        val texture = highSpeedPreviewView.surfaceTexture
        if (highSpeedPreviewView.isAvailable && texture != null) {
            highSpeedStartWhenSurfaceAvailable = false
            launchHighSpeedCamera(mode, texture)
        } else {
            highSpeedPreviewView.post {
                val availableTexture = highSpeedPreviewView.surfaceTexture
                if (activeHighSpeedMode == mode && highSpeedStartWhenSurfaceAvailable &&
                    highSpeedPreviewView.isAvailable && availableTexture != null
                ) {
                    highSpeedStartWhenSurfaceAvailable = false
                    launchHighSpeedCamera(mode, availableTexture)
                }
            }
        }
    }

    /**
     * Calculates the MP4 rotation metadata for the rear camera at record start.
     * The high-speed encoder keeps its native stream dimensions; the orientation
     * hint tells Gallery and other players how to display that stream upright.
     */
    private fun highSpeedRecordingOrientationHint(cameraId: String): Int {
        val cameraManager = getSystemService(CameraManager::class.java)
        val sensorOrientation = cameraManager
            .getCameraCharacteristics(cameraId)
            .get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val displayRotationDegrees = when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return ((sensorOrientation - displayRotationDegrees) % 360 + 360) % 360
    }

    private fun launchHighSpeedCamera(
        mode: HighSpeedVideoRecordingMode,
        surfaceTexture: android.graphics.SurfaceTexture
    ) {
        if (activeHighSpeedMode != mode || highSpeedController != null ||
            isFinishing || isDestroyed
        ) return
        try {
            surfaceTexture.setDefaultBufferSize(mode.size.width, mode.size.height)
            val previewSurface = Surface(surfaceTexture)
            val displayName = "FusionCam_${stamp()}_120fps.mp4"
            val outputFile = createExternalStagingFile(displayName)
            highSpeedDisplayName = displayName
            highSpeedOutputFile = outputFile
            lateinit var controller: HighSpeedVideoRecordingController
            controller = HighSpeedVideoRecordingController(
                context = this,
                mode = mode,
                previewSurface = previewSurface,
                outputFile = outputFile,
                orientationHintDegrees = highSpeedRecordingOrientationHint(mode.cameraId),
                listener = object : HighSpeedVideoRecordingController.Listener {
                    override fun onStarted() {
                        runOnUiThread {
                            if (highSpeedController !== controller) return@runOnUiThread
                            highSpeedRecordingActive = true
                            highSpeedSensorFps = null
                            shutterButton.isEnabled = true
                            videoPauseButton.isEnabled = false
                            videoPauseButton.alpha = 0.45f
                            recordingStatsLabel.text = "REC 120 · SENSOR --"
                            recordingStartedAt = android.os.SystemClock.elapsedRealtime()
                            setRecordingVisual(true)
                            startHighSpeedRecordingTimer()
                        }
                    }

                    override fun onCaptureRate(fps: Double) {
                        runOnUiThread {
                            if (highSpeedController !== controller || !highSpeedRecordingActive) {
                                return@runOnUiThread
                            }
                            highSpeedSensorFps = fps
                            recordingStatsLabel.text = String.format(
                                Locale.US, "SENSOR · %.0f FPS", fps
                            )
                        }
                    }

                    override fun onStopped(
                        file: File,
                        success: Boolean,
                        errorMessage: String?,
                        encodedFrameRate: EncodedVideoFrameRateStats?
                    ) {
                        runOnUiThread {
                            if (highSpeedController === controller) {
                                highSpeedController = null
                                finishHighSpeedRecording(file, success, errorMessage, encodedFrameRate)
                            } else if (success) {
                                saveHighSpeedVideoFile(
                                    file,
                                    highSpeedDisplayNameForRate(displayName, encodedFrameRate),
                                    encodedFrameRate,
                                    mode.frameRate,
                                    VideoDimensions(mode.size.width, mode.size.height)
                                )
                            }
                        }
                    }

                    override fun onError(message: String) {
                        runOnUiThread {
                            if (highSpeedController === controller) {
                                highSpeedController = null
                                finishHighSpeedRecording(outputFile, false, message)
                            }
                        }
                    }
                }
            )
            highSpeedController = controller
            controller.start()
        } catch (error: Exception) {
            highSpeedOutputFile?.delete()
            highSpeedController = null
            finishHighSpeedRecording(
                highSpeedOutputFile ?: File(filesDir, "missing-120fps.mp4"),
                false,
                "Could not start 120 FPS recording: ${error.message ?: error.javaClass.simpleName}"
            )
        }
    }

    private fun startHighSpeedRecordingTimer() {
        highSpeedTimerRunnable?.let(mainHandler::removeCallbacks)
        val tick = object : Runnable {
            override fun run() {
                if (!highSpeedRecordingActive) return
                val elapsed = ((android.os.SystemClock.elapsedRealtime() - recordingStartedAt) / 1000L)
                    .coerceAtLeast(0L)
                val minutes = elapsed / 60L
                val seconds = elapsed % 60L
                val time = "%02d:%02d".format(Locale.US, minutes, seconds)
                shutterButton.text = "■ $time"
                val sensorRate = highSpeedSensorFps?.let {
                    String.format(Locale.US, "%.0f", it)
                } ?: "--"
                recordingStatsLabel.text = "REC 120 · SENSOR $sensorRate · $time"
                mainHandler.postDelayed(this, 1000L)
            }
        }
        highSpeedTimerRunnable = tick
        mainHandler.post(tick)
    }

    private fun stopHighSpeedRecording() {
        val controller = highSpeedController ?: return
        highSpeedRecordingActive = false
        highSpeedTimerRunnable?.let(mainHandler::removeCallbacks)
        highSpeedTimerRunnable = null
        shutterButton.isEnabled = false
        shutterButton.text = "…"
        recordingStatsLabel.text = "FINALIZING · 120 FPS VIDEO"
        controller.stop()
    }

    private fun finishHighSpeedRecording(
        file: File,
        success: Boolean,
        errorMessage: String?,
        encodedFrameRate: EncodedVideoFrameRateStats? = null
    ) {
        highSpeedRecordingActive = false
        highSpeedStartWhenSurfaceAvailable = false
        highSpeedTimerRunnable?.let(mainHandler::removeCallbacks)
        highSpeedTimerRunnable = null
        shutterButton.isEnabled = true
        shutterButton.text = ""
        videoPauseButton.isEnabled = false
        videoPauseButton.alpha = 0.45f
        videoPauseButton.text = "Ⅱ  PAUSE"
        setRecordingVisual(false)

        val displayName = highSpeedDisplayName ?: file.name.substringAfter('_')
        val targetFrameRate = activeHighSpeedMode?.frameRate ?: HighSpeedVideoSupport.TARGET_FPS
        val targetResolution = activeHighSpeedMode?.size?.let {
            VideoDimensions(it.width, it.height)
        }
        val resolvedDisplayName = highSpeedDisplayNameForRate(displayName, encodedFrameRate)
        val output = highSpeedOutputFile ?: file
        highSpeedOutputFile = null
        highSpeedDisplayName = null
        activeHighSpeedMode = null
        highSpeedPreviewView.visibility = View.GONE
        previewView.visibility = View.VISIBLE
        highSpeedSurveyButton.text = "120 FPS · CHECK / RECORD"
        videoQualityButton.isEnabled = true
        videoBitrateButton.isEnabled = true
        videoFpsButton.isEnabled = true
        highSpeedSurveyButton.isEnabled = true
        updateVideoQualityLabel()

        if (success && output.isFile && output.length() > 0L) {
            recordingStatsLabel.text = "SAVING · VERIFYING MP4"
            saveHighSpeedVideoFile(
                output, resolvedDisplayName, encodedFrameRate, targetFrameRate, targetResolution
            )
        } else {
            output.delete()
            recordingStatsLabel.text = "120 FPS · FAILED"
            val suffix = errorMessage?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
            if (!isFinishing && !isDestroyed) toast("120 FPS recording failed$suffix")
        }

        if (!isFinishing && !isDestroyed &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
            hasCameraPermission()
        ) {
            startCamera()
        }
    }

    private fun highSpeedFrameRateLabel(stats: EncodedVideoFrameRateStats?): String =
        stats?.let { String.format(Locale.US, "%.0f FPS", it.averageFramesPerSecond) }
            ?: "FPS UNVERIFIED"

    private fun highSpeedDisplayNameForRate(
        displayName: String,
        stats: EncodedVideoFrameRateStats?
    ): String {
        val suffix = stats?.let {
            String.format(Locale.US, "%.0ffps", it.averageFramesPerSecond)
        } ?: "fps-unverified"
        val base = displayName.removeSuffix(".mp4").removeSuffix("_120fps")
        return "${base}_${suffix}.mp4"
    }

    /**
     * Inspects the finalized MP4 track rather than trusting the requested
     * CameraX quality. Mismatched footage is kept, but its real dimensions
     * are reported instead of describing it as the requested quality.
     */
    private fun verifyAndSaveVideoOutput(
        externalVideoFile: File?,
        outputUri: Uri,
        displayName: String,
        requestedQuality: Quality,
        requestedResolution: VideoDimensions?,
        requestedFrameRate: Int?
    ) {
        val inspectAndReport = Runnable {
            val actualResolution = runCatching {
                when {
                    externalVideoFile != null ->
                        VideoOutputResolutionInspector.readFromFile(externalVideoFile)
                    outputUri != Uri.EMPTY ->
                        VideoOutputResolutionInspector.readFromUri(applicationContext, outputUri)
                    else -> null
                }
            }.getOrNull()
            val encodedFrameRate = runCatching {
                when {
                    externalVideoFile != null ->
                        EncodedVideoFileInspector.inspect(externalVideoFile)
                    outputUri != Uri.EMPTY ->
                        EncodedVideoFileInspector.inspect(applicationContext, outputUri)
                    else -> null
                }
            }.getOrNull()
            val frameRateReport = EncodedVideoFrameRateReport.describe(
                encodedFrameRate, requestedFrameRate
            )

            val qualityLabel = when (requestedQuality) {
                Quality.UHD -> "4K UHD"
                Quality.FHD -> "1080p FHD"
                Quality.HD -> "720p HD"
                Quality.SD -> "SD"
                else -> requestedQuality.toString()
            }
            val matches = actualResolution != null && requestedResolution != null &&
                VideoOutputResolutionInspector.matches(requestedResolution, actualResolution)
            val report = when {
                actualResolution == null ->
                    "Video saved · actual resolution could not be verified · $frameRateReport"
                requestedResolution == null ->
                    "Video saved · " + actualResolution.describe() + " · " + frameRateReport
                matches ->
                    qualityLabel + " video saved · " + actualResolution.describe() + " · " + frameRateReport
                else ->
                    "RESOLUTION MISMATCH · requested " + requestedResolution.describe() +
                        ", encoded " + actualResolution.describe() + " · " + frameRateReport
            }

            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    recordingStatsLabel.text = report
                    toast(report)
                }
                if (externalVideoFile != null) {
                    val success = if (actualResolution != null) {
                        "Video saved to selected external storage · " + actualResolution.describe()
                    } else {
                        "Video saved to selected external storage · resolution unverified"
                    }
                    copyExternalCaptureAsync(
                        externalVideoFile, "Movies/FusionCam", displayName, "video/mp4",
                        success,
                        "Video captured, but external storage copy failed; a recovery copy remains in FusionCam's private storage."
                    )
                }
            }
        }

        try {
            storageExecutor.execute(inspectAndReport)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            if (externalVideoFile != null) {
                copyExternalCaptureAsync(
                    externalVideoFile, "Movies/FusionCam", displayName, "video/mp4",
                    "Video saved to selected external storage · resolution unverified",
                    "Video captured, but external storage copy failed; a recovery copy remains in FusionCam's private storage."
                )
            } else if (outputUri != Uri.EMPTY && !isFinishing && !isDestroyed) {
                toast("Video saved; actual resolution could not be verified.")
            }
        }
    }

    private fun saveHighSpeedVideoFile(
        source: File,
        displayName: String,
        encodedFrameRate: EncodedVideoFrameRateStats?,
        targetFrameRate: Int,
        requestedResolution: VideoDimensions?
    ) {
        if (!source.isFile || source.length() <= 0L) {
            source.delete()
            return
        }
        val actualRateLabel = highSpeedFrameRateLabel(encodedFrameRate)
        val targetNote = encodedFrameRate?.takeIf {
            it.averageFramesPerSecond < targetFrameRate - 1.0
        }?.let { " (below the $targetFrameRate FPS target)" }.orEmpty()

        if (StorageDestination.mode(this) == StorageDestination.MODE_EXTERNAL) {
            try {
                storageExecutor.execute {
                    val actualResolution = VideoOutputResolutionInspector.readFromFile(source)
                    val resolutionLabel = VideoOutputResolutionInspector.describeActualResolution(
                        requestedResolution, actualResolution
                    )
                    val copied = StorageDestination.copyCaptureToExternal(
                        applicationContext, source, "Movies/FusionCam", displayName, "video/mp4"
                    )
                    val report = "$resolutionLabel · $actualRateLabel"
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            recordingStatsLabel.text = if (copied) "SAVED · $report" else "RECOVERY COPY · $report"
                            toast(
                                if (copied) "$report video saved to selected external storage$targetNote"
                                else "$report video captured, but external copy failed; a recovery copy remains in FusionCam's private storage."
                            )
                        }
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                if (!isFinishing && !isDestroyed) {
                    toast("$actualRateLabel video captured; storage saving could not be queued. A recovery copy remains in FusionCam.")
                }
            }
            return
        }

        try {
            storageExecutor.execute {
                val actualResolution = VideoOutputResolutionInspector.readFromFile(source)
                val resolutionLabel = VideoOutputResolutionInspector.describeActualResolution(
                    requestedResolution, actualResolution
                )
                val resolver = applicationContext.contentResolver
                var destination: Uri? = null
                try {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FusionCam")
                    }
                    destination = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Could not create a video in MediaStore.")
                    val expectedBytes = source.length()
                    val copiedBytes = resolver.openOutputStream(destination!!, "w")?.use { output ->
                        source.inputStream().use { input -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Could not write the completed video.")
                    if (!isVerifiedCaptureCopy(copiedBytes, expectedBytes, -1L)) {
                        throw IllegalStateException("The saved video copy could not be verified.")
                    }
                    source.delete()
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            val report = "$resolutionLabel · $actualRateLabel"
                            recordingStatsLabel.text = "SAVED · $report"
                            toast("$report video saved to Movies/FusionCam$targetNote")
                        }
                    }
                } catch (error: Exception) {
                    destination?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            toast("$actualRateLabel video captured but could not be published. A recovery copy remains in FusionCam's private storage.")
                        }
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Keep the completed staging file so it can be recovered rather than deleting it.
            if (!isFinishing && !isDestroyed) {
                toast("$actualRateLabel video captured; storage saving could not be queued. A recovery copy remains in FusionCam.")
            }
        }
    }

    /**
     * Flash captures are delayed briefly for an explicit AF/AE metering result.
     * The most recent tap target is reused; otherwise the centre of the preview
     * is used as a practical default. A bounded timeout prevents a bad HAL focus
     * callback from leaving the shutter disabled indefinitely.
     */
    /**
     * When the director already has a face-weighted AF region active, avoid
     * replacing it with a centre-of-preview AF target. Continuous-picture AF
     * runs on that face region; wait for a fresh focused result, bounded by the
     * same preflight timeout. A recent deliberate tap continues to take priority.
     */
    private fun waitForAppliedFaceAutofocus(
        activeCamera: Camera,
        focusId: Int,
        focusTimeoutMs: Long,
        captureAction: () -> Unit
    ) {
        val startedAt = SystemClock.elapsedRealtime()
        val deadline = startedAt + focusTimeoutMs
        var completed = false
        var poll: Runnable = Runnable {}

        fun finish(successful: Boolean) {
            if (completed) return
            completed = true
            mainHandler.removeCallbacks(poll)
            if (!FlashFocusPolicy.canRunScheduledCapture(
                    cameraStillActive = camera === activeCamera,
                    focusRequestStillCurrent = focusId == focusRequestId,
                    activityActive = !isFinishing && !isDestroyed &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                )
            ) {
                photoCaptureInProgress = false
                return
            }
            if (successful) {
                latestFlashFocusDiagnostic = FlashFocusPolicy.focusOutcomeLabel(attempted = true, confirmed = true, retried = false)
                mainHandler.postDelayed({
                    if (FlashFocusPolicy.canRunScheduledCapture(
                            cameraStillActive = camera === activeCamera,
                            focusRequestStillCurrent = focusId == focusRequestId,
                            activityActive = !isFinishing && !isDestroyed &&
                                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                        )
                    ) captureAction() else photoCaptureInProgress = false
                }, FlashFocusPolicy.POST_FOCUS_SETTLE_MS)
            } else {
                val centerAction = createFlashFocusAction(
                    previewView.width * 0.5f,
                    previewView.height * 0.5f
                )
                if (centerAction != null) {
                    latestFlashFocusTargetDiagnostic = FlashFocusPolicy.focusTargetDiagnostic(
                        preflightUsed = true,
                        targetAvailable = true,
                        faceAutofocus = false,
                        recentTapFocus = false,
                        faceFallbackToCenter = true
                    )
                    toast("Face focus was inconclusive. Trying one centre-focus pass…")
                    retryFlashAutofocusOnce(activeCamera, focusId, centerAction, captureAction)
                } else {
                    latestFlashFocusDiagnostic = FlashFocusPolicy.focusOutcomeLabel(attempted = true, confirmed = false, retried = false)
                    toast("Face autofocus could not confirm focus. Keep the subject still or tap to focus.")
                    captureAction()
                }
            }
        }

        poll = object : Runnable {
            override fun run() {
                if (camera !== activeCamera || focusId != focusRequestId ||
                    isFinishing || isDestroyed
                ) {
                    finish(false)
                    return
                }
                val now = SystemClock.elapsedRealtime()
                val freshState = latestCameraAfStateAtMs >= startedAt
                val stateAgeMs = now - latestCameraAfStateAtMs
                val focused = freshState &&
                    FlashFocusPolicy.isFreshAfConverged(latestCameraAfState, latestCameraAfMode, stateAgeMs)
                if (focused) {
                    finish(true)
                } else if (now >= deadline) {
                    finish(false)
                } else {
                    mainHandler.postDelayed(this, FlashFocusPolicy.AF_STATE_POLL_INTERVAL_MS)
                }
            }
        }

        shutterButton.text = "FACE FOCUS…"
        mainHandler.post(poll)
    }

    /**
     * Repeat one failed flash AF request once with a fresh CameraX AF trigger.
     * The retry is shorter than the initial low-light window and is cancelled
     * when the camera, request, or Activity is no longer current.
     */
    private fun retryFlashAutofocusOnce(
        activeCamera: Camera,
        focusId: Int,
        focusAction: FocusMeteringAction,
        captureAction: () -> Unit
    ) {
        val requestIsActive = camera === activeCamera && focusId == focusRequestId
        val activityIsActive = !isFinishing && !isDestroyed &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        if (!FlashFocusPolicy.shouldRetryUnsuccessfulFocus(
                attemptNumber = 1,
                cameraStillActive = requestIsActive,
                activityActive = activityIsActive
            )
        ) {
            photoCaptureInProgress = false
            return
        }

        var completed = false
        var retryFocusAttemptActive = true
        var timeout: Runnable? = null
        fun finish(successful: Boolean) {
            if (completed) return
            completed = true
            retryFocusAttemptActive = false
            timeout?.let(mainHandler::removeCallbacks)
            if (!FlashFocusPolicy.canRunScheduledCapture(
                    cameraStillActive = camera === activeCamera,
                    focusRequestStillCurrent = focusId == focusRequestId,
                    activityActive = !isFinishing && !isDestroyed &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                )
            ) {
                photoCaptureInProgress = false
                return
            }
            latestFlashFocusDiagnostic = FlashFocusPolicy.focusOutcomeLabel(attempted = true, confirmed = successful, retried = true)
            if (successful) {
                mainHandler.postDelayed({
                    if (FlashFocusPolicy.canRunScheduledCapture(
                            cameraStillActive = camera === activeCamera,
                            focusRequestStillCurrent = focusId == focusRequestId,
                            activityActive = !isFinishing && !isDestroyed &&
                                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                        )
                    ) captureAction() else photoCaptureInProgress = false
                }, FlashFocusPolicy.POST_FOCUS_SETTLE_MS)
            } else {
                val focusPositionAgeMs = if (latestCameraLensFocusDistanceAtMs > 0L) {
                    SystemClock.elapsedRealtime() - latestCameraLensFocusDistanceAtMs
                } else {
                    Long.MAX_VALUE
                }
                val nearCloseLimit = FlashFocusPolicy.isNearCloseFocusLimit(
                    latestCameraLensFocusDistanceDiopters,
                    cameraMinimumFocusDistanceDiopters,
                    focusPositionAgeMs
                )
                toast(
                    if (nearCloseLimit) {
                        "Focus was not confirmed near the lens's close-focus limit. Move the subject slightly farther away; capturing anyway."
                    } else {
                        "Focus still could not be confirmed after retry. Hold steady and tap your subject to focus; capturing anyway."
                    }
                )
                captureAction()
            }
        }

        shutterButton.text = "FOCUS RETRY…"
        timeout = Runnable { finish(false) }
        mainHandler.postDelayed(timeout!!, FlashFocusPolicy.FOCUS_RETRY_TIMEOUT_MS)
        focusWithUserPriority(
            activeCamera,
            focusAction,
            focusId,
            shouldContinue = {
                FlashFocusPolicy.canContinueFocusAttempt(
                    attemptStillActive = retryFocusAttemptActive,
                    cameraStillActive = camera === activeCamera && focusId == focusRequestId,
                    activityActive = !isFinishing && !isDestroyed &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                )
            }
        ) { successful ->
            finish(successful)
        }
    }

    private fun createFlashFocusAction(x: Float, y: Float): FocusMeteringAction? {
        if (previewView.width <= 0 || previewView.height <= 0) return null
        val targetX = x.coerceIn(0f, previewView.width.toFloat())
        val targetY = y.coerceIn(0f, previewView.height.toFloat())
        val point = previewView.meteringPointFactory.createPoint(targetX, targetY)
        return FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(
            FlashFocusPolicy.FLASH_AF_AUTO_CANCEL_MS,
            TimeUnit.MILLISECONDS
        ).build()
    }

    /**
     * Briefly illuminates a dark, static rear-camera scene before flash autofocus.
     * The torch is switched off before the still capture so the normal flash
     * exposure remains responsible for the final illumination.
     */
    private fun stopFlashFocusAssist(onStopped: ((Boolean) -> Unit)? = null) {
        flashFocusAssistGeneration++
        val stopGeneration = flashFocusAssistGeneration
        flashFocusAssistOffRunnable?.let(mainHandler::removeCallbacks)
        flashFocusAssistOffRunnable = null
        val previousAssistCamera = flashFocusAssistCamera
        // If the old camera session failed to confirm torch-off, retry against
        // the currently bound camera after a resume/rebind. Otherwise, a
        // transient background failure could permanently block flash captures.
        val assistCamera = previousAssistCamera ?: if (
            FlashFocusAssistPolicy.shouldRequestTorchOff(
                assistCameraAvailable = false,
                torchOffConfirmed = flashFocusAssistTorchOffConfirmed
            )
        ) camera else null
        flashFocusAssistCamera = null
        if (assistCamera == null) {
            onStopped?.invoke(flashFocusAssistTorchOffConfirmed)
            return
        }

        val offFuture = try {
            assistCamera.cameraControl.enableTorch(false)
        } catch (_: Exception) {
            if (stopGeneration == flashFocusAssistGeneration) {
                flashFocusAssistTorchOffConfirmed = false
            }
            // Make one cleanup attempt, but never fire the flash on an unconfirmed hand-off.
            runCatching { assistCamera.cameraControl.enableTorch(false) }
            onStopped?.invoke(false)
            return
        }
        var completed = false
        val timeout = Runnable {
            if (!completed) {
                completed = true
                if (stopGeneration == flashFocusAssistGeneration) {
                    flashFocusAssistTorchOffConfirmed = false
                }
                runCatching { assistCamera.cameraControl.enableTorch(false) }
                onStopped?.invoke(false)
            }
        }
        mainHandler.postDelayed(timeout, FlashFocusAssistPolicy.TORCH_DISABLE_TIMEOUT_MS)
        offFuture.addListener({
            if (!completed) {
                completed = true
                mainHandler.removeCallbacks(timeout)
                val disableSucceeded = runCatching {
                    offFuture.get()
                    true
                }.getOrDefault(false)
                val mayCapture = FlashFocusAssistPolicy.shouldContinueWithFlashCapture(
                    torchOffRequestSucceeded = disableSucceeded,
                    timedOut = false
                )
                if (mayCapture) {
                    // Keep the shared state unconfirmed until the full LED/camera
                    // hand-off interval has elapsed. This also covers timer-driven
                    // shutdowns where no capture callback is waiting yet.
                    mainHandler.postDelayed(
                        {
                            val stillCurrent = stopGeneration == flashFocusAssistGeneration
                            if (stillCurrent) flashFocusAssistTorchOffConfirmed = true
                            onStopped?.invoke(stillCurrent)
                        },
                        FlashFocusAssistPolicy.TORCH_OFF_SETTLE_MS
                    )
                } else {
                    if (stopGeneration == flashFocusAssistGeneration) {
                        flashFocusAssistTorchOffConfirmed = false
                    }
                    runCatching { assistCamera.cameraControl.enableTorch(false) }
                    onStopped?.invoke(false)
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun startFlashFocusAssist(
        activeCamera: Camera,
        focusId: Int,
        sceneReading: OfflineSceneReading?,
        sceneReadingAgeMs: Long,
        onReady: () -> Unit
    ) {
        if (!FlashFocusAssistPolicy.shouldUseTemporaryAssist(
                flashEnabled = flashOn,
                rearCamera = !frontCamera,
                photoMode = !videoMode,
                proCameraActive = proCameraActive,
                flashUnitAvailable = activeCamera.cameraInfo.hasFlashUnit(),
                meteredAutofocusSupported = flashMeteredAutofocusSupported,
                sceneReading = sceneReading,
                readingAgeMs = sceneReadingAgeMs
            )
        ) {
            onReady()
            return
        }

        // Clear any previous pulse before creating a new, independently bounded one.
        stopFlashFocusAssist()
        val generation = ++flashFocusAssistGeneration
        flashFocusAssistCamera = activeCamera
        // Treat the LED as potentially on from the moment its enable request is issued.
        flashFocusAssistTorchOffConfirmed = false
        var continuationStarted = false
        var enableTimeout: Runnable? = null

        fun requestIsCurrent(): Boolean =
            generation == flashFocusAssistGeneration &&
                camera === activeCamera &&
                focusId == focusRequestId &&
                !isFinishing && !isDestroyed &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)

        fun abortPendingCapture() {
            if (camera === activeCamera && focusId == focusRequestId) {
                photoCaptureInProgress = false
                if (!isFinishing && !isDestroyed && ::shutterButton.isInitialized) {
                    shutterButton.isEnabled = true
                    shutterButton.text = ""
                }
            }
        }

        fun continueToAutofocus(assistEnabled: Boolean) {
            if (continuationStarted) {
                // A torch-enable future may complete after its timeout fallback.
                // Invalidate any earlier off confirmation and track another off
                // request on the still-active camera before flash capture proceeds.
                if (FlashFocusAssistPolicy.shouldReassertTorchOffAfterLateEnable(
                        enableSucceeded = assistEnabled,
                        cameraStillActive = camera === activeCamera
                    )
                ) {
                    flashFocusAssistTorchOffConfirmed = false
                    stopFlashFocusAssist()
                } else if (assistEnabled) {
                    runCatching { activeCamera.cameraControl.enableTorch(false) }
                }
                return
            }
            continuationStarted = true
            enableTimeout?.let(mainHandler::removeCallbacks)
            enableTimeout = null

            if (generation != flashFocusAssistGeneration) {
                if (assistEnabled) {
                    runCatching { activeCamera.cameraControl.enableTorch(false) }
                }
                abortPendingCapture()
                return
            }
            if (!requestIsCurrent()) {
                stopFlashFocusAssist()
                abortPendingCapture()
                return
            }
            if (!assistEnabled) {
                stopFlashFocusAssist()
                onReady()
                return
            }

            val turnOff = Runnable {
                if (generation == flashFocusAssistGeneration &&
                    flashFocusAssistCamera === activeCamera
                ) {
                    stopFlashFocusAssist()
                }
            }
            flashFocusAssistOffRunnable = turnOff
            mainHandler.postDelayed(
                turnOff,
                FlashFocusAssistPolicy.MAX_ILLUMINATION_MS
            )
            mainHandler.postDelayed({
                if (requestIsCurrent()) {
                    onReady()
                } else {
                    stopFlashFocusAssist()
                    abortPendingCapture()
                }
            }, FlashFocusAssistPolicy.STABILIZATION_MS)
        }

        val torchFuture = try {
            activeCamera.cameraControl.enableTorch(true)
        } catch (_: Exception) {
            continueToAutofocus(false)
            return
        }

        val timeout = Runnable {
            if (!continuationStarted && generation == flashFocusAssistGeneration) {
                // Never hold the shutter waiting indefinitely for a torch callback.
                continueToAutofocus(false)
            }
        }
        enableTimeout = timeout
        mainHandler.postDelayed(timeout, FlashFocusAssistPolicy.TORCH_ENABLE_TIMEOUT_MS)

        torchFuture.addListener({
            val enabled = runCatching {
                torchFuture.get()
                true
            }.getOrDefault(false)

            if (generation != flashFocusAssistGeneration) {
                if (FlashFocusAssistPolicy.shouldReassertTorchOffAfterLateEnable(
                        enableSucceeded = enabled,
                        cameraStillActive = camera === activeCamera
                    )
                ) {
                    // The old enable request won a race with shutdown. Do not
                    // retain a stale "off confirmed" value from the earlier future.
                    flashFocusAssistTorchOffConfirmed = false
                    stopFlashFocusAssist()
                } else if (enabled) {
                    runCatching { activeCamera.cameraControl.enableTorch(false) }
                }
                if (!continuationStarted) abortPendingCapture()
            } else {
                continueToAutofocus(enabled)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun captureAfterFlashAutofocus(captureAction: () -> Unit) {
        fun captureWithAfSnapshot() {
            stopFlashFocusAssist { torchOffConfirmed ->
                if (!FlashFocusAssistPolicy.shouldContinueWithFlashCapture(
                        torchOffRequestSucceeded = torchOffConfirmed,
                        timedOut = false
                    )
                ) {
                    // Do not fire the camera flash while the temporary AF-assist
                    // LED may still be on. A failed torch hand-off can otherwise
                    // add unintended continuous light to the flash exposure.
                    photoCaptureInProgress = false
                    if (!isFinishing && !isDestroyed && ::shutterButton.isInitialized) {
                        shutterButton.isEnabled = true
                        shutterButton.text = ""
                    }
                    toast("Focus-assist light could not be confirmed off. Photo cancelled to protect flash exposure.")
                } else {
                    val now = SystemClock.elapsedRealtime()
                    val stateAgeMs = if (latestCameraAfStateAtMs > 0L) {
                        now - latestCameraAfStateAtMs
                    } else {
                        Long.MAX_VALUE
                    }
                    latestFlashCameraAfDiagnostic = FlashFocusPolicy.cameraAfStateDiagnostic(
                        latestCameraAfState,
                        latestCameraAfMode,
                        stateAgeMs
                    )
                    val lensFocusAgeMs = if (latestCameraLensFocusDistanceAtMs > 0L) {
                        now - latestCameraLensFocusDistanceAtMs
                    } else {
                        Long.MAX_VALUE
                    }
                    latestFlashLensFocusDiagnostic = FlashFocusPolicy.lensFocusDistanceDiagnostic(
                        latestCameraLensFocusDistanceDiopters,
                        cameraMinimumFocusDistanceDiopters,
                        lensFocusAgeMs
                    )
                    captureAction()
                }
            }
        }

        val activeCamera = camera
        if (activeCamera == null || !FlashFocusPolicy.shouldRunPreCaptureFocus(
                flashEnabled = flashOn,
                rearCamera = !frontCamera,
                photoMode = !videoMode,
                proCameraActive = proCameraActive
            ) || previewView.width <= 0 || previewView.height <= 0
        ) {
            latestFlashFocusDiagnostic = FlashFocusPolicy.focusOutcomeLabel(attempted = false, confirmed = false, retried = false)
            latestFlashFocusTargetDiagnostic = FlashFocusPolicy.focusTargetDiagnostic(
                preflightUsed = false,
                targetAvailable = false,
                faceAutofocus = false,
                recentTapFocus = false
            )
            captureWithAfSnapshot()
            return
        }
        if (!flashMeteredAutofocusSupported) {
            // CameraX may report focus success when the camera has no AF support.
            // Do not label that no-op result as a confirmed autofocus lock.
            latestFlashFocusDiagnostic = FlashFocusPolicy.focusOutcomeLabel(
                attempted = false,
                confirmed = false,
                retried = false,
                meteredAutofocusSupported = false
            )
            latestFlashFocusTargetDiagnostic = FlashFocusPolicy.focusTargetDiagnostic(
                preflightUsed = false,
                targetAvailable = false,
                faceAutofocus = false,
                recentTapFocus = false
            )
            toast("AF metering is not available on this camera. Capturing without the AF preflight.")
            captureWithAfSnapshot()
            return
        }

        val now = SystemClock.elapsedRealtime()
        val useRecentTap = FlashFocusPolicy.shouldUseRecentTapFocus(
            nowElapsedMs = now,
            lastTapElapsedMs = lastUserFocusAtMs
        )
        val faceAfAlreadyActive = FlashFocusPolicy.shouldUseAppliedFaceAf(
            faceRegionApplied = appliedAiFaceMeteringRegion != null &&
                aiDirectorEnabled && !proCameraActive,
            faceAfSupported = aiFaceAfMeteringSupported,
            continuousAfActive = latestCameraAfMode ==
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            recentTapFocus = useRecentTap
        )
        val focusId = ++focusRequestId
        val sceneReadingAgeMs = SystemClock.elapsedRealtime() - latestAiSceneReadingAtMs
        val focusTimeoutMs = FlashFocusPolicy.focusTimeoutMs(
            latestAiSceneReading,
            readingAgeMs = sceneReadingAgeMs
        )
        if (faceAfAlreadyActive) {
            latestFlashFocusTargetDiagnostic = FlashFocusPolicy.focusTargetDiagnostic(
                preflightUsed = true,
                targetAvailable = true,
                faceAutofocus = true,
                recentTapFocus = false
            )
            startFlashFocusAssist(activeCamera, focusId, latestAiSceneReading, sceneReadingAgeMs) {
                waitForAppliedFaceAutofocus(
                    activeCamera, focusId, focusTimeoutMs, ::captureWithAfSnapshot
                )
            }
            return
        }

        val targetX = if (useRecentTap) {
            lastUserFocusXFraction * previewView.width
        } else previewView.width * 0.5f
        val targetY = if (useRecentTap) {
            lastUserFocusYFraction * previewView.height
        } else previewView.height * 0.5f
        val focusAction = createFlashFocusAction(targetX, targetY)
        latestFlashFocusTargetDiagnostic = FlashFocusPolicy.focusTargetDiagnostic(
            preflightUsed = true,
            targetAvailable = focusAction != null,
            faceAutofocus = false,
            recentTapFocus = useRecentTap
        )
        if (focusAction == null) {
            latestFlashFocusDiagnostic = FlashFocusPolicy.focusOutcomeLabel(attempted = false, confirmed = false, retried = false)
            latestFlashFocusTargetDiagnostic = FlashFocusPolicy.focusTargetDiagnostic(
                preflightUsed = false,
                targetAvailable = false,
                faceAutofocus = false,
                recentTapFocus = useRecentTap
            )
            captureWithAfSnapshot()
            return
        }
        var completed = false
        var initialFocusAttemptActive = true
        var timeout: Runnable? = null

        fun continueCapture(focusSuccessful: Boolean) {
            if (completed) return
            completed = true
            initialFocusAttemptActive = false
            timeout?.let(mainHandler::removeCallbacks)
            if (!FlashFocusPolicy.canRunScheduledCapture(
                    cameraStillActive = camera === activeCamera,
                    focusRequestStillCurrent = focusId == focusRequestId,
                    activityActive = !isFinishing && !isDestroyed &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                )
            ) {
                photoCaptureInProgress = false
                return
            }
            if (focusSuccessful) {
                latestFlashFocusDiagnostic = FlashFocusPolicy.focusOutcomeLabel(attempted = true, confirmed = true, retried = false)
                // CameraX's AF/AE future has completed. Give the lens and
                // metering loop a short settling window before firing flash,
                // reducing the chance of capturing during the final transition.
                // A newer tap-to-focus or foreground transition cancels this pending shot.
                mainHandler.postDelayed({
                    if (FlashFocusPolicy.canRunScheduledCapture(
                            cameraStillActive = camera === activeCamera,
                            focusRequestStillCurrent = focusId == focusRequestId,
                            activityActive = !isFinishing && !isDestroyed &&
                                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                        )
                    ) {
                        captureWithAfSnapshot()
                    } else {
                        photoCaptureInProgress = false
                    }
                }, FlashFocusPolicy.POST_FOCUS_SETTLE_MS)
                return
            }
            // A single fresh AF trigger may recover from a transient first miss.
            retryFlashAutofocusOnce(activeCamera, focusId, focusAction, ::captureWithAfSnapshot)
        }

        startFlashFocusAssist(activeCamera, focusId, latestAiSceneReading, sceneReadingAgeMs) {
            shutterButton.text = "FOCUS…"
            timeout = Runnable { continueCapture(false) }
            mainHandler.postDelayed(timeout!!, focusTimeoutMs)
            focusWithUserPriority(
                activeCamera,
                focusAction,
                focusId,
                shouldContinue = {
                    FlashFocusPolicy.canContinueFocusAttempt(
                        attemptStillActive = initialFocusAttemptActive,
                        cameraStillActive = camera === activeCamera && focusId == focusRequestId,
                        activityActive = !isFinishing && !isDestroyed &&
                            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                    )
                }
            ) { successful ->
                continueCapture(successful)
            }
        }
    }

    private fun beginFlashStillMetadataTracking(): Long =
        synchronized(flashStillMetadataLock) {
            val id = ++nextFlashStillMetadataId
            completedFlashStillMetadataId = 0L
            latestFlashStillCamera2Metadata = "CAMERA2 STILL RESULT NOT REPORTED"
            latestFlashStillSensorSensitivity = null
            latestFlashStillExposureTimeNs = null
            flashStillMetadataLatch = CountDownLatch(1)
            activeFlashStillMetadataId = id
            id
        }

    /**
     * Wait briefly for the matching Camera2 still result on the storage worker.
     * CameraX may publish the saved JPEG before the interop session callback is
     * delivered; clearing the tracking ID immediately would discard valid data.
     */
    private fun awaitFlashStillMetadataTracking(
        id: Long,
        timeoutMs: Long = FlashStillMetadataAwaitPolicy.RESULT_TIMEOUT_MS
    ): FlashStillMetadataReadback {
        if (id <= 0L) {
            return FlashStillMetadataReadback(
                "CAMERA2 STILL RESULT NOT REQUESTED", null, null
            )
        }

        val latch = synchronized(flashStillMetadataLock) {
            if (FlashStillMetadataAwaitPolicy.shouldAwait(
                    captureId = id,
                    activeCaptureId = activeFlashStillMetadataId,
                    completedCaptureId = completedFlashStillMetadataId
                )
            ) flashStillMetadataLatch else null
        }
        if (latch != null) {
            try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        return synchronized(flashStillMetadataLock) {
            val completed = completedFlashStillMetadataId == id
            val readback = FlashStillMetadataReadback(
                diagnostic = if (completed) {
                    latestFlashStillCamera2Metadata
                } else {
                    "CAMERA2 STILL RESULT NOT REPORTED"
                },
                sensorSensitivity = if (completed) latestFlashStillSensorSensitivity else null,
                exposureTimeNs = if (completed) latestFlashStillExposureTimeNs else null
            )
            if (activeFlashStillMetadataId == id) {
                activeFlashStillMetadataId = 0L
                flashStillMetadataLatch = null
            }
            readback
        }
    }

    private fun cancelFlashStillMetadataTracking(id: Long) {
        synchronized(flashStillMetadataLock) {
            if (id > 0L && activeFlashStillMetadataId == id) {
                activeFlashStillMetadataId = 0L
                flashStillMetadataLatch?.countDown()
                flashStillMetadataLatch = null
            }
        }
    }

    private fun captureOrRecord() {
        if (videoMode && highSpeedController != null && timerRunnable == null) {
            if (highSpeedRecordingActive) {
                stopHighSpeedRecording()
            } else {
                toast("120 FPS recording is still starting. Please wait.")
            }
            return
        }
        // While a video is already recording, the shutter must stop it immediately.
        // The self-timer applies only to starting a capture, never to stopping a recording.
        if (videoMode && recording != null && timerRunnable == null) {
            timerTriggered = false
            shutterButton.isEnabled = false
            shutterButton.text = "…"
            recordingStopRequested = true
            recording?.stop()
            return
        }
        if (timerRunnable != null) {
            timerRunnable?.let { mainHandler.removeCallbacks(it) }
            timerRunnable = null
            shutterButton.isEnabled = true
            shutterButton.text = ""
            toast(if (videoMode) "Video countdown cancelled" else "Photo timer cancelled")
            return
        }
        if (selectedTimerSeconds > 0 && !timerTriggered) {
            timerRemaining = selectedTimerSeconds
            shutterButton.isEnabled = false
            shutterButton.text = timerRemaining.toString()
            val tick = object : Runnable {
                override fun run() {
                    timerRemaining--
                    if (timerRemaining > 0) {
                        shutterButton.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        shutterButton.text = timerRemaining.toString()
                        mainHandler.postDelayed(this, 1000L)
                    } else {
                        timerRunnable = null
                        shutterButton.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
                        timerTriggered = true
                        shutterButton.isEnabled = true
                        shutterButton.text = ""
                        captureOrRecord()
                    }
                }
            }
            timerRunnable = tick
            mainHandler.postDelayed(tick, 1000L)
            return
        }
        // The countdown has completed; allow the action to proceed exactly once.
        timerTriggered = false
        if (videoMode) {
            if (recording != null) {
                shutterButton.isEnabled = false
                shutterButton.text = "…"
                recordingStopRequested = true
                recording?.stop()
                return
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                pendingVideoStart = true
                permissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                return
            }
            if (!VideoCaptureReadiness.canStartRecording(videoMode, camera != null, videoCaptureBound, cameraBindingInProgress)) {
                pendingVideoStartAfterCameraReady = true
                if (!cameraBindingInProgress) startCamera()
                toast("Video camera is still preparing. Please wait.")
                return
            }
            val retryAttemptForThisStart = pendingVideoStartRetry
            pendingVideoStartRetry = false
            val name = "FusionCam_${stamp()}.mp4"
            val requestedVideoQuality = selectedVideoQuality
            val requestedVideoResolution = selectedVideoExpectedResolution
            val requestedVideoFrameRate = selectedVideoFps.takeIf { it > 0 }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FusionCam")
            }
            val externalVideoFile = try {
                if (StorageDestination.mode(this) == StorageDestination.MODE_EXTERNAL) {
                    createExternalStagingFile(name)
                } else null
            } catch (e: Exception) {
                toast("Could not prepare external-storage recovery file: ${e.message ?: "storage unavailable"}")
                return
            }
            val pending = try {
                val recorder = videoCapture?.output
                    ?: throw IllegalStateException("Video capture is not ready. Please wait for the camera preview.")
                if (externalVideoFile != null) {
                    recorder.prepareRecording(this, FileOutputOptions.Builder(externalVideoFile).build())
                        .withAudioEnabled()
                } else {
                    val output = MediaStoreOutputOptions.Builder(
                        contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    ).setContentValues(values).build()
                    recorder.prepareRecording(this, output).withAudioEnabled()
                }
            } catch (e: Exception) {
                pendingVideoStart = false
                // This staging file never became a recording. Do not leave an
                // empty, unrecoverable item in the pending-captures directory.
                externalVideoFile?.delete()
                shutterButton.isEnabled = true
                shutterButton.text = ""
                toast("Could not prepare video: ${e.message ?: "camera unavailable"}")
                return
            }
            try {
                recordingStartReceived = false
                recordingStopRequested = false
                recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
                // Ignore non-finalization events once this screen has been destroyed.
                // Finalize still runs its resource cleanup in the branch below.
                if ((isFinishing || isDestroyed) && event !is VideoRecordEvent.Finalize) return@start
                if (event is VideoRecordEvent.Start) {
                    recordingStartReceived = true
                    recordingPaused = false
                    videoPauseButton.isEnabled = true
                    videoPauseButton.alpha = 1f
                    videoPauseButton.text = "Ⅱ  PAUSE"
                    recordingStatsLabel.text = "RECORDING · MP4"
                    recordingStartedAt = android.os.SystemClock.elapsedRealtime()
                    recordedDurationNanos = 0L
                    shutterButton.text = "■ 00:00"
                    setRecordingVisual(true)
                    camera?.cameraControl?.enableTorch(flashOn)
                    val tick = object : Runnable {
                        override fun run() {
                            if (recording == null) return
                            val elapsed = (recordedDurationNanos / 1_000_000_000L).coerceAtLeast(0L)
                            val minutes = elapsed / 60L
                            val seconds = elapsed % 60L
                            shutterButton.text = "■ %02d:%02d".format(Locale.US, minutes, seconds)
                            mainHandler.postDelayed(this, 1000L)
                        }
                    }
                    recordingTimerRunnable = tick
                    mainHandler.post(tick)
                } else if (event is VideoRecordEvent.Status) {
                    val stats = event.recordingStats
                    val bytes = android.text.format.Formatter.formatShortFileSize(this, stats.numBytesRecorded)
                    recordedDurationNanos = stats.recordedDurationNanos
                    val seconds = stats.recordedDurationNanos / 1_000_000_000L
                    recordingStatsLabel.text = "${if (recordingPaused) "PAUSED" else "REC"} · $bytes · ${seconds}s"
                } else if (event is VideoRecordEvent.Pause) {
                    recordingPaused = true
                    videoPauseButton.text = "▶  RESUME"
                    recordingStatsLabel.text = "PAUSED"
                } else if (event is VideoRecordEvent.Resume) {
                    recordingPaused = false
                    videoPauseButton.text = "Ⅱ  PAUSE"
                } else if (event is VideoRecordEvent.Finalize) {
                    recordingTimerRunnable?.let { mainHandler.removeCallbacks(it) }
                    recordingTimerRunnable = null
                    camera?.cameraControl?.enableTorch(videoMode && flashOn)
                    val attemptHadStarted = recordingStartReceived
                    val stopWasRequested = recordingStopRequested
                    val recoverableStartupFailure =
                        event.error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE ||
                            event.error == VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED ||
                            event.error == VideoRecordEvent.Finalize.ERROR_RECORDER_ERROR ||
                            event.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA
                    val retryStartupFailure = event.hasError() &&
                        !isFinishing && !isDestroyed &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                        VideoStartupRetryPolicy.shouldRetry(
                            recordingStarted = attemptHadStarted,
                            stopRequested = stopWasRequested,
                            retryAlreadyAttempted = retryAttemptForThisStart,
                            recoverableStartupFailure = recoverableStartupFailure
                        )
                    recordingStartReceived = false
                    recordingStopRequested = false
                    recording = null
                    recordingPaused = false
                    recordedDurationNanos = 0L
                    // CameraX may deliver Finalize after Activity destruction.
                    // Complete recording/file cleanup above, but never touch stale views.
                    if (isFinishing || isDestroyed) {
                        if (event.hasError()) {
                            externalVideoFile?.delete()
                            event.outputResults.outputUri.takeIf { it != Uri.EMPTY }?.let { failedUri ->
                                runCatching { contentResolver.delete(failedUri, null, null) }
                            }
                        }
                        return@start
                    }
                    videoPauseButton.isEnabled = false
                    videoPauseButton.alpha = 0.45f
                    videoPauseButton.text = "Ⅱ  PAUSE"
                    recordingStatsLabel.text = if (!event.hasError()) "SAVED · MP4" else "RECORDING ERROR"
                    shutterButton.isEnabled = true
                    shutterButton.text = ""
                    setRecordingVisual(false)
                    if (!event.hasError()) {
                        verifyAndSaveVideoOutput(
                            externalVideoFile = externalVideoFile,
                            outputUri = event.outputResults.outputUri,
                            displayName = name,
                            requestedQuality = requestedVideoQuality,
                            requestedResolution = requestedVideoResolution,
                            requestedFrameRate = requestedVideoFrameRate
                        )
                    } else {
                        externalVideoFile?.delete()
                        event.outputResults.outputUri.takeIf { it != Uri.EMPTY }?.let { failedUri ->
                            runCatching { contentResolver.delete(failedUri, null, null) }
                        }
                        if (retryStartupFailure) {
                            val switchingToAutoBitrate = selectedBitrateMode != 0
                            if (switchingToAutoBitrate) {
                                selectedBitrateMode = 0
                                persistUserSettings()
                                updateVideoBitrateLabel()
                            }
                            // A pre-start encoder/source failure can be transient
                            // on first use. Rebind the camera and retry exactly once.
                            pendingVideoStartRetry = true
                            timerTriggered = true
                            pendingVideoStartAfterCameraReady = true
                            recordingStatsLabel.text = if (switchingToAutoBitrate) {
                                "RETRYING · AUTO BITRATE"
                            } else {
                                "RETRYING · CAMERA RESET"
                            }
                            toast(
                                if (switchingToAutoBitrate) {
                                    "Video could not initialize at the selected bitrate. Reconnecting and retrying once with Auto bitrate."
                                } else {
                                    "Video did not initialize. Reconnecting the camera and retrying once."
                                }
                            )
                            startCamera()
                            return@start
                        }
                        val cause = event.cause?.message?.takeIf { it.isNotBlank() }
                            ?.let { " · $it" }.orEmpty()
                        toast("Video failed · ${videoRecordingErrorDescription(event.error)} (${event.error})$cause")
                    }
                    // If the user returned while finalization was pending, resume the preview now.
                    if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                        hasCameraPermission() && !isFinishing && !isDestroyed
                    ) startCamera()
                }
                }
            } catch (e: Exception) {
                recording = null
                recordingStartReceived = false
                recordingStopRequested = false
                pendingVideoStart = false
                // start() failed before a recording was established, so this
                // partial staging output is not a recoverable capture.
                externalVideoFile?.delete()
                shutterButton.isEnabled = true
                shutterButton.text = ""
                setRecordingVisual(false)
                camera?.cameraControl?.enableTorch(videoMode && flashOn)
                toast("Could not start video: ${e.message ?: "recording unavailable"}")
            }
        } else {
            timerTriggered = false
            if (photoCaptureInProgress) return
            val capture = imageCapture
            if (capture == null) {
                toast("Camera is still preparing. Please try again.")
                return
            }
            photoCaptureInProgress = true
            shutterButton.isEnabled = false
            shutterButton.text = "…"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "FusionCam_${stamp()}.jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FusionCam")
            }
            val externalPhotoFile = try {
                if (StorageDestination.mode(this) == StorageDestination.MODE_EXTERNAL) {
                    createExternalStagingFile(values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
                } else null
            } catch (e: Exception) {
                photoCaptureInProgress = false
                shutterButton.isEnabled = true
                shutterButton.text = ""
                toast("Could not prepare external-storage recovery file: ${e.message ?: "storage unavailable"}")
                return
            }
            val recoverAfterFlash = flashOn
            var flashStillMetadataId = 0L
            try {
                val output = if (externalPhotoFile != null) {
                    ImageCapture.OutputFileOptions.Builder(externalPhotoFile).build()
                } else {
                    ImageCapture.OutputFileOptions.Builder(
                        contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                    ).build()
                }
                if (selectedNightModePhotos) {
                    captureNightModeSequence(
                        capture, output, externalPhotoFile,
                        values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
                    )
                    return
                }
                if (selectedFusionHdrPhotos) {
                    captureFusionHdrSequence(
                        capture, output, externalPhotoFile, recoverAfterFlash,
                        values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
                    )
                    return
                }
                flashStillMetadataId = if (recoverAfterFlash) {
                    beginFlashStillMetadataTracking()
                } else 0L
                captureAfterFlashAutofocus {
                    capture.takePicture(output, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                        // Process the completed JPEG away from the UI and camera callback threads.
                        // The original remains untouched unless the enhanced replacement is complete.
                        val savedUri = result.savedUri
                        val flashFocusDiagnostic = latestFlashFocusDiagnostic
                        val flashFocusTargetDiagnostic = latestFlashFocusTargetDiagnostic
                        val flashCameraAfDiagnostic = latestFlashCameraAfDiagnostic
                        val flashLensFocusDiagnostic = latestFlashLensFocusDiagnostic
                        val resolver = contentResolver
                        val processingCache = cacheDir
                        // Snapshot the user's setting for this exposure; a later UI change
                        // must not alter the quality of a photo already being processed.
                        val jpegOutputQuality = selectedJpegQuality
                        // Vendor extensions and JPEG_R already contain the camera's
                        // computational result. Do not re-encode them through the SDR enhancer.
                        val preserveCameraProcessedOutput = selectedAdvancedPhotoMode != null
                        val preserveUltraHdrGainMap = selectedUltraHdrPhotos
                        try {
                            storageExecutor.execute {
                                // Wait for the matching Camera2 result away from the UI and
                                // camera callback threads, then compare it with the saved JPEG.
                                val flashStillReadback = if (recoverAfterFlash) {
                                    awaitFlashStillMetadataTracking(flashStillMetadataId)
                                } else null
                                val flashStillCamera2Diagnostic =
                                    flashStillReadback?.diagnostic ?: ""
                                // Read the still JPEG's EXIF before enhancement/re-encoding.
                                // Preview sensor values are not a substitute for the actual
                                // exposure used by the flash photo.
                                val flashCaptureReadout = if (recoverAfterFlash) {
                                    runCatching {
                                        val stillExposure = if (externalPhotoFile != null) {
                                            StillCaptureExposure.fromFile(externalPhotoFile)
                                        } else {
                                            savedUri?.let { StillCaptureExposure.fromUri(resolver, it) }
                                        }
                                        val exposureReport = stillExposure?.format() ?: "STILL EXPOSURE METADATA NOT REPORTED"
                                        val exposureVerification = FlashStillExposureVerification.format(
                                            camera2Iso = flashStillReadback?.sensorSensitivity,
                                            camera2ExposureTimeNs = flashStillReadback?.exposureTimeNs,
                                            savedExposure = stillExposure
                                        )
                                        "$exposureReport · $exposureVerification · $flashStillCamera2Diagnostic · $flashFocusDiagnostic · TARGET $flashFocusTargetDiagnostic · $flashCameraAfDiagnostic · $flashLensFocusDiagnostic"
                                    }.getOrDefault("STILL EXPOSURE METADATA UNAVAILABLE · $flashStillCamera2Diagnostic · $flashFocusDiagnostic · TARGET $flashFocusTargetDiagnostic · $flashCameraAfDiagnostic · $flashLensFocusDiagnostic")
                                } else null
                                val enhanced = if (preserveCameraProcessedOutput || preserveUltraHdrGainMap) {
                                    false
                                } else try {
                                    when {
                                        externalPhotoFile != null ->
                                            GeneralPhotoProcessor.processFileInPlace(
                                                externalPhotoFile, processingCache, jpegOutputQuality
                                            )
                                        savedUri != null ->
                                            GeneralPhotoProcessor.processUriInPlace(
                                                resolver, savedUri, processingCache, jpegOutputQuality
                                            )
                                        else -> false
                                    }
                                } catch (_: Exception) {
                                    false
                                }
                                runOnUiThread {
                                    if (flashCaptureReadout != null) {
                                        recentFlashCaptureReadouts =
                                            (listOf(flashCaptureReadout) + recentFlashCaptureReadouts).take(2)
                                        updateSensorReadoutLabel()
                                    }
                                    photoCaptureInProgress = false
                                    if (isFinishing || isDestroyed) return@runOnUiThread
                                    shutterButton.isEnabled = true
                                    shutterButton.text = ""
                                    if (externalPhotoFile != null) {
                                        copyExternalCaptureAsync(
                                            externalPhotoFile, "Pictures/FusionCam",
                                            values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME), "image/jpeg",
                                            when {
                                                preserveUltraHdrGainMap -> "Ultra HDR photo saved to selected external storage"
                                                preserveCameraProcessedOutput -> "Camera-processed photo saved to selected external storage"
                                                enhanced -> "Enhanced photo saved to selected external storage"
                                                else -> "Photo saved; original preserved (enhancement skipped)"
                                            },
                                            "Photo captured, but external storage copy failed; a recovery copy remains in FusionCam's private storage."
                                        )
                                    } else {
                                        toast(when {
                                            preserveUltraHdrGainMap -> "Ultra HDR photo saved to Pictures/FusionCam"
                                            preserveCameraProcessedOutput -> "Camera-processed photo saved to Pictures/FusionCam"
                                            enhanced -> "Enhanced photo saved to Pictures/FusionCam"
                                            else -> "Photo saved to Pictures/FusionCam · original preserved"
                                        })
                                    }
                                    if (recoverAfterFlash) recoverPreviewAfterFlashCapture()
                                }
                            }
                        } catch (_: java.util.concurrent.RejectedExecutionException) {
                            cancelFlashStillMetadataTracking(flashStillMetadataId)
                            runOnUiThread {
                                photoCaptureInProgress = false
                                if (isFinishing || isDestroyed) return@runOnUiThread
                                shutterButton.isEnabled = true
                                shutterButton.text = ""
                                toast("Photo saved; enhancement skipped and original preserved.")
                                if (recoverAfterFlash) recoverPreviewAfterFlashCapture()
                            }
                        }
                    }
                    override fun onError(exception: ImageCaptureException) = runOnUiThread {
                        cancelFlashStillMetadataTracking(flashStillMetadataId)
                        photoCaptureInProgress = false
                        externalPhotoFile?.delete()
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        shutterButton.isEnabled = true
                        shutterButton.text = ""
                        toast("Photo failed: ${exception.message}")
                        if (recoverAfterFlash) recoverPreviewAfterFlashCapture()
                    }
                    })
                }
            } catch (exception: Exception) {
                cancelFlashStillMetadataTracking(flashStillMetadataId)
                // CameraX can reject a capture synchronously before it has a chance
                // to invoke either callback. Restore the shutter and remove any
                // empty staging file so the camera cannot remain stuck in "busy".
                photoCaptureInProgress = false
                externalPhotoFile?.delete()
                shutterButton.isEnabled = true
                shutterButton.text = ""
                toast("Could not start photo capture: ${exception.message ?: "camera unavailable"}")
                if (recoverAfterFlash) recoverPreviewAfterFlashCapture()
            }
        }
    }


    private fun updateAdvancedPhotoButton() {
        if (!::advancedPhotoButton.isInitialized) return
        if (selectedNightModePhotos) {
            advancedPhotoButton.text = "ADV PHOTO · NIGHT MODE"
            return
        }
        if (selectedFusionHdrPhotos) {
            advancedPhotoButton.text = "ADV PHOTO · FUSION HDR"
            return
        }
        if (selectedUltraHdrPhotos) {
            advancedPhotoButton.text = "ADV PHOTO · ULTRA HDR"
            return
        }
        val label = when (selectedAdvancedPhotoMode) {
            ExtensionMode.AUTO -> "AUTO"
            ExtensionMode.HDR -> "HDR"
            ExtensionMode.NIGHT -> "NIGHT"
            ExtensionMode.BOKEH -> "PORTRAIT"
            ExtensionMode.FACE_RETOUCH -> "FACE"
            else -> "STANDARD"
        }
        advancedPhotoButton.text = "ADV PHOTO · $label"
    }

    /**
     * Queries Samsung's CameraX vendor extensions on the rear camera.
     * A mode is offered only when the active device reports it available;
     * selecting one binds a dedicated extension session for preview + stills.
     */
    private fun showAdvancedPhotoOptions() {
        if (videoMode) {
            toast("Advanced photo processing is available in Photo mode.")
            return
        }
        if (frontCamera) {
            toast("Switch to the rear camera to inspect advanced photo modes.")
            return
        }
        if (proCameraActive) {
            toast("Advanced automatic photo processing is unavailable in Pro mode.")
            return
        }
        val provider = cameraProvider
        if (provider == null) {
            toast("Camera is still preparing. Try ADV PHOTO again shortly.")
            return
        }
        val cached = extensionsManager
        if (cached != null) {
            displayAdvancedPhotoOptions(cached)
            return
        }
        if (advancedPhotoProbeInProgress) return
        advancedPhotoProbeInProgress = true
        advancedPhotoButton.isEnabled = false
        advancedPhotoButton.text = "ADV PHOTO · CHECKING"
        try {
            val future = ExtensionsManager.getInstanceAsync(applicationContext, provider)
            future.addListener({
                try {
                    val manager = future.get()
                    extensionsManager = manager
                    runOnUiThread {
                        advancedPhotoProbeInProgress = false
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        advancedPhotoButton.isEnabled = true
                        updateAdvancedPhotoButton()
                        displayAdvancedPhotoOptions(manager)
                    }
                } catch (error: Exception) {
                    runOnUiThread {
                        advancedPhotoProbeInProgress = false
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        advancedPhotoButton.isEnabled = true
                        updateAdvancedPhotoButton()
                        toast("Vendor photo extensions are unavailable; FusionCam's own photo modes remain available.")
                        displayAdvancedPhotoOptions(null)
                    }
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (error: Exception) {
            advancedPhotoProbeInProgress = false
            advancedPhotoButton.isEnabled = true
            updateAdvancedPhotoButton()
            toast("Vendor photo extensions are unavailable; FusionCam's own photo modes remain available.")
            displayAdvancedPhotoOptions(null)
        }
    }

    private fun displayAdvancedPhotoOptions(manager: ExtensionsManager?) {
        if (isFinishing || isDestroyed || videoMode || frontCamera) return
        val selector = CameraSelector.DEFAULT_BACK_CAMERA
        val candidates = listOf(
            ExtensionMode.AUTO to "Automatic scene processing",
            ExtensionMode.HDR to "Vendor HDR",
            ExtensionMode.NIGHT to "Vendor Night",
            ExtensionMode.BOKEH to "Vendor Portrait / Bokeh",
            ExtensionMode.FACE_RETOUCH to "Face retouch"
        )
        val provider = cameraProvider ?: return
        // Ultra HDR support is queried from the standard rear-camera session.
        // Extension-enabled cameras can expose a different output-format set.
        val ultraHdrSupported = runCatching {
            ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR in
                ImageCapture.getImageCaptureCapabilities(provider.getCameraInfo(selector)).supportedOutputFormats
        }.getOrDefault(false)
        val exposureState = runCatching { provider.getCameraInfo(selector).exposureState }.getOrNull()
        val fusionHdrBracket = exposureState?.let { state ->
            val step = state.exposureCompensationStep.toFloat()
            val range = state.exposureCompensationRange
            FusionHdrMath.createBracket(
                exposureIndex, range.lower, range.upper, step,
                FusionHdrMath.recommendedBracketOffsetEvForScene(
                    latestAiSceneReading,
                    readingAgeMs = SystemClock.elapsedRealtime() - latestAiSceneReadingAtMs
                )
            )
        }
        val fusionHdrSupported = fusionHdrBracket != null
        val availability = candidates.map { (mode, label) ->
            val available = manager?.let {
                runCatching { it.isExtensionAvailable(selector, mode) }.getOrDefault(false)
            } ?: false
            Triple(mode, label, available)
        }
        val available = availability.filter { it.third }
        val report = buildString {
            appendLine("FUSIONCAM · ADVANCED PHOTO CAPABILITY REPORT")
            appendLine("Lens: rear camera")
            appendLine("CameraX Extensions API: " + if (manager != null) "available" else "unavailable")
            appendLine("Ultra HDR JPEG_R (standard rear camera): " + if (ultraHdrSupported) "SUPPORTED" else "NOT REPORTED")
            appendLine("FusionCam custom 3-frame exposure bracket: " + if (fusionHdrSupported) "SUPPORTED" else "NOT AVAILABLE")
            availability.forEach { (_, label, supported) ->
                appendLine("$label: ${if (supported) "SUPPORTED" else "NOT REPORTED"}")
            }
            appendLine()
            appendLine("These are manufacturer-provided processing modes. Availability does not yet prove image quality; each mode needs sample-photo validation on this A54.")
            append("FusionCam's own multi-frame HDR and Night processing are separate features and are not represented by this vendor-extension survey.")
        }
        val labels = mutableListOf("Standard · FusionCam processing")
        val chosenModes = mutableListOf<Int?>(null)
        available.forEach { (mode, label, _) ->
            labels += label
            chosenModes += mode
        }
        val nightModeChoiceIndex = labels.size
        labels += "FusionCam Night Mode · 5-frame low-light fusion"
        chosenModes += null
        val fusionHdrChoiceIndex = if (fusionHdrSupported) {
            labels += "FusionCam HDR · 3-frame custom exposure fusion"
            chosenModes += null
            labels.lastIndex
        } else -1
        val ultraHdrChoiceIndex = if (ultraHdrSupported) {
            labels += "Ultra HDR photo · JPEG_R"
            chosenModes += null
            labels.lastIndex
        } else -1
        val dialog = AlertDialog.Builder(this)
            .setTitle("ADVANCED PHOTO PROCESSING")
            .setItems(labels.toTypedArray()) { _, index ->
                selectedNightModePhotos = index == nightModeChoiceIndex
                selectedFusionHdrPhotos = index == fusionHdrChoiceIndex
                selectedUltraHdrPhotos = index == ultraHdrChoiceIndex
                selectedAdvancedPhotoMode = if (
                    selectedNightModePhotos || selectedFusionHdrPhotos || selectedUltraHdrPhotos
                ) null else chosenModes[index]
                if (selectedNightModePhotos && flashOn) {
                    flashOn = false
                    imageCapture?.flashMode = ImageCapture.FLASH_MODE_OFF
                    camera?.cameraControl?.enableTorch(false)
                }
                updateAdvancedPhotoButton()
                updateFlashButtonState()
                if (camera != null) startCamera()
                toast(when {
                    selectedNightModePhotos -> "FusionCam Night Mode selected. Five same-exposure frames will be aligned and fused offline; uncertain bursts keep the original photo."
                    selectedFusionHdrPhotos -> "Fusion HDR selected. Shutter will capture a three-frame bracket and fuse it on-device."
                    selectedUltraHdrPhotos -> "Ultra HDR JPEG_R capture selected. Original gain-map data will be preserved."
                    selectedAdvancedPhotoMode == null -> "Standard FusionCam photo processing selected."
                    else -> "Applying ${labels[index]} to the rear-camera preview and still capture."
                })
            }
            .setNeutralButton("COPY CAPABILITY REPORT", null)
            .setNegativeButton("CLOSE", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FusionCam advanced photo capabilities", report))
                toast("Advanced photo capability report copied")
            }
        }
        dialog.show()
    }

    /**
     * Captures five same-exposure JPEGs for FusionCam Night Mode.
     * The centre JPEG is saved first as a recovery original. Additional frames
     * are staged privately, and the result replaces the original only when
     * exposure metadata, alignment and full-resolution fusion all pass.
     */
    private fun captureNightModeSequence(
        capture: ImageCapture,
        firstOutput: ImageCapture.OutputFileOptions,
        externalPhotoFile: File?,
        displayName: String
    ) {
        if (flashOn || proCameraActive) {
            photoCaptureInProgress = false
            shutterButton.isEnabled = true
            shutterButton.text = ""
            toast("FusionCam Night Mode requires regular automatic photo mode with flash off.")
            return
        }
        val activeCamera = camera
        if (activeCamera == null) {
            photoCaptureInProgress = false
            shutterButton.isEnabled = true
            shutterButton.text = ""
            toast("Camera is not ready for Night Mode.")
            return
        }

        val frameCount = 5
        val token = java.util.UUID.randomUUID().toString()
        val frames = (0 until frameCount).map { index ->
            File(cacheDir, "fusioncam-night-$token-${index + 1}.jpg")
        }
        var savedUri: Uri? = null
        val awbLockRequested = nightModeAwbLockSupported
        var awbLockApplied = !awbLockRequested
        var sequenceFinishing = false
        var sequenceCompleted = false
        var sequenceTimeout: Runnable? = null
        val exposureControlWasEnabled = ::exposureSeekBar.isInitialized && exposureSeekBar.isEnabled
        val advancedButtonWasEnabled = ::advancedPhotoButton.isInitialized && advancedPhotoButton.isEnabled
        val directorButtonWasEnabled = ::aiDirectorButton.isInitialized && aiDirectorButton.isEnabled
        if (::exposureSeekBar.isInitialized) exposureSeekBar.isEnabled = false
        if (::advancedPhotoButton.isInitialized) advancedPhotoButton.isEnabled = false
        if (::aiDirectorButton.isInitialized) aiDirectorButton.isEnabled = false
        nightModeCaptureActive = true

        fun completeUi(fused: Boolean, message: String) {
            if (sequenceCompleted) return
            sequenceCompleted = true
            frames.forEach { it.delete() }
            runOnUiThread {
                photoCaptureInProgress = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                shutterButton.isEnabled = true
                shutterButton.text = ""
                if (externalPhotoFile != null && externalPhotoFile.isFile && externalPhotoFile.length() > 0L) {
                    copyExternalCaptureAsync(
                        externalPhotoFile,
                        "Pictures/FusionCam",
                        displayName,
                        "image/jpeg",
                        if (fused) {
                            "FusionCam Night Mode photo saved to selected external storage"
                        } else {
                            "Centre-exposure photo saved; Night Mode fusion was safely skipped"
                        },
                        "Photo captured, but external storage copy failed; a recovery copy remains in FusionCam's private storage."
                    )
                } else {
                    externalPhotoFile?.delete()
                    toast(message)
                }
            }
        }

        fun queueProcessing(shouldFuse: Boolean, failureMessage: String?) {
            val task = Runnable {
                var fused = false
                var detail = failureMessage ?: "Night Mode fusion could not complete."
                if (shouldFuse) {
                    fused = try {
                        if (externalPhotoFile != null) {
                            NightModeFrameProcessor.fuseFiles(frames, externalPhotoFile, cacheDir)
                        } else {
                            val uri = savedUri
                            val fusedFile = File(cacheDir, "fusioncam-night-result-$token.jpg")
                            try {
                                val rendered = NightModeFrameProcessor.fuseFiles(
                                    frames, fusedFile, cacheDir
                                )
                                rendered && uri != null &&
                                    replaceMediaStoreImageFromFile(uri, fusedFile, frames[0])
                            } finally {
                                fusedFile.delete()
                            }
                        }
                    } catch (_: Exception) {
                        false
                    } catch (_: OutOfMemoryError) {
                        false
                    }
                    detail = if (fused) {
                        "FusionCam Night Mode saved · five aligned frames fused"
                    } else {
                        "Night Mode fusion was skipped because exposure or alignment was uncertain; the original photo was kept."
                    }
                }
                completeUi(fused, detail)
            }
            try {
                storageExecutor.execute(task)
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                completeUi(false, "Photo saved; Night Mode processing could not be queued, so the original was preserved.")
            }
        }

        var controlReleaseCompleted = false
        var controlReleaseTimeout: Runnable? = null

        fun finishControlRelease(shouldFuse: Boolean, failureMessage: String?) {
            if (controlReleaseCompleted) return
            controlReleaseCompleted = true
            controlReleaseTimeout?.let(mainHandler::removeCallbacks)
            controlReleaseTimeout = null
            nightModeCaptureActive = false
            if (::exposureSeekBar.isInitialized) exposureSeekBar.isEnabled = exposureControlWasEnabled
            if (::advancedPhotoButton.isInitialized) advancedPhotoButton.isEnabled = advancedButtonWasEnabled
            if (::aiDirectorButton.isInitialized) aiDirectorButton.isEnabled = directorButtonWasEnabled
            if (camera === activeCamera && aiDirectorEnabled && !proCameraActive) {
                updateAiFaceMetering(
                    latestDetectedAiFaceRegion,
                    cameraStartRequestId,
                    aiAnalysisGeneration
                )
            }
            updateAiDirectorUi()
            queueProcessing(shouldFuse, failureMessage)
        }

        fun releaseCaptureControls(shouldFuse: Boolean, failureMessage: String?) {
            controlReleaseTimeout?.let(mainHandler::removeCallbacks)
            val timeout = Runnable {
                controlReleaseTimeout = null
                // A final best-effort unlock is issued, but we do not wait
                // forever on a camera HAL that has stopped completing futures.
                runCatching {
                    val options = CaptureRequestOptions.Builder()
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, false)
                        .apply {
                            if (awbLockRequested) {
                                setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, false)
                            }
                        }
                        .build()
                    Camera2CameraControl.from(activeCamera.cameraControl)
                        .addCaptureRequestOptions(options)
                }
                finishControlRelease(
                    false,
                    "Camera control cleanup timed out; the original centre photo was kept."
                )
            }
            controlReleaseTimeout = timeout
            mainHandler.postDelayed(timeout, 4_000L)

            val unlockFuture = runCatching {
                val options = CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, false)
                    .apply {
                        if (awbLockRequested) {
                            setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, false)
                        }
                    }
                    .build()
                Camera2CameraControl.from(activeCamera.cameraControl)
                    .addCaptureRequestOptions(options)
            }.getOrNull()

            fun restoreExposureAndContinue() {
                if (controlReleaseCompleted) return
                val restoreFuture = runCatching {
                    activeCamera.cameraControl.setExposureCompensationIndex(
                        cameraExposureCompensationIndex(activeCamera, exposureIndex)
                    )
                }.getOrNull()
                if (restoreFuture == null) {
                    finishControlRelease(
                        false,
                        "Could not restore the camera exposure after Night Mode; the original photo was kept."
                    )
                    return
                }
                restoreFuture.addListener({
                    if (controlReleaseCompleted) return@addListener
                    val restored = runCatching { restoreFuture.get() }.isSuccess
                    finishControlRelease(
                        shouldFuse && restored,
                        if (restored) failureMessage else
                            "Could not restore the camera exposure after Night Mode; the original photo was kept."
                    )
                }, ContextCompat.getMainExecutor(this))
            }

            if (unlockFuture == null) {
                restoreExposureAndContinue()
            } else {
                unlockFuture.addListener({
                    if (controlReleaseCompleted) return@addListener
                    val unlocked = runCatching { unlockFuture.get() }.isSuccess
                    if (!unlocked) {
                        finishControlRelease(
                            false,
                            "Could not release camera AE lock after Night Mode; the original photo was kept."
                        )
                    } else {
                        restoreExposureAndContinue()
                    }
                }, ContextCompat.getMainExecutor(this))
            }
        }

        fun finishSequence(shouldFuse: Boolean, failureMessage: String? = null) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                mainHandler.post { finishSequence(shouldFuse, failureMessage) }
                return
            }
            if (sequenceFinishing || sequenceCompleted) return
            sequenceFinishing = true
            sequenceTimeout?.let(mainHandler::removeCallbacks)
            sequenceTimeout = null
            releaseCaptureControls(shouldFuse, failureMessage)
        }

        fun armSequenceTimeout(message: String) {
            sequenceTimeout?.let(mainHandler::removeCallbacks)
            val timeout = Runnable {
                sequenceTimeout = null
                finishSequence(false, message)
            }
            sequenceTimeout = timeout
            mainHandler.postDelayed(timeout, 5_000L)
        }

        fun captureNextFrame(position: Int) {
            if (sequenceFinishing || sequenceCompleted) return
            if (position >= frameCount) {
                finishSequence(true)
                return
            }
            if (isFinishing || isDestroyed) {
                finishSequence(false, "Night Mode capture was interrupted; the centre photo was kept.")
                return
            }
            if (FusionHdrMath.shouldAbortBracketForMotion(
                    motionScore = latestAiSceneReading?.motionScore,
                    readingAgeMs = SystemClock.elapsedRealtime() - latestAiSceneReadingAtMs
                )
            ) {
                finishSequence(
                    false,
                    "Strong movement was detected; the centre photo was kept to avoid a ghosted Night Mode result."
                )
                return
            }

            shutterButton.text = "NIGHT ${position + 1}/$frameCount"
            armSequenceTimeout("Night Mode frame capture timed out; the centre photo was kept.")
            mainHandler.postDelayed({
                if (sequenceFinishing || sequenceCompleted) return@postDelayed
                try {
                    val options = ImageCapture.OutputFileOptions.Builder(frames[position]).build()
                    capture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                            if (!frames[position].isFile || frames[position].length() <= 0L) {
                                finishSequence(false, "Night Mode frame was empty; the centre photo was preserved.")
                            } else {
                                mainHandler.post {
                                    if (sequenceFinishing || sequenceCompleted) {
                                        frames[position].delete()
                                    } else {
                                        captureNextFrame(position + 1)
                                    }
                                }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            finishSequence(
                                false,
                                "Night Mode burst stopped; centre photo was preserved. ${exception.message ?: "Frame capture failed."}"
                            )
                        }
                    })
                } catch (error: Exception) {
                    finishSequence(
                        false,
                        "Night Mode burst stopped; centre photo was preserved. ${error.message ?: "Camera capture failed."}"
                    )
                }
            }, 120L)
        }

        fun captureCentreFrame() {
            if (isFinishing || isDestroyed) {
                finishSequence(false, "Night Mode capture was interrupted.")
                return
            }
            shutterButton.text = "NIGHT 1/$frameCount"
            armSequenceTimeout("Night Mode centre capture timed out.")
            mainHandler.postDelayed({
                try {
                    capture.takePicture(firstOutput, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                            savedUri = result.savedUri
                            try {
                                storageExecutor.execute {
                                    val copied = try {
                                        if (externalPhotoFile != null) {
                                            externalPhotoFile.copyTo(frames[0], overwrite = true)
                                            frames[0].length() > 0L
                                        } else {
                                            val uri = result.savedUri
                                            val input = uri?.let { contentResolver.openInputStream(it) }
                                            if (input == null) false else {
                                                input.use { source ->
                                                    frames[0].outputStream().use { destination ->
                                                        source.copyTo(destination)
                                                    }
                                                }
                                                frames[0].isFile && frames[0].length() > 0L
                                            }
                                        }
                                    } catch (_: Exception) {
                                        false
                                    }
                                    mainHandler.post {
                                        if (sequenceFinishing || sequenceCompleted) {
                                            frames[0].delete()
                                        } else if (copied && !awbLockApplied) {
                                            finishSequence(
                                                false,
                                                "Auto white balance lock was not confirmed; the centre photo was kept to avoid colour-shifted Night Mode fusion."
                                            )
                                        } else if (copied) {
                                            captureNextFrame(1)
                                        } else {
                                            finishSequence(false, "Could not stage the centre photo; original was preserved.")
                                        }
                                    }
                                }
                            } catch (_: java.util.concurrent.RejectedExecutionException) {
                                finishSequence(false, "Centre photo saved; Night Mode burst could not be queued.")
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            finishSequence(
                                false,
                                "Night Mode centre capture failed: ${exception.message ?: "Camera capture failed."}"
                            )
                        }
                    })
                } catch (error: Exception) {
                    finishSequence(
                        false,
                        "Could not start Night Mode capture: ${error.message ?: "Camera unavailable."}"
                    )
                }
            }, 120L)
        }

        fun beginCaptureWithAeLock() {
            armSequenceTimeout("Camera exposure lock did not respond; the centre photo was kept.")
            val lockFuture = try {
                val options = CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
                    .apply {
                        if (awbLockRequested) {
                            setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
                        }
                    }
                    .build()
                Camera2CameraControl.from(activeCamera.cameraControl)
                    .addCaptureRequestOptions(options)
            } catch (_: Exception) {
                null
            }
            if (lockFuture == null) {
                // A supported AWB lock is required for multi-frame fusion; without
                // confirmation the centre JPEG remains the safe fallback.
                awbLockApplied = !awbLockRequested
                captureCentreFrame()
            } else {
                lockFuture.addListener({
                    val lockSucceeded = runCatching { lockFuture.get() }.isSuccess
                    awbLockApplied = !awbLockRequested || lockSucceeded
                    if (sequenceFinishing || sequenceCompleted) {
                        if (lockSucceeded || awbLockRequested) {
                            runCatching {
                                val unlock = CaptureRequestOptions.Builder()
                                    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, false)
                                    .apply {
                                        if (awbLockRequested) {
                                            setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, false)
                                        }
                                    }
                                    .build()
                                Camera2CameraControl.from(activeCamera.cameraControl)
                                    .addCaptureRequestOptions(unlock)
                            }
                        }
                        return@addListener
                    }
                    captureCentreFrame()
                }, ContextCompat.getMainExecutor(this))
            }
        }

        val exposureFuture = try {
            activeCamera.cameraControl.setExposureCompensationIndex(
                cameraExposureCompensationIndex(activeCamera, exposureIndex)
            )
        } catch (error: Exception) {
            finishSequence(false, "Could not hold the selected exposure for Night Mode: ${error.message ?: "camera error"}")
            return
        }
        armSequenceTimeout("Camera exposure setup timed out; the original photo was kept.")
        exposureFuture.addListener({
            if (sequenceFinishing || sequenceCompleted) return@addListener
            if (!runCatching { exposureFuture.get() }.isSuccess) {
                finishSequence(false, "Could not apply the selected exposure for Night Mode; no burst was taken.")
            } else {
                beginCaptureWithAeLock()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * Captures a centre exposure followed by under- and over-exposed frames.
     * The first JPEG is written to the normal destination immediately so the
     * user still keeps a valid photo if bracketing or fusion later fails.
     */
    private fun captureFusionHdrSequence(
        capture: ImageCapture,
        firstOutput: ImageCapture.OutputFileOptions,
        externalPhotoFile: File?,
        recoverAfterFlash: Boolean,
        displayName: String
    ) {
        if (!FusionHdrCapturePolicy.canStart(
                proCameraActive = proCameraActive,
                flashEnabled = flashOn
            )
        ) {
            photoCaptureInProgress = false
            shutterButton.isEnabled = true
            shutterButton.text = ""
            toast(
                if (proCameraActive) {
                    "Fusion HDR requires regular automatic photo mode. Pro Camera settings remain fully manual."
                } else {
                    "Disable flash before using Fusion HDR."
                }
            )
            return
        }
        val activeCamera = camera
        val exposureState = activeCamera?.cameraInfo?.exposureState
        val range = exposureState?.exposureCompensationRange
        val stepEv = exposureState?.exposureCompensationStep?.toFloat() ?: 0f
        val bracket = if (range != null) {
            FusionHdrMath.createBracket(
                exposureIndex, range.lower, range.upper, stepEv,
                FusionHdrMath.recommendedBracketOffsetEvForScene(
                    latestAiSceneReading,
                    readingAgeMs = SystemClock.elapsedRealtime() - latestAiSceneReadingAtMs
                )
            )
        } else null
        if (activeCamera == null || bracket == null) {
            photoCaptureInProgress = false
            shutterButton.isEnabled = true
            shutterButton.text = ""
            toast("Fusion HDR is unavailable at the current exposure setting. The camera needs room to bracket both sides.")
            return
        }

        val token = java.util.UUID.randomUUID().toString()
        val frames = listOf(
            File(cacheDir, "fusioncam-hdr-centre-" + token + ".jpg"),
            File(cacheDir, "fusioncam-hdr-under-" + token + ".jpg"),
            File(cacheDir, "fusioncam-hdr-over-" + token + ".jpg")
        )
        var savedUri: Uri? = null
        var sequenceFinishing = false
        var sequenceCompleted = false
        val exposureControlWasEnabled = ::exposureSeekBar.isInitialized && exposureSeekBar.isEnabled
        val advancedButtonWasEnabled = ::advancedPhotoButton.isInitialized && advancedPhotoButton.isEnabled
        val directorButtonWasEnabled = ::aiDirectorButton.isInitialized && aiDirectorButton.isEnabled
        if (::exposureSeekBar.isInitialized) exposureSeekBar.isEnabled = false
        if (::advancedPhotoButton.isInitialized) advancedPhotoButton.isEnabled = false
        if (::aiDirectorButton.isInitialized) aiDirectorButton.isEnabled = false
        fusionHdrCaptureActive = true
        updateAiDirectorUi()

        fun completeUi(fused: Boolean, message: String) {
            if (sequenceCompleted) return
            sequenceCompleted = true
            frames.forEach { it.delete() }
            // Release the director freeze on every completion path, including failures.
            fusionHdrCaptureActive = false
            runOnUiThread {
                if (camera === activeCamera && aiDirectorEnabled && !proCameraActive) {
                    updateAiFaceMetering(
                        latestDetectedAiFaceRegion,
                        cameraStartRequestId,
                        aiAnalysisGeneration
                    )
                }
                if (::exposureSeekBar.isInitialized) exposureSeekBar.isEnabled = exposureControlWasEnabled
                if (::advancedPhotoButton.isInitialized) advancedPhotoButton.isEnabled = advancedButtonWasEnabled
                if (::aiDirectorButton.isInitialized) aiDirectorButton.isEnabled = directorButtonWasEnabled
                updateAiDirectorUi()
                photoCaptureInProgress = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                shutterButton.isEnabled = true
                shutterButton.text = ""
                if (externalPhotoFile != null && externalPhotoFile.isFile && externalPhotoFile.length() > 0L) {
                    copyExternalCaptureAsync(
                        externalPhotoFile,
                        "Pictures/FusionCam",
                        displayName,
                        "image/jpeg",
                        if (fused) {
                            "Fusion HDR photo saved to selected external storage"
                        } else {
                            "Centre-exposure photo saved to selected external storage; HDR fusion was skipped"
                        },
                        "Photo captured, but external storage copy failed; a recovery copy remains in FusionCam's private storage."
                    )
                } else {
                    externalPhotoFile?.delete()
                    toast(message)
                }
                if (recoverAfterFlash) recoverPreviewAfterFlashCapture()
            }
        }

        fun finishSequence(shouldFuse: Boolean, failureMessage: String? = null) {
            if (sequenceFinishing || sequenceCompleted) return
            sequenceFinishing = true
            val restoreFuture = runCatching {
                activeCamera.cameraControl.setExposureCompensationIndex(exposureIndex)
            }.getOrNull()

            val queueProcessing = {
                val task = Runnable {
                    var fused = false
                    var detail = failureMessage ?: "HDR fusion could not complete."
                    if (shouldFuse) {
                        fused = try {
                            if (externalPhotoFile != null) {
                                FusionHdrProcessor.fuseFiles(
                                    frames, externalPhotoFile, cacheDir
                                )
                            } else {
                                val uri = savedUri
                                val fusedFile = File(cacheDir, "fusioncam-hdr-result-" + token + ".jpg")
                                try {
                                    val rendered = FusionHdrProcessor.fuseFiles(
                                        frames, fusedFile, cacheDir
                                    )
                                    if (rendered && uri != null) {
                                        replaceMediaStoreImageFromFile(uri, fusedFile, frames[0])
                                    } else false
                                } finally {
                                    fusedFile.delete()
                                }
                            }
                        } catch (_: Exception) {
                            false
                        } catch (_: OutOfMemoryError) {
                            false
                        }
                        detail = if (fused) {
                            "Fusion HDR photo saved · 3 frames aligned and fused"
                        } else {
                            "HDR fusion unavailable; the original centre-exposure photo was kept."
                        }
                    }
                    completeUi(fused, detail)
                }
                try {
                    storageExecutor.execute(task)
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    completeUi(false, "Photo saved; HDR fusion was skipped and the original was preserved.")
                }
            }

            if (restoreFuture != null) {
                restoreFuture.addListener({
                    runCatching { restoreFuture.get() }
                    queueProcessing()
                }, ContextCompat.getMainExecutor(this))
            } else {
                queueProcessing()
            }
        }

        fun captureBracketFrame(position: Int) {
            if (position > 0 && FusionHdrMath.shouldAbortBracketForMotion(
                    motionScore = latestAiSceneReading?.motionScore,
                    readingAgeMs = SystemClock.elapsedRealtime() - latestAiSceneReadingAtMs
                )
            ) {
                finishSequence(
                    shouldFuse = false,
                    failureMessage = "Strong subject movement detected; kept the centre photo to avoid HDR ghosting."
                )
                return
            }
            if (position >= bracket.size) {
                finishSequence(shouldFuse = true)
                return
            }
            val adjustment = try {
                activeCamera.cameraControl.setExposureCompensationIndex(
                    bracket[position].compensationIndex
                )
            } catch (error: Exception) {
                finishSequence(false, "HDR bracket stopped; original photo preserved. " +
                    (error.message ?: "Exposure adjustment failed."))
                return
            }
            adjustment.addListener({
                val applied = runCatching { adjustment.get() }.isSuccess
                if (!applied) {
                    finishSequence(false, "HDR bracket stopped; original centre-exposure photo was kept.")
                    return@addListener
                }
                mainHandler.postDelayed({
                    if (isFinishing || isDestroyed) {
                        finishSequence(false, "HDR capture was interrupted; original photo was kept.")
                        return@postDelayed
                    }
                    try {
                        val options = ImageCapture.OutputFileOptions.Builder(frames[position]).build()
                        capture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                                if (!frames[position].isFile || frames[position].length() <= 0L) {
                                    finishSequence(false, "HDR frame was empty; original centre-exposure photo was kept.")
                                } else {
                                    // Keep scene-motion policy and bracket state on the main thread.
                                    mainHandler.post { captureBracketFrame(position + 1) }
                                }
                            }

                            override fun onError(exception: ImageCaptureException) {
                                finishSequence(false, "HDR bracket stopped; original photo was kept. " +
                                    (exception.message ?: "Frame capture failed."))
                            }
                        })
                    } catch (error: Exception) {
                        finishSequence(false, "HDR bracket stopped; original photo was kept. " +
                            (error.message ?: "Camera capture failed."))
                    }
                }, 180L)
            }, ContextCompat.getMainExecutor(this))
        }

        try {
            capture.takePicture(firstOutput, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    savedUri = result.savedUri
                    try {
                        storageExecutor.execute {
                            val copied = try {
                                if (externalPhotoFile != null) {
                                    externalPhotoFile.copyTo(frames[0], overwrite = true)
                                    frames[0].length() > 0L
                                } else {
                                    val uri = savedUri
                                    val input = uri?.let { contentResolver.openInputStream(it) }
                                    if (input == null) false else {
                                        input.use { source ->
                                            frames[0].outputStream().use { destination -> source.copyTo(destination) }
                                        }
                                        frames[0].length() > 0L
                                    }
                                }
                            } catch (_: Exception) {
                                false
                            }
                            runOnUiThread {
                                if (copied) {
                                    captureBracketFrame(1)
                                } else {
                                    finishSequence(false, "Could not stage the centre frame; original photo was preserved.")
                                }
                            }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        finishSequence(false, "Photo saved; HDR bracket could not be queued.")
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    finishSequence(false, "Fusion HDR capture failed: " +
                        (exception.message ?: "Centre exposure could not be saved."))
                }
            })
        } catch (error: Exception) {
            finishSequence(false, "Could not start Fusion HDR: " +
                (error.message ?: "Camera unavailable."))
        }
    }

    /** Replaces the saved centre JPEG only after the fused file is fully copied. */
    private fun replaceMediaStoreImageFromFile(uri: Uri, replacement: File, rollback: File): Boolean {
        if (!replacement.isFile || replacement.length() <= 0L ||
            !rollback.isFile || rollback.length() <= 0L
        ) return false
        return try {
            val copied = contentResolver.openOutputStream(uri, "wt")?.use { destination ->
                replacement.inputStream().use { source -> source.copyTo(destination) }
            } ?: return false
            if (copied == replacement.length()) {
                true
            } else {
                runCatching {
                    contentResolver.openOutputStream(uri, "wt")?.use { destination ->
                        rollback.inputStream().use { source -> source.copyTo(destination) }
                    }
                }
                false
            }
        } catch (_: Exception) {
            runCatching {
                contentResolver.openOutputStream(uri, "wt")?.use { destination ->
                    rollback.inputStream().use { source -> source.copyTo(destination) }
                }
            }
            false
        }
    }

    private fun toggleMode() {
        if (highSpeedController != null || activeHighSpeedMode != null) {
            toast("Stop 120 FPS recording before changing camera mode.")
            return
        }
        if (photoCaptureInProgress || rawCaptureController != null) {
            toast("Wait for the current camera capture to finish before changing modes.")
            return
        }
        cancelPendingTimer()
        if (recording != null) {
            toast("Stop recording before changing camera mode.")
            return
        }
        videoMode = !videoMode
        videoCaptureBound = false
        if (!videoMode && selectedNightModePhotos && flashOn) {
            flashOn = false
            imageCapture?.flashMode = ImageCapture.FLASH_MODE_OFF
        }
        shutterButton.isEnabled = false
        camera?.cameraControl?.enableTorch(videoMode && flashOn)
        updateFlashButtonState()
        refreshRawCaptureButton()
        modeButton.text = if (videoMode) "VIDEO  ▾" else "PHOTO  ▾"
        modeButton.contentDescription = if (videoMode) "Video mode. Double tap to switch to photo mode." else "Photo mode. Double tap to switch to video mode."
        videoQualityButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        photoQualityButton.visibility = if (videoMode) View.GONE else View.VISIBLE
        advancedPhotoButton.visibility = if (videoMode) View.GONE else View.VISIBLE
        updateAdvancedPhotoButton()
        videoToolsRow.visibility = if (videoMode) View.VISIBLE else View.GONE
        highSpeedSurveyButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        videoBitrateButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        videoFpsButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        videoPauseButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        recordingStatsLabel.visibility = if (videoMode) View.VISIBLE else View.GONE
        timerButton.visibility = View.VISIBLE
        updateTimerButtonLabel()
        startCamera() // A fresh CameraX session removes a previous fixed-FPS request.
        shutterButton.text = ""
        setRecordingVisual(false)
    }

    private fun cancelPendingTimer(notifyUser: Boolean = true) {
        timerRunnable?.let { mainHandler.removeCallbacks(it) }
        if (timerRunnable != null) {
            timerRunnable = null
            timerRemaining = 0
            timerTriggered = false
            shutterButton.isEnabled = true
            shutterButton.text = ""
            setRecordingVisual(false)
            if (notifyUser) toast("Countdown cancelled")
        }
    }

    private fun cyclePhotoTimer() {
        cancelPendingTimer()
        selectedTimerSeconds = when (selectedTimerSeconds) {
            0 -> 3
            3 -> 5
            5 -> 10
            else -> 0
        }
        updateTimerButtonLabel()
    }

    private fun toggleGrid() {
        gridEnabled = !gridEnabled
        updateGridState()
        persistUserSettings()
        gridButton.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun updateGridState() {
        if (!::gridOverlay.isInitialized || !::gridButton.isInitialized) return
        gridOverlay.visibility = if (gridEnabled) View.VISIBLE else View.GONE
        gridButton.text = if (gridEnabled) "GRID ON" else "GRID OFF"
        gridButton.contentDescription = if (gridEnabled) {
            "Composition grid enabled. Double tap to hide the 3 by 3 grid."
        } else {
            "Composition grid disabled. Double tap to show the 3 by 3 grid."
        }
        gridButton.isSelected = gridEnabled
    }

    private fun updateTimerButtonLabel() {
        val modeLabel = if (videoMode) "VIDEO TIMER" else "PHOTO TIMER"
        val durationLabel = when (selectedTimerSeconds) {
            3 -> "3 SECONDS"
            5 -> "5 SECONDS"
            10 -> "10 SECONDS"
            else -> "OFF"
        }
        timerButton.text = "$modeLabel  ·  $durationLabel"
    }

    private fun cyclePhotoQuality() {
        if (videoMode) return
        // ImageCapture is rebound to apply a new JPEG quality. Never unbind
        // the active use cases while a still image is being written.
        if (photoCaptureInProgress || rawCaptureController != null) {
            toast("Wait for the current camera capture to finish before changing quality.")
            return
        }
        selectedJpegQuality = when (selectedJpegQuality) {
            100 -> 95
            95 -> 85
            else -> 100
        }
        val label = when (selectedJpegQuality) {
            100 -> "MAX (100%)"
            95 -> "HIGH (95%)"
            else -> "STANDARD (85%)"
        }
        photoQualityButton.text = "PHOTO QUALITY  ·  $label"
        // ImageCapture settings are immutable after construction; rebind the camera
        // so the next photo uses the selected JPEG quality.
        startCamera()
    }

    private fun updateVideoQualityLabel() {
        val label = when (selectedVideoQuality) {
            Quality.UHD -> "4K UHD"
            Quality.FHD -> "1080p FHD"
            Quality.HD -> "720p HD"
            Quality.SD -> "SD"
            else -> selectedVideoQuality.toString()
        }
        val expected = selectedVideoExpectedResolution?.let { " · " + it.describe() }.orEmpty()
        videoQualityButton.text = "VIDEO QUALITY  ·  " + label + expected +
            if (videoQualityBindingUnavailable) " · UNAVAILABLE" else ""
        videoQualityButton.contentDescription = if (videoQualityBindingUnavailable) {
            "The selected video quality could not start. The preview is available, but recording is disabled. Select another quality."
        } else {
            "Selected video quality: $label$expected"
        }
    }

    private fun updateVideoFpsLabel() {
        if (!::videoFpsButton.isInitialized) return
        videoFpsButton.text = if (selectedVideoFps == 0) {
            "FPS · AUTO"
        } else {
            "FPS · $selectedVideoFps"
        }
        videoFpsButton.contentDescription = if (selectedVideoFps == 0) {
            "Automatic video frame rate. Double tap to choose an advertised fixed frame rate."
        } else {
            "Requested video frame rate: $selectedVideoFps frames per second."
        }
    }

    /**
     * Expose only fixed Camera2 AE rates supported by the selected MediaCodec
     * encoder surface's minimum frame duration. The current CameraX Recorder path is
     * not a constrained high-speed session, so 120 FPS is intentionally omitted.
     */
    private fun refreshVideoFrameRateSupport() {
        val activeCamera = camera
        if (activeCamera == null) {
            supportedVideoFrameRates = emptyList()
            selectedVideoFps = 0
            updateVideoFpsLabel()
            return
        }

        try {
            val cameraId = Camera2CameraInfo.from(activeCamera.cameraInfo).cameraId
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val characteristics = manager.getCameraCharacteristics(cameraId)
            val streamMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val targetSize = when (selectedVideoQuality) {
                Quality.UHD -> android.util.Size(3840, 2160)
                Quality.HD -> android.util.Size(1280, 720)
                Quality.SD -> android.util.Size(720, 480)
                else -> android.util.Size(1920, 1080)
            }

            val encoderSizes = streamMap?.getOutputSizes(MediaCodec::class.java)
                ?.filter { it.width > 0 && it.height > 0 }
                .orEmpty()
            val targetAspect = targetSize.width.toDouble() / targetSize.height.toDouble()
            val matchingSize = encoderSizes.firstOrNull { size ->
                (size.width == targetSize.width && size.height == targetSize.height) ||
                    (size.width == targetSize.height && size.height == targetSize.width)
            } ?: encoderSizes
                .filter { size ->
                    size.width <= targetSize.width &&
                        size.height <= targetSize.height &&
                        kotlin.math.abs(size.width.toDouble() / size.height.toDouble() - targetAspect) <= 0.03
                }
                .maxByOrNull { it.width.toLong() * it.height.toLong() }

            val minimumFrameDurationNs = if (streamMap != null && matchingSize != null) {
                runCatching {
                    streamMap.getOutputMinFrameDuration(MediaCodec::class.java, matchingSize)
                }.getOrDefault(0L)
            } else {
                0L
            }
            val ranges = characteristics
                .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                .orEmpty()
                .map { VideoFpsRange(it.lower, it.upper) }

            supportedVideoFrameRates = VideoFpsSupport.availableStandardFrameRates(
                advertisedRanges = ranges,
                minimumFrameDurationNs = minimumFrameDurationNs
            )
        } catch (_: Exception) {
            supportedVideoFrameRates = emptyList()
        }

        if (selectedVideoFps != 0 && selectedVideoFps !in supportedVideoFrameRates) {
            selectedVideoFps = 0
            persistUserSettings()
        }
        updateVideoFpsLabel()
    }

    private fun showVideoFpsOptions() {
        if (!videoMode) return
        if (highSpeedController != null || activeHighSpeedMode != null) {
            toast("Stop 120 FPS recording before changing frame rate.")
            return
        }
        if (photoCaptureInProgress || recording != null || rawCaptureController != null) {
            toast("Stop the current capture before changing video frame rate.")
            return
        }

        if (supportedVideoFrameRates.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("VIDEO FRAME RATE")
                .setMessage(
                    "No fixed 24, 25, 30, 50 or 60 FPS mode can currently be verified for this " +
                        "resolution and recorder stream. CameraX automatic frame rate remains available.\n\n" +
                        "120 FPS is reserved for a separate constrained high-speed recording pipeline; " +
                        "the current recorder does not implement that pipeline."
                )
                .setPositiveButton("CLOSE", null)
                .show()
            return
        }

        val choices = listOf(0) + supportedVideoFrameRates
        val labels = choices.map { fps ->
            if (fps == 0) "AUTO · CAMERA DEFAULT" else "$fps FPS"
        }.toTypedArray()
        val selectedIndex = choices.indexOf(selectedVideoFps).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("VIDEO FRAME RATE")
            .setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                selectedVideoFps = choices[which]
                persistUserSettings()
                updateVideoFpsLabel()
                if (selectedVideoFps == 0) {
                    // Rebinding removes only the old session's interop state and
                    // safely returns to CameraX's normal automatic frame rate.
                    startCamera()
                } else {
                    applyVideoFrameRateRequest()
                }
                dialog.dismiss()
            }
            .setNegativeButton("CLOSE", null)
            .show()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyVideoFrameRateRequest() {
        val activeCamera = camera ?: return
        val requestedFps = if (videoMode) selectedVideoFps else 0
        if (requestedFps == 0) return // AUTO is established by a fresh CameraX bind.
        if (requestedFps !in supportedVideoFrameRates) {
            selectedVideoFps = 0
            persistUserSettings()
            updateVideoFpsLabel()
            return
        }

        val requestId = ++videoFpsRequestId
        try {
            val options = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                    android.util.Range(requestedFps, requestedFps)
                )
                .build()
            // Add, rather than replace, the FPS option. This preserves active
            // Pro Camera request options such as manual exposure and focus.
            val future = Camera2CameraControl.from(activeCamera.cameraControl)
                .addCaptureRequestOptions(options)
            future.addListener({
                try {
                    future.get()
                } catch (_: Exception) {
                    if (!isFinishing && !isDestroyed &&
                        requestId == videoFpsRequestId &&
                        camera === activeCamera &&
                        selectedVideoFps == requestedFps
                    ) {
                        selectedVideoFps = 0
                        persistUserSettings()
                        updateVideoFpsLabel()
                        toast("The camera rejected the $requestedFps FPS request. Automatic frame rate was restored.")
                        startCamera()
                    }
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (_: Exception) {
            if (selectedVideoFps == requestedFps) {
                selectedVideoFps = 0
                persistUserSettings()
                updateVideoFpsLabel()
                toast("This camera could not apply the selected FPS mode. Automatic frame rate was restored.")
                startCamera()
            }
        }
    }

    private fun videoRecordingErrorDescription(error: Int): String = when (error) {
        VideoRecordEvent.Finalize.ERROR_UNKNOWN -> "Unknown recording error"
        VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED -> "Recording file-size limit reached"
        VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> "Not enough storage space"
        VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> "Camera source became inactive"
        VideoRecordEvent.Finalize.ERROR_INVALID_OUTPUT_OPTIONS -> "Invalid video output settings"
        VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED -> "Video or audio encoder failed"
        VideoRecordEvent.Finalize.ERROR_RECORDER_ERROR -> "Recorder entered an unrecoverable error state"
        VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA -> "Encoder produced no playable video data"
        VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED -> "Recording duration limit reached"
        VideoRecordEvent.Finalize.ERROR_RECORDING_GARBAGE_COLLECTED -> "Recording session was released unexpectedly"
        else -> "Unrecognized recording error"
    }

    private fun targetVideoBitrate(): Int {
        val base = when (selectedVideoQuality) {
            Quality.UHD -> 20_000_000
            Quality.FHD -> 12_000_000
            Quality.HD -> 6_000_000
            else -> 3_000_000
        }
        return VideoBitrateOptions.targetBitrate(base, selectedBitrateMode)
    }

    private fun updateVideoBitrateLabel() {
        videoBitrateButton.text = when (selectedBitrateMode) {
            1 -> "BITRATE · HIGH"
            2 -> "BITRATE · MAX*"
            else -> "BITRATE · AUTO"
        }
    }

    private fun cycleVideoBitrate() {
        if (highSpeedController != null || activeHighSpeedMode != null) {
            toast("Stop 120 FPS recording before changing bitrate.")
            return
        }
        if (photoCaptureInProgress || rawCaptureController != null) {
            toast("Wait for the current camera capture to finish before changing bitrate.")
            return
        }
        if (recording != null) {
            toast("Stop recording before changing bitrate.")
            return
        }
        selectedBitrateMode = (selectedBitrateMode + 1) % 3
        updateVideoBitrateLabel()
        startCamera()
        if (selectedBitrateMode == 2) toast("Maximum target is a request; CameraX may adjust it for device limits.")
    }

    private fun toggleVideoPause() {
        val active = recording ?: return
        try {
            if (recordingPaused) active.resume() else active.pause()
        } catch (error: Exception) {
            toast("Could not change recording state: ${error.message ?: "unknown error"}")
        }
    }

    private fun cycleVideoQuality() {
        if (highSpeedController != null || activeHighSpeedMode != null) {
            toast("Stop 120 FPS recording before changing video quality.")
            return
        }
        if (photoCaptureInProgress || rawCaptureController != null) {
            toast("Wait for the current camera capture to finish before changing video quality.")
            return
        }
        if (recording != null) {
            toast("Stop recording before changing video quality.")
            return
        }
        if (supportedVideoQualities.isEmpty()) {
            toast("No supported video quality was reported by this camera.")
            return
        }
        val ordered = listOf(Quality.UHD, Quality.FHD, Quality.HD, Quality.SD)
            .filter { it in supportedVideoQualities }
        if (ordered.isEmpty()) return
        val current = ordered.indexOf(selectedVideoQuality).coerceAtLeast(0)
        selectedVideoQuality = ordered[(current + 1) % ordered.size]
        persistUserSettings()
        updateVideoQualityLabel()
        startCamera()
    }


    /**
     * Keeps live preview metering separate from the actual still-photo EXIF.
     * The latter lets us compare real shutter/ISO values between flash scenes.
     */
    private fun updateSensorReadoutLabel() {
        if (!::sensorReadoutLabel.isInitialized) return
        val lines = buildList {
            add(liveSensorReadout)
            recentFlashCaptureReadouts.forEachIndexed { index, readout ->
                val label = if (index == 0) "LAST FLASH PHOTO" else "PREVIOUS FLASH PHOTO"
                add("$label · $readout")
            }
        }
        val text = lines.joinToString("\n")
        sensorReadoutLabel.text = text
        sensorReadoutLabel.contentDescription =
            "Live sensor readout plus the two most recent flash still-photo EXIF exposure, CameraX focus, and Camera2 AF-state results. $text"
    }

    private fun updateFlashButtonState(hasFlashOverride: Boolean? = null) {
        val hasFlash = hasFlashOverride ?: camera?.cameraInfo?.hasFlashUnit()
        if (hasFlash == false) flashOn = false
        val nightModeFlashBlocked = selectedNightModePhotos && !videoMode
        flashButton.isEnabled = hasFlash != false && !nightModeFlashBlocked
        flashButton.text = when {
            videoMode && flashOn -> "TORCH ON"
            videoMode -> "TORCH OFF"
            flashOn -> "FLASH ON"
            else -> "FLASH OFF"
        }
        flashButton.contentDescription = when {
            hasFlash == false -> "Flash and torch are unavailable on this camera"
            nightModeFlashBlocked -> "Flash is disabled while FusionCam Night Mode is selected"
            videoMode && flashOn -> "Turn torch off"
            videoMode -> "Turn torch on"
            flashOn -> "Turn flash off"
            else -> "Turn flash on"
        }
    }

    private fun cycleFlash() {
        if (selectedNightModePhotos && !videoMode) {
            toast("Flash is disabled while FusionCam Night Mode is selected.")
            return
        }
        if (camera?.cameraInfo?.hasFlashUnit() != true) {
            toast("Flash or torch is not available on this camera.")
            return
        }
        flashOn = !flashOn
        updateFlashButtonState(hasFlashOverride = true)
        imageCapture?.flashMode = if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        camera?.let { active ->
            // Use the shared checked exposure path so a rejected flash bias is
            // surfaced to the user instead of silently ignored. The base slider
            // value stays unchanged; only the camera-applied value is biased.
            setExposure(exposureIndex)
            val torchFuture = active.cameraControl.enableTorch(videoMode && flashOn)
            if (!videoMode || !flashOn) {
                // A user-requested torch-off is a recovery path after an unconfirmed assist shutdown.
                torchFuture.addListener({
                    if (runCatching { torchFuture.get() }.isSuccess) {
                        flashFocusAssistTorchOffConfirmed = true
                    }
                }, ContextCompat.getMainExecutor(this))
            }
        }
    }

    private fun switchCamera() {
        if (highSpeedController != null || activeHighSpeedMode != null) {
            toast("Stop 120 FPS recording before switching cameras.")
            return
        }
        if (photoCaptureInProgress || rawCaptureController != null) {
            toast("Wait for the current camera capture to finish before switching cameras.")
            return
        }
        cancelPendingTimer()
        if (recording != null) { toast("Stop recording before switching cameras"); return }
        frontCamera = !frontCamera
        if (frontCamera && (
                selectedAdvancedPhotoMode != null || selectedUltraHdrPhotos ||
                    selectedFusionHdrPhotos || selectedNightModePhotos
            )
        ) {
            selectedAdvancedPhotoMode = null
            selectedUltraHdrPhotos = false
            selectedFusionHdrPhotos = false
            selectedNightModePhotos = false
            updateAdvancedPhotoButton()
            updateFlashButtonState()
        }
        refreshRawCaptureButton()
        startCamera()
    }

    private fun updateZoomPresets() {
        if (!::zoomChoices.isInitialized) return
        zoomChoices.removeAllViews()
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        val minZoom = state.minZoomRatio
        val maxZoom = state.maxZoomRatio
        val presets = listOf(0.5f, 1f, 2f, 3f, 5f, 10f)
            .filter { it >= minZoom - 0.001f && it <= maxZoom + 0.001f }
            .ifEmpty { listOf(minZoom) }
        val density = resources.displayMetrics.density
        presets.forEach { ratio ->
            val label = if (ratio % 1f == 0f) {
                String.format(Locale.US, "%.0f×", ratio)
            } else {
                String.format(Locale.US, "%.1f×", ratio)
            }
            val choice = TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                tag = ratio
                setPadding((15 * density).toInt(), (8 * density).toInt(), (15 * density).toInt(), (8 * density).toInt())
                setOnClickListener { setZoom(ratio) }
            }
            zoomChoices.addView(choice)
        }
        updateZoomPresetSelection()
    }

    /**
     * Highlights the closest advertised zoom preset, matching the selected
     * lens/zoom state without rebuilding the row during pinch or slider input.
     */
    private fun updateZoomPresetSelection() {
        if (!::zoomChoices.isInitialized) return
        val density = resources.displayMetrics.density
        // Always show one active preset, even while the user is between
        // preset stops on the pinch gesture or fine-control slider.
        var closestIndex = -1
        var closestDistance = Float.MAX_VALUE
        for (index in 0 until zoomChoices.childCount) {
            val choice = zoomChoices.getChildAt(index) as? TextView ?: continue
            val preset = choice.tag as? Float ?: continue
            val distance = kotlin.math.abs(preset - zoomRatio)
            if (distance < closestDistance) {
                closestDistance = distance
                closestIndex = index
            }
        }
        for (index in 0 until zoomChoices.childCount) {
            val choice = zoomChoices.getChildAt(index) as? TextView ?: continue
            val selected = index == closestIndex
            choice.isSelected = selected
            choice.contentDescription = "${choice.text}, ${if (selected) "selected" else "zoom preset"}"
            choice.setTextColor(if (selected) Color.BLACK else Color.WHITE)
            choice.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(if (selected) 0xFFF5F5F5.toInt() else 0x33202020)
                if (!selected) setStroke((1f * density).toInt().coerceAtLeast(1), 0x55FFFFFF)
            }
            choice.alpha = if (selected) 1f else 0.82f
        }
    }

    /**
     * Focuses and meters only after GestureDetector confirms a single tap,
     * so double-tap zoom never triggers an unwanted focus operation.
     */
    private fun focusAt(x: Float, y: Float) {
        // Ignore taps while the preview is not bound or has no laid-out
        // surface. This avoids showing a misleading focus reticle during
        // camera startup, teardown, or a rapid lens switch.
        val activeCamera = camera ?: return
        if (previewView.width <= 0 || previewView.height <= 0) return
        lastUserFocusXFraction = (x / previewView.width.toFloat()).coerceIn(0f, 1f)
        lastUserFocusYFraction = (y / previewView.height.toFloat()).coerceIn(0f, 1f)
        lastUserFocusAtMs = SystemClock.elapsedRealtime()
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val indicatorSize = focusIndicator.layoutParams.width
        focusIndicator.x = (x - indicatorSize / 2f).coerceIn(
            0f, (previewView.width - indicatorSize).coerceAtLeast(0).toFloat()
        )
        focusIndicator.y = (y - indicatorSize / 2f).coerceIn(
            0f, (previewView.height - indicatorSize).coerceAtLeast(0).toFloat()
        )
        focusIndicator.visibility = View.VISIBLE
        focusIndicator.alpha = 1f
        (focusIndicator.background as? android.graphics.drawable.GradientDrawable)
            ?.setStroke((2 * resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.WHITE)
        focusIndicatorHideRunnable?.let(focusIndicator::removeCallbacks)
        val requestId = ++focusRequestId
        val hide = Runnable {
            if (requestId == focusRequestId) focusIndicator.visibility = View.GONE
        }
        focusIndicatorHideRunnable = hide
        focusIndicator.postDelayed(hide, 1200L)

        val action = FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        focusWithUserPriority(activeCamera, action, requestId)
    }

    private fun setZoom(value: Float) {
        // Gesture and slider input must never send NaN/Infinity into CameraX.
        // Also ignore a transient invalid zoom range while the camera is rebinding.
        if (!value.isFinite()) return
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        val zoomRange = CameraZoomRange.create(state.minZoomRatio, state.maxZoomRatio) ?: return
        zoomRatio = zoomRange.clamp(value) ?: return
        camera?.cameraControl?.setZoomRatio(zoomRatio)
        zoomSeekBar.progress = zoomRange.progressFor(zoomRatio)
        zoomLabel.text = String.format(Locale.US, "%.1f×", zoomRatio)
        zoomLabel.contentDescription = "Current camera zoom: " + String.format(Locale.US, "%.1f", zoomRatio) + " times"
        zoomSeekBar.contentDescription = "Camera zoom control. Current zoom " + String.format(Locale.US, "%.1f", zoomRatio) + " times. Swipe to adjust."
        updateZoomPresetSelection()
    }

    /**
     * Derives the camera-applied exposure index from the user's base setting.
     * A small negative bias is used only for rear-camera stills with flash on;
     * no-flash photos, front-camera photos, and video torch operation are unchanged.
     */
    private fun cameraExposureCompensationIndex(activeCamera: Camera, baseIndex: Int): Int {
        val state = activeCamera.cameraInfo.exposureState
        val range = state.exposureCompensationRange
        val boundedBase = baseIndex.coerceIn(range.lower, range.upper)
        if (!flashOn || videoMode || frontCamera || !activeCamera.cameraInfo.hasFlashUnit()) {
            return boundedBase
        }
        val stepEv = state.exposureCompensationStep.toFloat()
        // Scene-adaptive bias is only active while the automatic director owns
        // exposure. Manual EV overrides and stale/missing analysis retain the
        // established -0.7 EV fallback.
        val readingAgeMs = if (latestAiSceneReadingAtMs > 0L) {
            SystemClock.elapsedRealtime() - latestAiSceneReadingAtMs
        } else {
            Long.MAX_VALUE
        }
        val flashBiasEv = if (aiDirectorEnabled && !proCameraActive && !aiExposureManualOverride) {
            FlashExposureMath.recommendedFlashBiasEv(latestAiSceneReading, readingAgeMs)
        } else {
            FlashExposureMath.DEFAULT_FLASH_BIAS_EV
        }
        return FlashExposureMath.compensatedIndex(
            baseIndex = boundedBase,
            lower = range.lower,
            upper = range.upper,
            stepEv = stepEv,
            biasEv = flashBiasEv
        ) ?: boundedBase
    }

    private fun setExposure(index: Int) {
        val activeCamera = camera ?: return
        val state = activeCamera.cameraInfo.exposureState
        val range = state.exposureCompensationRange
        val actual = index.coerceIn(range.lower, range.upper)
        // exposureIndex stores the user's requested value; the camera may be
        // applying the temporary rear-flash bias derived from that base value.
        val previousIndex = exposureIndex
        val requestId = ++exposureRequestId

        // Update the UI immediately while CameraX applies the compensation.
        exposureIndex = actual
        exposureSeekBar.progress = actual - range.lower
        updateExposureLabel()

        val appliedIndex = cameraExposureCompensationIndex(activeCamera, actual)
        val future = activeCamera.cameraControl.setExposureCompensationIndex(appliedIndex)
        future.addListener({
            val succeeded = runCatching { future.get() }.isSuccess
            if (!succeeded && requestId == exposureRequestId && camera === activeCamera &&
                !isFinishing && !isDestroyed
            ) {
                // Restore the last camera-confirmed value only for the newest request.
                exposureIndex = previousIndex.coerceIn(range.lower, range.upper)
                exposureSeekBar.progress = exposureIndex - range.lower
                updateExposureLabel()
                toast("Exposure adjustment could not be applied.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun updateExposureLabel() {
        val ev = exposureIndex * exposureStepEv
        val formatted = if (ev > 0f) "+%.1f".format(Locale.US, ev) else "%.1f".format(Locale.US, ev)
        exposureLabel.text = "EXPOSURE  $formatted EV"
        exposureLabel.contentDescription = "Exposure compensation: $formatted EV"
        exposureSeekBar.contentDescription = "Exposure compensation control. Current value $formatted EV. Swipe to adjust."
    }

    /**
     * Reads the active lens' advertised Camera2 capabilities before we expose
     * manual controls or RAW capture. This is deliberately a capability report:
     * CameraX JPEG capture is not a DNG/RAW pipeline.
     */
    private fun showProCameraCapabilities() {
        if (!videoMode && (
                selectedAdvancedPhotoMode != null ||
                    selectedFusionHdrPhotos ||
                    selectedNightModePhotos
            )
        ) {
            toast("Select Standard in ADV PHOTO before entering Pro Camera. Automatic multi-frame modes cannot override manual Pro controls.")
            return
        }
        if (!hasCameraPermission()) { toast("Camera permission is required for Pro Camera."); return }
        if (videoMode) { toast("Switch to PHOTO mode to use Pro controls."); return }
        if (frontCamera) { toast("Pro controls are currently available for the rear camera only."); return }
        val activeCamera = camera
        if (activeCamera == null) { toast("Camera is still starting. Try again in a moment."); return }
        val manager = getSystemService(CAMERA_SERVICE) as CameraManager
        try {
            // Inspect the exact Camera2 device backing the active CameraX preview.
            val cameraId = androidx.camera.camera2.interop.Camera2CameraInfo
                .from(activeCamera.cameraInfo).cameraId
            val chars = manager.getCameraCharacteristics(cameraId)
            if (chars.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) {
                toast("The active camera is not a rear camera. Switch to the rear camera and try again.")
                return
            }

            val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
            val requestKeys = chars.availableCaptureRequestKeys.toSet()
            val manualSensor = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps
            val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val exposureRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val manualExposureSupported = CameraManualControlSupport.supportsManualExposure(
                manualSensorCapability = manualSensor,
                hasIsoRange = isoRange != null,
                hasExposureTimeRange = exposureRange != null,
                hasAeModeKey = CaptureRequest.CONTROL_AE_MODE in requestKeys,
                hasIsoRequestKey = CaptureRequest.SENSOR_SENSITIVITY in requestKeys,
                hasExposureTimeRequestKey = CaptureRequest.SENSOR_EXPOSURE_TIME in requestKeys
            )

            val minimumFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
            val availableAfModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                ?.toSet().orEmpty()
            val manualFocusSupported = CameraManualControlSupport.supportsManualFocus(
                minimumFocusDistanceDiopters = minimumFocusDistance,
                hasAfModeOff = CaptureRequest.CONTROL_AF_MODE_OFF in availableAfModes,
                hasAfModeRequestKey = CaptureRequest.CONTROL_AF_MODE in requestKeys,
                hasFocusDistanceRequestKey = CaptureRequest.LENS_FOCUS_DISTANCE in requestKeys
            )

            val availableAwbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                ?.toSet().orEmpty()
            val whiteBalanceOptions =
                CameraManualControlSupport.whiteBalanceOptions(availableAwbModes)
            val whiteBalanceSupported = CameraManualControlSupport.supportsSelectableWhiteBalance(
                hasAwbModeRequestKey = CaptureRequest.CONTROL_AWB_MODE in requestKeys,
                nonAutoModeCount = whiteBalanceOptions.count { it.second != CaptureRequest.CONTROL_AWB_MODE_AUTO }
            )

            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpForPro(18), dpForPro(8), dpForPro(18), dpForPro(12))
            }

            fun addStatusCard(
                title: String,
                status: String,
                description: String,
                available: Boolean
            ) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpForPro(14), dpForPro(12), dpForPro(14), dpForPro(12))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dpForPro(14).toFloat()
                        setColor(0xFF25292E.toInt())
                        setStroke(dpForPro(1), 0xFF41474D.toInt())
                    }
                }
                val header = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                header.addView(TextView(this).apply {
                    text = title
                    textSize = 11f
                    letterSpacing = 0.06f
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                header.addView(TextView(this).apply {
                    text = status
                    textSize = 9f
                    letterSpacing = 0.04f
                    setTextColor(if (available) 0xFF65D8C9.toInt() else 0xFFFFA49D.toInt())
                    setPadding(dpForPro(9), dpForPro(5), dpForPro(9), dpForPro(5))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dpForPro(16).toFloat()
                        setColor(if (available) 0x223BC8B7 else 0x22FF7A70)
                        setStroke(dpForPro(1), if (available) 0x6659D7C7 else 0x66FF8A80)
                    }
                })
                card.addView(header)
                card.addView(TextView(this).apply {
                    text = description
                    textSize = 11f
                    setTextColor(0xFFB9C0C6.toInt())
                    setPadding(0, dpForPro(8), 0, 0)
                })
                content.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dpForPro(8)
                })
            }

            fun addSection(text: String) {
                content.addView(TextView(this).apply {
                    this.text = text
                    textSize = 11f
                    letterSpacing = 0.08f
                    setTextColor(0xFF72DCCF.toInt())
                    setPadding(0, dpForPro(16), 0, dpForPro(3))
                })
            }

            fun addPicker(
                label: String,
                min: Int,
                max: Int,
                initial: Int,
                formatter: (Int) -> String
            ): NumberPicker {
                content.addView(TextView(this).apply {
                    text = label
                    textSize = 12f
                    setTextColor(0xFFD2D8DC.toInt())
                    setPadding(0, dpForPro(7), 0, dpForPro(2))
                })
                return NumberPicker(this).apply {
                    minValue = min
                    maxValue = max.coerceAtLeast(min)
                    value = initial.coerceIn(minValue, maxValue)
                    setFormatter(formatter)
                    wrapSelectorWheel = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    setBackgroundColor(Color.TRANSPARENT)
                    for (index in 0 until childCount) {
                        (getChildAt(index) as? TextView)?.setTextColor(Color.WHITE)
                    }
                    content.addView(this, LinearLayout.LayoutParams(-1, dpForPro(104)))
                }
            }

            val exposureCompensationRange = activeCamera.cameraInfo.exposureState.exposureCompensationRange
            val evCompensationAvailable = exposureCompensationRange.lower != exposureCompensationRange.upper
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpForPro(20), dpForPro(12), dpForPro(20), dpForPro(12))
            }
            header.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dpForPro(4).toFloat()
                    setColor(0xFF777E84.toInt())
                }
            }, LinearLayout.LayoutParams(dpForPro(38), dpForPro(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dpForPro(12)
            })
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleStack = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            titleStack.addView(TextView(this).apply {
                text = "PRO CAMERA"
                textSize = 17f
                letterSpacing = 0.08f
                setTextColor(Color.WHITE)
            })
            titleStack.addView(TextView(this).apply {
                text = "LIVE REAR CAMERA CONTROLS"
                textSize = 9f
                letterSpacing = 0.1f
                setTextColor(0xFF9DA6AD.toInt())
                setPadding(0, dpForPro(3), 0, 0)
            })
            titleRow.addView(titleStack, LinearLayout.LayoutParams(0, -2, 1f))
            titleRow.addView(TextView(this).apply {
                text = "A54"
                textSize = 10f
                letterSpacing = 0.08f
                setTextColor(0xFF75DED1.toInt())
                setPadding(dpForPro(11), dpForPro(6), dpForPro(11), dpForPro(6))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dpForPro(18).toFloat()
                    setColor(0x223BC8B7)
                    setStroke(dpForPro(1), 0x6659D7C7)
                }
            })
            header.addView(titleRow)
            header.addView(TextView(this).apply {
                text = "Controls are checked against the active camera before they are shown."
                textSize = 10f
                setTextColor(0xFF9DA6AD.toInt())
                setPadding(0, dpForPro(8), 0, 0)
            })

            var supportedIsoValues: IntArray? = null
            var supportedShutterTimesNs: LongArray? = null
            var isoPicker: NumberPicker? = null
            var shutterPicker: NumberPicker? = null
            if (manualExposureSupported && isoRange != null && exposureRange != null) {
                addSection("MANUAL EXPOSURE")
                supportedIsoValues = CameraManualControlOptions.isoValues(isoRange.lower, isoRange.upper)
                val isoValues = supportedIsoValues!!
                isoPicker = addPicker(
                    "ISO · lower is cleaner, higher is brighter",
                    0,
                    isoValues.lastIndex,
                    isoValues.indexOfFirst { it >= 400 }.let {
                        if (it >= 0) it else isoValues.lastIndex
                    }
                ) { value -> isoValues[value].toString() }

                supportedShutterTimesNs = CameraManualControlOptions.exposureTimesNs(
                    exposureRange.lower, exposureRange.upper
                )
                val shutterValues = supportedShutterTimesNs!!
                fun shutterLabel(nanos: Long): String {
                    val seconds = nanos / 1_000_000_000.0
                    return if (seconds < 1.0) {
                        "1/${kotlin.math.round(1.0 / seconds).toInt().coerceAtLeast(1)} s"
                    } else {
                        String.format(Locale.US, "%.1f s", seconds)
                    }
                }
                shutterPicker = addPicker(
                    "SHUTTER · photographic exposure time",
                    0,
                    shutterValues.lastIndex,
                    shutterValues.indexOfFirst { it >= 10_000_000L }.let {
                        if (it >= 0) it else shutterValues.lastIndex
                    }
                ) { value -> shutterLabel(shutterValues[value]) }
            } else {
                addStatusCard(
                    "MANUAL ISO + SHUTTER",
                    "NOT AVAILABLE",
                    "This camera firmware does not expose the Camera2 manual-sensor request controls to FusionCam. Automatic exposure remains active; use exposure compensation instead.",
                    false
                )
            }

            var focusPicker: NumberPicker? = null
            if (manualFocusSupported && minimumFocusDistance != null) {
                addSection("MANUAL FOCUS")
                focusPicker = addPicker(
                    "INFINITY TO CLOSE FOCUS",
                    0,
                    100,
                    0
                ) { value ->
                    if (value == 0) "Infinity" else "$value% toward closest focus"
                }
            } else {
                addStatusCard(
                    "MANUAL FOCUS",
                    "NOT AVAILABLE",
                    "The active rear camera does not advertise the required manual-focus distance control. Camera autofocus remains in charge.",
                    false
                )
            }

            var whiteBalancePicker: NumberPicker? = null
            if (whiteBalanceSupported) {
                addSection("WHITE BALANCE")
                addStatusCard(
                    "WHITE BALANCE PRESETS",
                    "ADVERTISED",
                    "The active camera advertises these presets. Apply one, then take a test photo to confirm the visible colour result.",
                    true
                )
                content.addView(View(this).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(0xFF42484E.toInt())
                        cornerRadius = dpForPro(1).toFloat()
                    }
                }, LinearLayout.LayoutParams(-1, dpForPro(1)).apply {
                    topMargin = dpForPro(5)
                    bottomMargin = dpForPro(5)
                })
                whiteBalancePicker = addPicker(
                    "SELECT WHITE BALANCE",
                    0,
                    whiteBalanceOptions.lastIndex,
                    CameraManualControlSupport.whiteBalanceIndex(
                        whiteBalanceOptions,
                        selectedWhiteBalanceMode,
                        CaptureRequest.CONTROL_AWB_MODE_AUTO
                    )
                ) { value -> whiteBalanceOptions[value].first }
                whiteBalancePicker.contentDescription = "White balance preset. Apply and verify with a test photo."
            } else {
                addStatusCard(
                    "WHITE BALANCE",
                    "AUTO ONLY",
                    "This camera does not advertise selectable white-balance presets through Camera2.",
                    false
                )
            }

            addStatusCard(
                "EXPOSURE COMPENSATION",
                if (evCompensationAvailable) "AVAILABLE" else "FIXED",
                if (evCompensationAvailable) {
                    "Automatic exposure compensation remains available from the main camera screen (${exposureLabel.text})."
                } else {
                    "The active camera reports no adjustable exposure-compensation range."
                },
                evCompensationAvailable
            )

            content.addView(TextView(this).apply {
                text = "Camera hardware can still reject an advertised request. FusionCam only marks a setting as applied after CameraX accepts it."
                textSize = 10f
                setTextColor(0xFF929BA2.toInt())
                setPadding(0, dpForPro(12), 0, 0)
            })

            // Keep detailed diagnostics available, but secondary to the controls.
            content.addView(Button(this).apply {
                text = "CAMERA CAPABILITY REPORT"
                textSize = 10f
                isAllCaps = false
                setTextColor(0xFFBDEFE9.toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dpForPro(10).toFloat()
                    setColor(0xFF30363B.toInt())
                    setStroke(dpForPro(1), 0xFF59636B.toInt())
                }
                setOnClickListener {
                    val report = buildRearCameraCapabilityReport(manager, cameraId)
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("REAR CAMERA · DIAGNOSTICS")
                        .setMessage(report)
                        .setNeutralButton("COPY REPORT") { _, _ ->
                            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FusionCam camera capabilities", report))
                            toast("Camera capability report copied")
                        }
                        .setPositiveButton("CLOSE", null)
                        .show()
                }
            }, LinearLayout.LayoutParams(-1, dpForPro(42)).apply {
                topMargin = dpForPro(12)
            })

            AlertDialog.Builder(this)
                .setCustomTitle(header)
                .setView(ScrollView(this).apply {
                    isFillViewport = true
                    overScrollMode = View.OVER_SCROLL_NEVER
                    addView(content)
                })
                .setNeutralButton("RESET AUTO", null)
                .setNegativeButton("CLOSE", null)
                .setPositiveButton("APPLY", null)
                .create().also { dialog ->
                    // Pro Camera is a fully manual-control session: stop AI
                    // analysis before the user can apply any Pro requests.
                    var proSettingsApplied = proCameraActive
                    proCameraActive = true
                    aiAnalysisGeneration++
                    latestAiFaceCount = 0
                    updateAiFaceDetectionRequest(false)
                    sceneAnalysisUseCase?.clearAnalyzer()
                    updateAiDirectorUi()
                    dialog.setOnDismissListener {
                        if (!proSettingsApplied) {
                            proCameraActive = false
                            updateAiFaceDetectionRequest(aiDirectorEnabled)
                            if (aiDirectorEnabled && aiAnalysisAvailable) {
                                sceneAnalysisUseCase?.let { analysis ->
                                    attachAiSceneAnalyzer(analysis, cameraStartRequestId)
                                }
                            }
                        }
                        updateAiDirectorUi()
                    }
                    dialog.setOnShowListener {
                        dialog.window?.let { window ->
                            window.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                                cornerRadius = dpForPro(24).toFloat()
                                setColor(0xFF191D21.toInt())
                                setStroke(dpForPro(1), 0xFF414950.toInt())
                            })
                            window.setLayout(
                                (resources.displayMetrics.widthPixels - dpForPro(24)).coerceAtLeast(dpForPro(280)),
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                            window.setGravity(Gravity.BOTTOM)
                            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                            window.attributes = window.attributes.apply { dimAmount = 0.58f }
                        }
                        listOf(
                            dialog.getButton(AlertDialog.BUTTON_NEUTRAL),
                            dialog.getButton(AlertDialog.BUTTON_NEGATIVE),
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        ).forEach { action ->
                            action.setTextColor(0xFF83DED3.toInt())
                            action.textSize = 11f
                        }
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            try {
                                if (camera !== activeCamera || isFinishing || isDestroyed) {
                                    toast("Camera changed before settings could be applied. Reopen Pro Camera and try again.")
                                    return@setOnClickListener
                                }

                                val optionsBuilder = CaptureRequestOptions.Builder()
                                if (aiFaceDetectionMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF) {
                                    optionsBuilder.setCaptureRequestOption(
                                        CaptureRequest.STATISTICS_FACE_DETECT_MODE,
                                        CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
                                    )
                                }
                                if (aiFaceAeMeteringSupported) {
                                    optionsBuilder.setCaptureRequestOption(
                                        CaptureRequest.CONTROL_AE_REGIONS,
                                        emptyArray<MeteringRectangle>()
                                    )
                                }
                                if (aiFaceAfMeteringSupported) {
                                    optionsBuilder.setCaptureRequestOption(
                                        CaptureRequest.CONTROL_AF_REGIONS,
                                        emptyArray<MeteringRectangle>()
                                    )
                                }
                                val appliedSettings = mutableListOf<String>()
                                var appliedWhiteBalanceMode: Int? = null
                                if (manualExposureSupported && supportedIsoValues != null &&
                                    supportedShutterTimesNs != null && isoPicker != null && shutterPicker != null
                                ) {
                                    val iso = supportedIsoValues!![isoPicker!!.value]
                                    val shutter = supportedShutterTimesNs!![shutterPicker!!.value]
                                    optionsBuilder
                                        .setCaptureRequestOption(
                                            CaptureRequest.CONTROL_AE_MODE,
                                            CaptureRequest.CONTROL_AE_MODE_OFF
                                        )
                                        .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                                        .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, shutter)
                                    appliedSettings.add("ISO $iso")
                                    appliedSettings.add("shutter ${shutter / 1_000_000} ms")
                                }
                                if (whiteBalanceSupported && whiteBalancePicker != null) {
                                    val selected = whiteBalanceOptions[whiteBalancePicker!!.value]
                                    optionsBuilder.setCaptureRequestOption(
                                        CaptureRequest.CONTROL_AWB_MODE,
                                        selected.second
                                    )
                                    appliedWhiteBalanceMode = selected.second
                                    appliedSettings.add("WB ${selected.first} (request accepted; photo output needs visual confirmation)")
                                }
                                if (manualFocusSupported && focusPicker != null && minimumFocusDistance != null) {
                                    optionsBuilder
                                        .setCaptureRequestOption(
                                            CaptureRequest.CONTROL_AF_MODE,
                                            CaptureRequest.CONTROL_AF_MODE_OFF
                                        )
                                        .setCaptureRequestOption(
                                            CaptureRequest.LENS_FOCUS_DISTANCE,
                                            minimumFocusDistance * focusPicker.value / 100f
                                        )
                                    appliedSettings.add("manual focus")
                                }

                                if (appliedSettings.isEmpty()) {
                                    toast("No adjustable Pro controls are advertised by this camera.")
                                    dialog.dismiss()
                                    return@setOnClickListener
                                }

                                val applyButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                applyButton.isEnabled = false
                                val applyFuture = Camera2CameraControl.from(activeCamera.cameraControl)
                                    .setCaptureRequestOptions(optionsBuilder.build())
                                applyFuture.addListener({
                                    try {
                                        applyFuture.get()
                                        runOnUiThread {
                                            if (!isFinishing && !isDestroyed) {
                                                if (camera !== activeCamera) {
                                                    // The request may have completed just as the user switched lenses.
                                                    // Do not report settings as active on the newly bound camera.
                                                    if (dialog.isShowing) dialog.dismiss()
                                                    toast("Camera changed while Pro settings were applying. Reopen Pro Camera for the active lens.")
                                                } else {
                                                    appliedWhiteBalanceMode?.let { mode ->
                                                        selectedWhiteBalanceMode = mode
                                                        persistUserSettings()
                                                    }
                                                    proSettingsApplied = true
                                                    proCameraActive = true
                                                    aiAnalysisGeneration++
                                                    sceneAnalysisUseCase?.clearAnalyzer()
                                                    updateAiDirectorUi()
                                                    toast("Camera accepted Pro requests · ${appliedSettings.joinToString(" · ")}. Take a test photo to confirm the visible result.")
                                                    if (dialog.isShowing) dialog.dismiss()
                                                }
                                            }
                                        }
                                    } catch (error: Exception) {
                                        runOnUiThread {
                                            if (!isFinishing && !isDestroyed && dialog.isShowing) {
                                                applyButton.isEnabled = true
                                                toast("Camera rejected the Pro settings: ${error.cause?.message ?: error.message ?: "unsupported combination"}")
                                            }
                                        }
                                    }
                                }, ContextCompat.getMainExecutor(this))
                            } catch (error: Exception) {
                                toast("Pro controls could not be applied: ${error.message ?: "camera error"}")
                            }
                        }
                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                            try {
                                if (camera !== activeCamera || isFinishing || isDestroyed) {
                                    toast("Camera changed before AUTO could be restored. Reopen Pro Camera and try again.")
                                    return@setOnClickListener
                                }
                                val resetFuture = Camera2CameraControl.from(activeCamera.cameraControl)
                                    .clearCaptureRequestOptions()
                                resetFuture.addListener({
                                    try {
                                        resetFuture.get()
                                        runOnUiThread {
                                            selectedWhiteBalanceMode = CaptureRequest.CONTROL_AWB_MODE_AUTO
                                            proSettingsApplied = false
                                            proCameraActive = false
                                            persistUserSettings()
                                            toast("Automatic camera controls restored")
                                            if (dialog.isShowing) dialog.dismiss()
                                        }
                                    } catch (error: Exception) {
                                        runOnUiThread {
                                            toast("Could not restore automatic controls: ${error.cause?.message ?: error.message ?: "camera error"}")
                                        }
                                    }
                                }, ContextCompat.getMainExecutor(this))
                            } catch (error: Exception) {
                                toast("Could not restore automatic camera controls: ${error.message ?: "camera error"}")
                            }
                        }
                    }
                }.show()
        } catch (error: Exception) {
            toast("Pro Camera unavailable: ${error.message ?: "camera error"}")
        }
    }

    /**
     * Shareable read-only Camera2 diagnostics for all rear lenses. This
     * distinguishes the active preview lens from other advertised cameras.
     */
    private fun buildRearCameraCapabilityReport(manager: CameraManager, activeCameraId: String): String {
        val output = StringBuilder()
        output.append("FusionCam Camera2 capability report\n")
        output.append("Active preview camera: ").append(activeCameraId).append("\n")
        output.append("Android API: ").append(Build.VERSION.SDK_INT).append("\n")
        output.append("This report includes logical cameras and their advertised physical sensors.\n\n")

        fun appendCameraDetails(id: String, label: String, chars: CameraCharacteristics) {
            val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
            val requestKeys = chars.availableCaptureRequestKeys.toSet()
            val resultKeys = chars.availableCaptureResultKeys.toSet()
            val level = when (chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                else -> "UNKNOWN"
            }
            val iso = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val exposure = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val manualExposureRequestKeys = listOf(
                "CONTROL_AE_MODE" to CaptureRequest.CONTROL_AE_MODE,
                "SENSOR_SENSITIVITY" to CaptureRequest.SENSOR_SENSITIVITY,
                "SENSOR_EXPOSURE_TIME" to CaptureRequest.SENSOR_EXPOSURE_TIME
            )
            val availableManualExposureRequests = manualExposureRequestKeys
                .filter { (_, key) -> requestKeys.contains(key) }
                .map { it.first }
            val sensorResultKeys = listOf(
                "SENSOR_SENSITIVITY" to CaptureResult.SENSOR_SENSITIVITY,
                "SENSOR_EXPOSURE_TIME" to CaptureResult.SENSOR_EXPOSURE_TIME,
                "SENSOR_FRAME_DURATION" to CaptureResult.SENSOR_FRAME_DURATION
            )
            val availableSensorResults = sensorResultKeys
                .filter { (_, key) -> resultKeys.contains(key) }
                .map { it.first }
            val optionalProRequestKeys = listOf(
                "CONTROL_AF_MODE" to CaptureRequest.CONTROL_AF_MODE,
                "LENS_FOCUS_DISTANCE" to CaptureRequest.LENS_FOCUS_DISTANCE,
                "CONTROL_AWB_MODE" to CaptureRequest.CONTROL_AWB_MODE,
                "CONTROL_AE_EXPOSURE_COMPENSATION" to CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                "FLASH_MODE" to CaptureRequest.FLASH_MODE,
                "FLASH_STRENGTH_LEVEL" to CaptureRequest.FLASH_STRENGTH_LEVEL
            )
            val availableOptionalProRequestKeys = optionalProRequestKeys
                .filter { (_, key) -> requestKeys.contains(key) }
                .map { it.first }
            val afAvailableModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                ?.toSet().orEmpty()
            val afModeLabels = listOf(
                "OFF" to CaptureRequest.CONTROL_AF_MODE_OFF,
                "AUTO" to CaptureRequest.CONTROL_AF_MODE_AUTO,
                "MACRO" to CaptureRequest.CONTROL_AF_MODE_MACRO,
                "CONTINUOUS_VIDEO" to CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                "CONTINUOUS_PICTURE" to CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                "EDOF" to CaptureRequest.CONTROL_AF_MODE_EDOF
            ).filter { (_, mode) -> mode in afAvailableModes }.map { it.first }
            val awbAvailableModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                ?.toSet().orEmpty()
            val awbLockAvailable = chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true
            val awbLockRequestAvailable = CaptureRequest.CONTROL_AWB_LOCK in requestKeys
            val nightModeAwbLockAvailable = CameraManualControlSupport.supportsWhiteBalanceLock(
                awbLockAvailable = awbLockAvailable,
                hasAwbLockRequestKey = awbLockRequestAvailable
            )
            val awbModeLabels = listOf(
                "AUTO" to CaptureRequest.CONTROL_AWB_MODE_AUTO,
                "INCANDESCENT" to CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
                "FLUORESCENT" to CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT,
                "DAYLIGHT" to CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
                "CLOUDY_DAYLIGHT" to CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            ).filter { (_, mode) -> mode in awbAvailableModes }.map { it.first }
            val minFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
            val compensationRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val compensationStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            val flashInfoAvailable = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val flashSingleStrengthMax = if (Build.VERSION.SDK_INT >= 35) {
                chars.get(CameraCharacteristics.FLASH_SINGLE_STRENGTH_MAX_LEVEL)
            } else null
            val flashSingleStrengthDefault = if (Build.VERSION.SDK_INT >= 35) {
                chars.get(CameraCharacteristics.FLASH_SINGLE_STRENGTH_DEFAULT_LEVEL)
            } else null
            val flashTorchStrengthMax = if (Build.VERSION.SDK_INT >= 35) {
                chars.get(CameraCharacteristics.FLASH_TORCH_STRENGTH_MAX_LEVEL)
            } else null
            val flashTorchStrengthDefault = if (Build.VERSION.SDK_INT >= 35) {
                chars.get(CameraCharacteristics.FLASH_TORCH_STRENGTH_DEFAULT_LEVEL)
            } else null
            val flashStrengthRequestAvailable = Build.VERSION.SDK_INT >= 35 &&
                CaptureRequest.FLASH_STRENGTH_LEVEL in requestKeys
            val flashStrengthSupport = FlashStrengthSupport.evaluate(
                apiLevel = Build.VERSION.SDK_INT,
                flashUnitAvailable = flashInfoAvailable,
                singleStrengthMaxLevel = flashSingleStrengthMax,
                torchStrengthMaxLevel = flashTorchStrengthMax,
                hasStrengthRequestKey = flashStrengthRequestAvailable
            )
            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val jpegStandardSizes = streamMap
                ?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.toList().orEmpty()
            val jpegHighResolutionSizes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                streamMap?.getHighResolutionOutputSizes(android.graphics.ImageFormat.JPEG)?.toList().orEmpty()
            } else emptyList()
            val allJpegSizes = (jpegStandardSizes + jpegHighResolutionSizes)
                .distinctBy { "${it.width}x${it.height}" }
            val largestJpegSize = allJpegSizes.maxByOrNull {
                it.width.toLong() * it.height.toLong()
            }
            val rawSizeList = streamMap
                ?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR).orEmpty()
            val rawSizes = rawSizeList.joinToString { "${it.width}x${it.height}" }.ifEmpty { "none" }
            val rawCapability = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps
            val manualExposureAvailable = CameraManualControlSupport.supportsManualExposure(
                manualSensorCapability = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps,
                hasIsoRange = iso != null,
                hasExposureTimeRange = exposure != null,
                hasAeModeKey = CaptureRequest.CONTROL_AE_MODE in requestKeys,
                hasIsoRequestKey = CaptureRequest.SENSOR_SENSITIVITY in requestKeys,
                hasExposureTimeRequestKey = CaptureRequest.SENSOR_EXPOSURE_TIME in requestKeys
            )
            val manualFocusAvailable = CameraManualControlSupport.supportsManualFocus(
                minimumFocusDistanceDiopters = minFocusDistance,
                hasAfModeOff = CaptureRequest.CONTROL_AF_MODE_OFF in afAvailableModes,
                hasAfModeRequestKey = CaptureRequest.CONTROL_AF_MODE in requestKeys,
                hasFocusDistanceRequestKey = CaptureRequest.LENS_FOCUS_DISTANCE in requestKeys
            )
            val selectableWhiteBalanceAvailable = CameraManualControlSupport.supportsSelectableWhiteBalance(
                hasAwbModeRequestKey = CaptureRequest.CONTROL_AWB_MODE in requestKeys,
                nonAutoModeCount = awbAvailableModes.count { it != CaptureRequest.CONTROL_AWB_MODE_AUTO }
            )
            val pixelArray = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                ?.joinToString { String.format(Locale.US, "%.2fmm", it) }.orEmpty().ifEmpty { "not advertised" }
            val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION)
            val capabilityLabels = listOf(
                "BACKWARD_COMPATIBLE" to CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE,
                "MANUAL_SENSOR" to CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR,
                "RAW" to CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW,
                "LOGICAL_MULTI_CAMERA" to CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA,
                "BURST_CAPTURE" to CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE,
                "YUV_REPROCESSING" to CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING
            ).filter { (_, value) -> value in caps }.map { it.first }
            output.append(label).append(": ").append(id)
                .append(if (id == activeCameraId) " [ACTIVE PREVIEW]" else "").append("\n")
            output.append("Hardware level: ").append(level).append("\n")
            output.append("Pro feature availability:\n")
            output.append("  Manual ISO + shutter: ").append(if (manualExposureAvailable) "advertised (runtime validation still required)" else "unavailable").append("\n")
            output.append("  Manual focus: ").append(if (manualFocusAvailable) "advertised (runtime validation still required)" else "unavailable").append("\n")
            output.append("  Selectable white balance: ").append(if (selectableWhiteBalanceAvailable) "advertised (runtime validation still required)" else "unavailable").append("\n")
            output.append("  RAW/DNG: ").append(if (rawCapability && rawSizeList.isNotEmpty()) "advertised (capture session still requires validation)" else "unavailable").append("\n")
            output.append("Advertised capability flags: ")
                .append(capabilityLabels.ifEmpty { listOf("none reported") }.joinToString()).append("\n")
            output.append("Sensor orientation: ").append(sensorOrientation?.toString() ?: "not advertised").append(" degrees\n")
            output.append("Pixel array: ").append(pixelArray?.let { "${it.width}x${it.height}" } ?: "not advertised").append("\n")
            output.append("Active array: ").append(activeArray?.let { "${it.width()}x${it.height()}" } ?: "not advertised").append("\n")
            fun describeJpegSizes(sizes: List<android.util.Size>): String =
                sizes.sortedByDescending { it.width.toLong() * it.height.toLong() }
                    .joinToString { size ->
                        val megapixels = size.width.toLong() * size.height.toLong() / 1_000_000.0
                        "${size.width}x${size.height} (${String.format(Locale.US, "%.2f", megapixels)} MP)"
                    }.ifEmpty { "not advertised" }
            output.append("Standard JPEG output sizes: ").append(describeJpegSizes(jpegStandardSizes)).append("\n")
            output.append("High-resolution JPEG output sizes: ").append(describeJpegSizes(jpegHighResolutionSizes)).append("\n")
            output.append("Largest Camera2 JPEG output: ").append(
                largestJpegSize?.let { describeJpegSizes(listOf(it)) } ?: "not advertised"
            ).append(" · Camera2 advertisement only; actual capture path must be tested\n")
            output.append("Lens focal lengths: ").append(focalLengths).append("\n")
            output.append("MANUAL_SENSOR: ").append(caps.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)).append("\n")
            output.append("READ_SENSOR_SETTINGS: ").append(caps.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS)).append("\n")
            output.append("Manual exposure request keys: ").append(
                availableManualExposureRequests.ifEmpty { listOf("none") }.joinToString()
            ).append("\n")
            output.append("Manual ISO control: ").append(
                if (CaptureRequest.SENSOR_SENSITIVITY in requestKeys) "advertised" else "NOT ADVERTISED"
            ).append("\n")
            output.append("Manual shutter control: ").append(
                if (CaptureRequest.SENSOR_EXPOSURE_TIME in requestKeys) "advertised" else "NOT ADVERTISED"
            ).append("\n")
            output.append("Sensor ISO readback: ").append(
                if (CaptureResult.SENSOR_SENSITIVITY in resultKeys) "advertised" else "not advertised"
            ).append("\n")
            output.append("Sensor shutter readback: ").append(
                if (CaptureResult.SENSOR_EXPOSURE_TIME in resultKeys) "advertised" else "not advertised"
            ).append("\n")
            output.append("Manual exposure request key set complete: ").append(
                (availableManualExposureRequests.size == manualExposureRequestKeys.size).toString()
            ).append("\n")
            output.append("Sensor result readback keys: ").append(
                availableSensorResults.ifEmpty { listOf("none") }.joinToString()
            ).append("\n")
            output.append("Optional Pro request keys: ").append(
                availableOptionalProRequestKeys.ifEmpty { listOf("none") }.joinToString()
            ).append("\n")
            output.append("Autofocus modes: ").append(afModeLabels.ifEmpty { listOf("none") }.joinToString())
                .append("\n")
            output.append("Manual focus minimum distance (diopters): ")
                .append(minFocusDistance?.toString() ?: "not advertised").append("\n")
            output.append("White-balance modes: ").append(awbModeLabels.ifEmpty { listOf("none") }.joinToString())
                .append("\n")
            output.append("AWB lock availability characteristic: ").append(awbLockAvailable).append("\n")
            output.append("AWB lock request key: ")
                .append(if (awbLockRequestAvailable) "advertised" else "not advertised").append("\n")
            output.append("Night Mode AWB lock: ")
                .append(if (nightModeAwbLockAvailable) "advertised (runtime request still requires validation)" else "unavailable")
                .append("\n")
            output.append("Exposure compensation range: ")
                .append(compensationRange?.let { "${it.lower}..${it.upper}" } ?: "not advertised")
                .append(" · step ").append(compensationStep?.toString() ?: "not advertised").append("\n")
            output.append("Flash unit available: ").append(flashInfoAvailable).append("\n")
            output.append("Manual flash strength control: ")
                .append(flashStrengthSupport.description).append("\n")
            output.append("Single-flash strength: max ").append(
                flashSingleStrengthMax?.toString() ?: "not advertised"
            ).append(" · default ").append(
                flashSingleStrengthDefault?.toString() ?: "not advertised"
            ).append("\n")
            output.append("Torch strength: max ").append(
                flashTorchStrengthMax?.toString() ?: "not advertised"
            ).append(" · default ").append(
                flashTorchStrengthDefault?.toString() ?: "not advertised"
            ).append("\n")
            output.append("Flash strength request key: ").append(
                if (flashStrengthRequestAvailable) "advertised" else "not advertised"
            ).append("\n")
            output.append("RAW capability: ").append(rawCapability).append("\n")
            output.append("RAW_SENSOR output count: ").append(rawSizeList.size).append("\n")
            output.append("Usable RAW_SENSOR path (capability + sizes): ")
                .append(rawCapability && rawSizeList.isNotEmpty()).append("\n")
            output.append("ISO range: ").append(iso?.let { "${it.lower}–${it.upper}" } ?: "not advertised").append("\n")
            output.append("Exposure range (ns): ").append(
                exposure?.let { "${it.lower}–${it.upper}" } ?: "not advertised").append("\n")
            output.append("RAW_SENSOR sizes: ").append(rawSizes).append("\n")
        }

        for (id in manager.cameraIdList) {
            try {
                val chars = manager.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
                appendCameraDetails(id, "Logical/back camera", chars)
                val isLogicalMultiCamera = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true
                val physicalIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isLogicalMultiCamera) chars.physicalCameraIds else emptySet()
                if (physicalIds.isNotEmpty()) {
                    output.append("Physical sensors exposed by this logical camera:\n")
                    for (physicalId in physicalIds.sorted()) {
                        try {
                            val physical = manager.getCameraCharacteristics(physicalId)
                            appendCameraDetails(physicalId, "  Physical sensor", physical)
                        } catch (error: Exception) {
                            output.append("  Physical sensor ").append(physicalId)
                                .append(": inspection failed (").append(error.javaClass.simpleName).append(")\n")
                        }
                    }
                } else {
                    output.append("Physical sensor IDs: not exposed through logical multi-camera metadata\n")
                }
                output.append("\n")
            } catch (error: Exception) {
                output.append("Camera ID ").append(id).append(": inspection failed (")
                    .append(error.javaClass.simpleName).append(")\n\n")
            }
        }
        output.append("Physical sensors are listed only when Android exposes their IDs to apps.\n")
        output.append("MANUAL_SENSOR and RAW_SENSOR output must be explicitly advertised; ISO/exposure ranges alone do not enable manual exposure.\n")
        output.append("Individual request/result keys are listed because some cameras may expose a limited subset even without MANUAL_SENSOR. A complete key set is diagnostic evidence only; FusionCam must still validate the actual request on this device.\n")
        output.append("Advertised capabilities do not guarantee every capture combination will work.")
        return output.toString()
    }


    private fun dpForPro(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /**
     * Performs a genuine Camera2 RAW_SENSOR still capture and writes the matching
     * sensor frame plus CaptureResult as a DNG. CameraX is unbound first because
     * this isolated RAW session owns the camera device while the capture runs.
     */
    /**
     * Camera2 metadata enumeration can involve several vendor camera IDs.
     * Run this diagnostic away from the preview/UI thread and keep the button
     * disabled until the result has been returned to the main looper.
     */
    private fun runRawVideoSurvey() {
        if (!::rawVideoSurveyButton.isInitialized || !rawVideoSurveyButton.isEnabled) return
        rawVideoSurveyButton.isEnabled = false
        rawVideoSurveyButton.text = "RAW VIDEO · SCANNING"

        try {
            rawCapabilityExecutor.execute {
                val result = runCatching {
                    ProResRawFeasibility.inspectAllRearCameras(applicationContext)
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (::rawVideoSurveyButton.isInitialized) {
                        rawVideoSurveyButton.isEnabled = true
                        rawVideoSurveyButton.text = "RAW VIDEO · DIAGNOSTICS"
                    }
                    result.onSuccess { report ->
                        val reportView = TextView(this).apply {
                            text = report
                            textSize = 12f
                            setTextColor(Color.WHITE)
                            setPadding(18, 12, 18, 12)
                        }
                        val dialog = AlertDialog.Builder(this)
                            .setTitle("RAW Video · Capability Report")
                            .setView(ScrollView(this).apply { addView(reportView) })
                            .setNeutralButton("COPY REPORT", null)
                            .setPositiveButton("CLOSE", null)
                            .create()
                        dialog.setOnShowListener {
                            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(
                                    android.content.ClipData.newPlainText("FusionCam RAW video report", report)
                                )
                                toast("RAW video report copied")
                            }
                        }
                        dialog.show()
                    }.onFailure { error ->
                        toast("Could not inspect RAW video support: ${error.message ?: "unknown error"}")
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            rawVideoSurveyButton.isEnabled = true
            rawVideoSurveyButton.text = "RAW VIDEO · DIAGNOSTICS"
            toast("RAW video diagnostics could not be queued. Please reopen the camera screen.")
        }
    }

    private data class RearRawCameraInventory(
        val selection: RearRawCameraSelection?,
        val queryFailures: Int,
        val diagnosticReport: String,
        val selectedCharacteristics: CameraCharacteristics?,
        val availability: RearRawAvailability
    )

    /**
     * CameraManager enumeration can block on vendor camera-service metadata.
     * Keep it off the UI thread; only the resulting picker/dialog is created
     * after the inventory has returned to the main looper.
     */
    private fun captureRawDng() {
        if (rawAvailabilityScanInProgress) {
            toast("Checking rear-camera RAW support. Please try again in a moment.")
            return
        }
        if (photoCaptureInProgress) {
            toast("Wait for the current photo to finish before starting RAW capture.")
            return
        }
        if (!hasCameraPermission()) {
            toast("Camera permission is required for RAW capture.")
            return
        }
        if (frontCamera) {
            toast("RAW / DNG capture is available only from the rear camera. Switch to the rear camera first.")
            return
        }
        if (selectedAdvancedPhotoMode != null) {
            toast("Switch ADV PHOTO to Standard before starting the separate RAW/DNG camera session.")
            return
        }
        if (videoMode || recording != null) {
            toast("Stop video recording and switch to photo mode before RAW capture.")
            return
        }
        if (rawCaptureController != null) {
            toast("RAW capture is already starting.")
            return
        }

        val activeCameraId = camera?.let {
            runCatching {
                androidx.camera.camera2.interop.Camera2CameraInfo.from(it.cameraInfo).cameraId
            }.getOrNull()
        }.orEmpty()

        rawCaptureButton.isEnabled = false
        rawCaptureButton.text = "RAW · CHECKING"
        try {
            rawCapabilityExecutor.execute {
                val scan = runCatching {
                    val manager = applicationContext.getSystemService(CAMERA_SERVICE) as CameraManager
                    var queryFailures = 0
                    val cameraIds = manager.cameraIdList.toSet()
                    val characteristicsByRoute =
                        mutableMapOf<Pair<String, String?>, CameraCharacteristics>()
                    val candidates = mutableListOf<RearRawCameraCandidate>()

                    cameraIds.forEach { id ->
                        try {
                            val chars = manager.getCameraCharacteristics(id)
                            characteristicsByRoute[id to null] = chars
                            val isRear = chars.get(CameraCharacteristics.LENS_FACING) ==
                                CameraCharacteristics.LENS_FACING_BACK
                            if (isRear) {
                                val hasRawCapability = chars.get(
                                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                                )?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true
                                val sizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                                    ?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                                    ?.filter { it.width > 0 && it.height > 0 }
                                    .orEmpty()
                                candidates += RearRawCameraCandidate(
                                    cameraId = id,
                                    isRearCamera = true,
                                    rawCapabilityAdvertised = hasRawCapability,
                                    rawSizes = sizes.map { RawCameraOutputSize(it.width, it.height) }
                                )

                                // Android 10+ can expose characteristics for physical
                                // sensors that cannot be opened independently. Such
                                // sensors may still provide RAW streams routed through
                                // their parent logical camera's OutputConfiguration.
                                val isLogicalMultiCamera = chars.get(
                                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                                )?.contains(
                                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA
                                ) == true
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isLogicalMultiCamera) {
                                    chars.physicalCameraIds.sorted().forEach physicalLoop@ { physicalId ->
                                        if (physicalId in cameraIds) return@physicalLoop
                                        try {
                                            val physical = manager.getCameraCharacteristics(physicalId)
                                            characteristicsByRoute[id to physicalId] = physical
                                            val physicalHasRaw = physical.get(
                                                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                                            )?.contains(
                                                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW
                                            ) == true
                                            val physicalSizes = physical.get(
                                                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
                                            )?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                                                ?.filter { it.width > 0 && it.height > 0 }
                                                .orEmpty()
                                            candidates += RearRawCameraCandidate(
                                                cameraId = id,
                                                isRearCamera = true,
                                                rawCapabilityAdvertised = physicalHasRaw,
                                                rawSizes = physicalSizes.map {
                                                    RawCameraOutputSize(it.width, it.height)
                                                },
                                                physicalCameraId = physicalId
                                            )
                                        } catch (_: Exception) {
                                            queryFailures++
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            queryFailures++
                        }
                    }
                    val selection = CameraRawSupport.selectBestRearRawCamera(candidates)
                    val availability = when {
                        selection != null -> RearRawAvailability.AVAILABLE
                        queryFailures > 0 || candidates.none { it.isRearCamera } ->
                            RearRawAvailability.UNKNOWN
                        else -> RearRawAvailability.UNSUPPORTED
                    }
                    val report = if (selection == null) {
                        runCatching {
                            buildRearCameraCapabilityReport(manager, activeCameraId)
                        }.getOrElse { error ->
                            "FusionCam Camera2 capability report could not be completed: " +
                                (error.message ?: error.javaClass.simpleName)
                        }
                    } else ""
                    RearRawCameraInventory(
                        selection = selection,
                        queryFailures = queryFailures,
                        diagnosticReport = report,
                        selectedCharacteristics = selection?.let {
                            characteristicsByRoute[it.cameraId to it.physicalCameraId]
                        },
                        availability = availability
                    )
                }

                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    scan.getOrNull()?.let { inventory ->
                        rawAvailability = inventory.availability
                        rawAvailabilityChecked = true
                        rawAvailabilityScanInProgress = false
                    } ?: run {
                        rawAvailability = RearRawAvailability.UNKNOWN
                        rawAvailabilityChecked = true
                        rawAvailabilityScanInProgress = false
                    }
                    rawCaptureButton.isEnabled = true
                    refreshRawCaptureButton()

                    if (photoCaptureInProgress || videoMode || recording != null || frontCamera) {
                        toast("Camera mode changed while RAW support was being checked. Try again from rear photo mode.")
                        return@post
                    }

                    scan.onSuccess { inventory ->
                        val selected = inventory.selection
                        if (selected == null) {
                            showRawCameraUnavailable(
                                inventory.queryFailures,
                                inventory.diagnosticReport
                            )
                        } else {
                            val chars = inventory.selectedCharacteristics
                            if (chars == null) {
                                toast("The selected rear camera's characteristics could not be retained. Please retry.")
                            } else {
                                showRawPhotoOptions(
                                    selected.cameraId,
                                    selected.physicalCameraId,
                                    selected.rawSizes,
                                    chars
                                )
                            }
                        }
                    }.onFailure { error ->
                        toast("Could not inspect RAW cameras: ${error.message ?: error.javaClass.simpleName}")
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            rawCaptureButton.isEnabled = true
            refreshRawCaptureButton()
            toast("RAW camera inspection could not be queued. Please reopen the camera screen.")
        }
    }

    private fun showRawCameraUnavailable(
        cameraQueryFailures: Int,
        report: String
    ) {
        val physicalSensorsHidden = report.contains(
            "Physical sensor IDs: not exposed through logical multi-camera metadata"
        )
        val availabilityMessage = when {
            cameraQueryFailures > 0 ->
                "RAW availability is unconfirmed. FusionCam could not inspect every Camera2 camera or physical-sensor ID ($cameraQueryFailures query failure(s)), and no usable rear RAW_SENSOR path was found among the cameras it could inspect."
            physicalSensorsHidden ->
                "RAW is unavailable through the camera interfaces Android exposes to FusionCam. The inspected rear cameras advertise neither the RAW capability nor RAW_SENSOR output sizes, and Android does not expose physical sensor IDs for an alternate route."
            else ->
                "RAW is unavailable through the inspected Camera2 interfaces. Android did not expose a rear camera or accessible physical sensor with both the RAW capability and a usable RAW_SENSOR output size."
        }
        val captureExplanation = if (cameraQueryFailures > 0) {
            "FusionCam will not attempt a DNG capture until a usable rear RAW_SENSOR path can be confirmed."
        } else {
            "This is a camera HAL / firmware capability limitation, not a DNG file-writing error. FusionCam cannot enable a sensor stream that Android does not advertise, and it will not label a processed JPEG as RAW."
        }
        val diagnosticText = "$availabilityMessage\n\n$captureExplanation\n\n$report"
        val reportView = TextView(this).apply {
            text = diagnosticText
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(dpForPro(18), dpForPro(12), dpForPro(18), dpForPro(12))
        }
        AlertDialog.Builder(this)
            .setTitle(if (cameraQueryFailures > 0) "RAW / DNG · check required" else "RAW / DNG unavailable · diagnostics")
            .setView(ScrollView(this).apply { addView(reportView) })
            .setNeutralButton("COPY REPORT", null)
            .setPositiveButton("CLOSE", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(
                            android.content.ClipData.newPlainText("FusionCam camera capabilities", diagnosticText)
                        )
                        toast("Camera capability report copied")
                    }
                }
            }.show()
    }

    private fun showRawPhotoOptions(
        rawCameraId: String,
        physicalCameraId: String?,
        availableRawSizes: List<RawCameraOutputSize>,
        chars: CameraCharacteristics
    ) {
        val sizeChoices = availableRawSizes
            .filter { it.width > 0 && it.height > 0 }
            .distinctBy { it.width to it.height }
            .sortedByDescending { it.width.toLong() * it.height.toLong() }
            .map { android.util.Size(it.width, it.height) }
        if (sizeChoices.isEmpty()) {
            toast("The selected rear camera no longer reports a usable RAW_SENSOR size.")
            return
        }

        val sizeLabels = sizeChoices.map { size ->
            val megapixels = size.width.toLong() * size.height.toLong() / 1_000_000.0
            // Conservative 16-bit sample payload estimate; row padding,
            // JPEG and camera buffers make actual peak memory use higher.
            val sampleMegabytes = estimateRawSampleMemoryMiB(size.width, size.height) ?: 0L
            "${size.width} × ${size.height} · ${String.format(Locale.US, "%.1f MP", megapixels)} · ~${sampleMegabytes} MB"
        }
        val compensationRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val compensationStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpForPro(20), dpForPro(8), dpForPro(20), dpForPro(4))
        }
        content.addView(TextView(this).apply {
            text = "DNG RESOLUTION"
            textSize = 12f
            setTextColor(Color.LTGRAY)
        })
        val sizePicker = NumberPicker(this).apply {
            minValue = 0
            maxValue = sizeChoices.lastIndex
            displayedValues = sizeLabels.toTypedArray()
            wrapSelectorWheel = false
        }
        content.addView(sizePicker, LinearLayout.LayoutParams(-1, dpForPro(112)))
        content.addView(TextView(this).apply {
            text = "Approximate 16-bit RAW sample data only. Actual memory use is higher because of row padding and the companion JPEG."
            textSize = 10f
            setTextColor(Color.LTGRAY)
        })
        content.addView(TextView(this).apply {
            text = "EXPOSURE COMPENSATION"
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, dpForPro(8), 0, 0)
        })
        val exposurePicker = NumberPicker(this).apply {
            minValue = compensationRange?.lower ?: 0
            maxValue = compensationRange?.upper ?: 0
            value = 0.coerceIn(minValue, maxValue)
            wrapSelectorWheel = false
            setFormatter { index ->
                val ev = index * (compensationStep?.toFloat() ?: 0f)
                String.format(Locale.US, "%+.1f EV", ev)
            }
            isEnabled = compensationRange != null && compensationStep != null
        }
        content.addView(exposurePicker, LinearLayout.LayoutParams(-1, dpForPro(104)))
        content.addView(TextView(this).apply {
            text = "RAW files preserve sensor data and are larger than JPEGs. Exposure compensation changes automatic exposure before the DNG is written."
            textSize = 11f
            setTextColor(Color.LTGRAY)
            setPadding(0, dpForPro(8), 0, 0)
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle(
                if (physicalCameraId == null) "RAW PHOTO · DNG" else "RAW PHOTO · PHYSICAL SENSOR"
            )
            .setView(content)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CAPTURE", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val requestedSize = sizeChoices[sizePicker.value]
                val exposureIndex = if (exposurePicker.isEnabled) exposurePicker.value else 0
                dialog.dismiss()
                startRawDngCapture(rawCameraId, requestedSize, exposureIndex, physicalCameraId)
            }
        }
        dialog.show()
    }

    private fun startRawDngCapture(
        rawCameraId: String,
        rawSize: android.util.Size,
        exposureCompensation: Int,
        physicalCameraId: String? = null
    ) {
        // Recheck here because the user may have started a normal photo while
        // the RAW resolution dialog was open.
        if (photoCaptureInProgress) {
            toast("Wait for the current photo to finish before starting RAW capture.")
            return
        }
        if (recording != null || videoMode || rawCaptureController != null) {
            toast("RAW capture is not available while video is active or another RAW capture is running.")
            return
        }
        cameraStartRequestId++
        suspendAiAnalysis()
        cameraProvider?.unbindAll()
        camera = null
        imageCapture = null
        videoCapture = null

        // Keep callbacks tied to the controller instance that created them.
        // A late callback from a closed RAW session must never capture through,
        // clear, or close a newer session started after an Activity lifecycle change.
        lateinit var controller: RawCamera2CaptureController
        controller = RawCamera2CaptureController(
            this,
            rawCameraId,
            object : RawCamera2CaptureController.Listener {
                override fun onReady(rawSize: android.util.Size) {
                    runOnUiThread {
                        if (rawCaptureController !== controller || isFinishing || isDestroyed) {
                            return@runOnUiThread
                        }
                        toast("Capturing RAW · ${rawSize.width}×${rawSize.height}")
                        controller.takePicture()
                    }
                }

                override fun onSaved(dngUri: Uri, jpegUri: Uri, externalCopyFailed: Boolean) {
                    runOnUiThread {
                        if (rawCaptureController !== controller) return@runOnUiThread
                        rawCaptureController = null
                        if (externalCopyFailed) {
                            // The controller already persisted this pair before
                            // attempting the external copy. Do not duplicate its
                            // recovery bookkeeping in the Activity.
                            toast("External storage unavailable; RAW + JPEG saved internally and queued for recovery.")
                        } else {
                            toast("Matched DNG + JPEG saved to ${StorageDestination.displayName(this@MainActivity)}")
                        }
                        rawCameraClosing = true
                        controller.close {
                            runOnUiThread {
                                rawCameraClosing = false
                                if (!isFinishing && !isDestroyed &&
                                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                                    ::previewView.isInitialized && previewView.isAttachedToWindow &&
                                    previewView.width > 0 && previewView.height > 0
                                ) {
                                    startCamera()
                                }
                            }
                        }
                    }
                }

                override fun onError(message: String) {
                    runOnUiThread {
                        if (rawCaptureController !== controller) return@runOnUiThread
                        rawCaptureController = null
                        toast(message)
                        rawCameraClosing = true
                        controller.close {
                            runOnUiThread {
                                rawCameraClosing = false
                                if (!isFinishing && !isDestroyed &&
                                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                                    ::previewView.isInitialized && previewView.isAttachedToWindow &&
                                    previewView.width > 0 && previewView.height > 0
                                ) {
                                    startCamera()
                                }
                            }
                        }
                    }
                }
            },
            rawSize,
            exposureCompensation,
            physicalCameraId
        )
        rawCaptureController = controller
        toast("Preparing RAW camera…")
        controller.start()
    }

    /**
     * Enumerates every Camera2 lens rather than assuming the first rear lens
     * represents the whole device. This is a diagnostic foundation only:
     * it does not open a camera or interrupt the active CameraX preview.
     */
    /**
     * Labels the RAW control from the capabilities Android actually advertises.
     * Keep it tappable when unsupported so users can still open the diagnostic report.
     */
    private fun refreshRawCaptureButton() {
        if (!::rawCaptureButton.isInitialized) return
        if (videoMode) {
            rawCaptureButton.text = "RAW · PHOTO ONLY"
            rawCaptureButton.alpha = 0.78f
            rawCaptureButton.contentDescription =
                "RAW and DNG capture are still photos. Switch to photo mode and the rear camera to inspect RAW support."
            return
        }
        if (frontCamera) {
            rawCaptureButton.text = "RAW · BACK ONLY"
            rawCaptureButton.alpha = 0.78f
            rawCaptureButton.contentDescription =
                "RAW and DNG capture are available only from the rear camera. Switch to the rear camera to inspect RAW support."
            return
        }
        if (!rawAvailabilityChecked) {
            rawCaptureButton.text = if (rawAvailabilityScanInProgress) "RAW · CHECKING" else "RAW · CHECK"
            rawCaptureButton.alpha = 0.78f
            rawCaptureButton.contentDescription =
                "Checking rear-camera RAW_SENSOR capability without interrupting the preview."
            if (!rawAvailabilityScanInProgress) {
                rawAvailabilityScanInProgress = true
                try {
                    rawCapabilityExecutor.execute {
                        val availability = inspectRearRawAvailability()
                        mainHandler.post {
                            rawAvailability = availability
                            rawAvailabilityChecked = true
                            rawAvailabilityScanInProgress = false
                            if (!isFinishing && !isDestroyed) refreshRawCaptureButton()
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    rawAvailabilityScanInProgress = false
                    rawAvailability = RearRawAvailability.UNKNOWN
                    rawAvailabilityChecked = true
                    rawCaptureButton.text = "RAW · CHECK"
                    rawCaptureButton.contentDescription =
                        "RAW sensor availability could not be checked; tap for diagnostics."
                }
            }
            return
        }

        rawCaptureButton.text = when (rawAvailability) {
            RearRawAvailability.AVAILABLE -> "RAW + JPEG"
            RearRawAvailability.UNSUPPORTED -> "RAW · UNSUPPORTED"
            RearRawAvailability.UNKNOWN -> "RAW · CHECK"
        }
        rawCaptureButton.alpha = if (rawAvailability == RearRawAvailability.AVAILABLE) 1f else 0.78f
        rawCaptureButton.contentDescription = when (rawAvailability) {
            RearRawAvailability.AVAILABLE -> "Capture a RAW DNG and matching JPEG"
            RearRawAvailability.UNSUPPORTED ->
                "RAW DNG is not advertised by this device; tap to view camera diagnostics"
            RearRawAvailability.UNKNOWN ->
                "RAW sensor availability could not be confirmed; tap to inspect camera diagnostics"
        }
    }

    /**
     * Reads static Camera2 metadata away from the main thread. A metadata query
     * failure remains UNKNOWN rather than being misreported as unsupported.
     */
    private fun inspectRearRawAvailability(): RearRawAvailability = runCatching {
        val manager = applicationContext.getSystemService(CAMERA_SERVICE) as CameraManager
        val probes = mutableListOf<CameraRawProbe>()
        manager.cameraIdList.forEach { id ->
            try {
                val chars = manager.getCameraCharacteristics(id)
                when (chars.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> {
                        val capabilities = chars.get(
                            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                        )?.toSet().orEmpty()
                        val rawSizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                            ?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                            .orEmpty()
                        probes += CameraRawProbe(
                            isRearCamera = true,
                            querySucceeded = true,
                            rawCapabilityAdvertised =
                                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in capabilities,
                            rawOutputSizeCount = rawSizes.count { it.width > 0 && it.height > 0 }
                        )

                        // Match the full RAW capture inventory: a logical rear camera can
                        // expose RAW only on a physical sensor routed through its parent.
                        // Physical characteristics are queryable by ID on Android 10+.
                        val isLogicalMultiCamera =
                            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in capabilities
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isLogicalMultiCamera) {
                            chars.physicalCameraIds.sorted().forEach { physicalId ->
                                try {
                                    val physical = manager.getCameraCharacteristics(physicalId)
                                    val physicalCapabilities = physical.get(
                                        CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                                    )?.toSet().orEmpty()
                                    val physicalRawSizes = physical.get(
                                        CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
                                    )?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR).orEmpty()
                                    probes += CameraRawProbe(
                                        isRearCamera = true,
                                        querySucceeded = true,
                                        rawCapabilityAdvertised =
                                            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in physicalCapabilities,
                                        rawOutputSizeCount = physicalRawSizes.count {
                                            it.width > 0 && it.height > 0
                                        }
                                    )
                                } catch (_: Exception) {
                                    // A failed physical-sensor query must keep the result UNKNOWN.
                                    probes += CameraRawProbe(isRearCamera = null, querySucceeded = false)
                                }
                            }
                        }
                    }
                    CameraCharacteristics.LENS_FACING_FRONT,
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> {
                        // Known non-rear cameras cannot contribute a rear RAW route.
                        probes += CameraRawProbe(isRearCamera = false, querySucceeded = true)
                    }
                    else -> {
                        // A missing/unknown facing value may hide another rear camera.
                        probes += CameraRawProbe(isRearCamera = null, querySucceeded = true)
                    }
                }
            } catch (_: Exception) {
                // A failed camera query is unknown, not proof that RAW is unsupported.
                probes += CameraRawProbe(isRearCamera = null, querySucceeded = false)
            }
        }
        CameraRawSupport.availability(probes)
    }.getOrDefault(RearRawAvailability.UNKNOWN)

    private fun showRawCapabilities() {
        if (!hasCameraPermission()) {
            toast("Camera permission is required to inspect RAW capabilities.")
            return
        }

        try {
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val report = buildString {
                appendLine("DEVICE RAW SENSOR INVENTORY")
                appendLine("Each entry is a separate Camera2 camera ID.")
                appendLine()

                var rearRawCameraCount = 0
                var rearRawSizeCount = 0
                var frontRawCameraCount = 0
                var frontRawSizeCount = 0
                var queryFailureCount = 0
                var inspectedCameraCount = 0

                manager.cameraIdList.forEach { cameraId ->
                    try {
                        val chars = manager.getCameraCharacteristics(cameraId)
                        inspectedCameraCount++
                        val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
                        val facing = when (lensFacing) {
                            CameraCharacteristics.LENS_FACING_BACK -> "Rear"
                            CameraCharacteristics.LENS_FACING_FRONT -> "Front"
                            CameraCharacteristics.LENS_FACING_EXTERNAL -> "External"
                            else -> "Unknown"
                        }
                        val capabilities = chars.get(
                            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                        )?.toSet().orEmpty()
                        val advertisesRaw = capabilities.contains(
                            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW
                        )
                        val streamMap = chars.get(
                            CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
                        )
                        // Android 12+ has a separate stream map for maximum-resolution
                        // sensor mode. It must never be mixed with default-mode outputs.
                        val maximumResolutionMap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                        } else null
                        val maximumResolutionRawSizes = maximumResolutionMap
                            ?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                            ?.filter { it.width > 0 && it.height > 0 }
                            ?.distinctBy { it.width to it.height }
                            ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
                            .orEmpty()
                        val availableRequestKeys = chars.availableCaptureRequestKeys.orEmpty()
                        val pixelModeRequestAdvertised = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            availableRequestKeys.contains(CaptureRequest.SENSOR_PIXEL_MODE)
                        val ultraHighResolutionAdvertised = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR)
                        val maximumPixelArray = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)
                        } else null
                        // Report both stream maps independently from the RAW capability flag.
                        // Some vendor HALs expose inconsistent metadata; showing both
                        // values makes that mismatch diagnosable without treating sizes
                        // alone as permission to attempt a genuine RAW capture.
                        val rawSizes = streamMap
                            ?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                            ?.filter { it.width > 0 && it.height > 0 }
                            ?.distinctBy { it.width to it.height }
                            ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
                            .orEmpty()
                        val usableRawSizes = if (advertisesRaw) rawSizes else emptyList()
                        val maxRawStreams = chars.get(
                            CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_RAW
                        )
                        val pixelArray = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)

                        if (usableRawSizes.isNotEmpty()) {
                            when (lensFacing) {
                                CameraCharacteristics.LENS_FACING_BACK -> {
                                    rearRawCameraCount++
                                    rearRawSizeCount += usableRawSizes.size
                                }
                                CameraCharacteristics.LENS_FACING_FRONT -> {
                                    frontRawCameraCount++
                                    frontRawSizeCount += usableRawSizes.size
                                }
                            }
                        }

                        appendLine("$facing camera · ID $cameraId")
                        appendLine("RAW capability: " + if (advertisesRaw) "Advertised" else "Not advertised")
                        appendLine("RAW_SENSOR sizes reported by stream map: " + if (rawSizes.isEmpty()) {
                            "None reported"
                        } else {
                            rawSizes.joinToString { "${it.width}×${it.height}" }
                        })
                        appendLine("Usable RAW path (capability + sizes): " +
                            if (usableRawSizes.isNotEmpty()) "Yes" else "No")
                        if (rawSizes.isNotEmpty() && !advertisesRaw) {
                            appendLine("Metadata warning: sizes are listed, but RAW capability is absent; FusionCam will not treat this as a supported RAW path.")
                        }
                        appendLine("Maximum simultaneous RAW streams: ${maxRawStreams ?: "Not reported"}")
                        appendLine("Sensor pixel array (default mode): " + (pixelArray?.let { "${it.width}×${it.height}" } ?: "Not reported"))
                        appendLine("Maximum-resolution sensor mode: " + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "API available" else "Requires Android 12+")
                        appendLine("ULTRA_HIGH_RESOLUTION_SENSOR capability: " + if (ultraHighResolutionAdvertised) "Advertised" else "Not advertised")
                        appendLine("SENSOR_PIXEL_MODE request key: " + if (pixelModeRequestAdvertised) "Advertised" else "Not advertised")
                        appendLine("RAW_SENSOR sizes in maximum-resolution map: " + if (maximumResolutionRawSizes.isEmpty()) {
                            "None reported"
                        } else {
                            maximumResolutionRawSizes.joinToString { "${it.width}×${it.height}" }
                        })
                        appendLine("Maximum-resolution pixel array: " + (maximumPixelArray?.let { "${it.width}×${it.height}" } ?: "Not reported"))
                        if (maximumResolutionRawSizes.isNotEmpty() && !advertisesRaw) {
                            appendLine("Warning: maximum-resolution sizes alone do not establish DNG support; RAW capability and valid capture metadata must also be verified.")
                        }
                        appendLine()
                    } catch (error: Exception) {
                        queryFailureCount++
                        appendLine("Camera ID $cameraId: inspection failed (${error.javaClass.simpleName})")
                        appendLine()
                    }
                }

                appendLine("SUMMARY")
                appendLine("Camera IDs reported by Android: ${manager.cameraIdList.size}")
                appendLine("Camera IDs inspected successfully: $inspectedCameraCount")
                appendLine("Rear cameras advertising usable RAW_SENSOR output: $rearRawCameraCount")
                appendLine("Rear RAW_SENSOR size entries: $rearRawSizeCount")
                appendLine("Front cameras advertising RAW_SENSOR output (not used by FusionCam): $frontRawCameraCount")
                appendLine("Front RAW_SENSOR size entries: $frontRawSizeCount")
                appendLine("Camera inspection failures: $queryFailureCount")
                appendLine()
                appendLine("This is a capability inventory, not a successful capture test.")
                append("FusionCam includes a Camera2 RAW_SENSOR capture path with timestamp-matched DNG writing, selectable advertised RAW sizes, and automatic-exposure compensation. Hardware capture and DNG output still require physical-device validation. ProRes RAW is a separate video format and is not created by this still-photo pipeline.")
            }

            AlertDialog.Builder(this)
                .setTitle("RAW / DNG · Camera Inventory")
                .setMessage(report)
                .setPositiveButton("CLOSE", null)
                .show()
        } catch (e: Exception) {
            toast("Could not inspect RAW support: ${e.message ?: "camera unavailable"}")
        }
    }

    private fun showStorageReport() {
        try {
            val stats = android.os.StatFs(filesDir.absolutePath)
            val available = stats.availableBytes
            val total = stats.totalBytes
            val jpegEstimate = 6L * 1024L * 1024L
            val dngEstimate = 30L * 1024L * 1024L
            val standardVideoPerMinute = 300L * 1024L * 1024L
            val rawVideoPerMinute = 3L * 1024L * 1024L * 1024L

            fun count(bytesPerItem: Long): String = (available / bytesPerItem).toString()

            val destination = StorageDestination.displayName(this)
            val pendingCount = pendingExternalCaptureFiles().size
            val pendingRawPairCount = PendingRawPairStore.all(this).size
            val report = buildString {
                appendLine("SAVE DESTINATION")
                appendLine(destination)
                appendLine("Pending recovery captures: ${pendingCount + pendingRawPairCount}")
                appendLine("  Photos/videos: $pendingCount · RAW pairs: $pendingRawPairCount")
                appendLine()
                appendLine("INTERNAL PHONE STORAGE")
                appendLine("Available: ${android.text.format.Formatter.formatFileSize(this@MainActivity, available)}")
                appendLine("Total: ${android.text.format.Formatter.formatFileSize(this@MainActivity, total)}")
                appendLine()
                appendLine("ROUGH CAPACITY ESTIMATES")
                appendLine("JPEG photos: about ${count(jpegEstimate)}")
                appendLine("DNG RAW photos: about ${count(dngEstimate)}")
                appendLine("Standard video: about ${count(standardVideoPerMinute)} minutes")
                appendLine("RAW video planning: about ${count(rawVideoPerMinute)} minutes")
                appendLine()
                appendLine("Estimates use planning averages, not measured FusionCam file sizes.")
                append("RAW video is a future planning estimate only; FusionCam does not currently record RAW video or ProRes RAW.")
            }

            AlertDialog.Builder(this)
                .setTitle("STORAGE · CAPACITY")
                .setMessage(report)
                .setNegativeButton("RECOVER PENDING") { _, _ -> showPendingExternalRecoveryDialog() }
                .setNeutralButton("CHANGE SAVE LOCATION") { _, _ -> showStorageDestinationDialog() }
                .setPositiveButton("CLOSE", null)
                .show()
        } catch (error: Exception) {
            toast("Could not read available storage.")
        }
    }

    /**
     * Lists private staging files left behind when a removable-storage copy
     * could not complete. Files are only removed by StorageDestination after
     * a verified successful copy.
     */
    private fun pendingExternalCaptureFiles(): List<File> {
        val directory = File(filesDir, "pending_external")
        return directory.listFiles()
            ?.filter { it.isFile && it.length() > 0L &&
                (it.extension.equals("jpg", true) || it.extension.equals("mp4", true)) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    private fun showPendingExternalRecoveryDialog() {
        val pendingFiles = pendingExternalCaptureFiles()
        val pendingRawPairs = PendingRawPairStore.all(this)
        if (pendingFiles.isEmpty() && pendingRawPairs.isEmpty()) {
            toast("No pending captures need recovery.")
            return
        }
        if (StorageDestination.mode(this) != StorageDestination.MODE_EXTERNAL ||
            StorageDestination.treeUri(this) == null
        ) {
            AlertDialog.Builder(this)
                .setTitle("RECOVER PENDING CAPTURES")
                .setMessage("Choose an SD card or USB folder as the save destination before recovering these files. Originals remain safely inside FusionCam until copying succeeds.")
                .setPositiveButton("CHOOSE STORAGE") { _, _ -> showStorageDestinationDialog() }
                .setNegativeButton("CLOSE", null)
                .show()
            return
        }
        val fileLabels = pendingFiles.map { file ->
            val type = if (file.extension.equals("mp4", true)) "VIDEO" else "PHOTO"
            "$type · ${file.name.substringAfter('_', file.name)} · ${android.text.format.Formatter.formatFileSize(this, file.length())}"
        }
        val rawLabels = pendingRawPairs.mapIndexed { index, pair ->
            val dngName = pair.dngUri.lastPathSegment?.substringAfterLast('/') ?: "DNG"
            "RAW pair ${index + 1} · $dngName + JPEG"
        }
        val labels = (fileLabels + rawLabels).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("PENDING CAPTURES · ${labels.size}")
            .setItems(labels) { _, which ->
                if (which < pendingFiles.size) {
                    val source = pendingFiles[which]
                    val isVideo = source.extension.equals("mp4", true)
                    val displayName = source.name.substringAfter('_', source.name)
                    val folder = if (isVideo) "Movies/FusionCam" else "Pictures/FusionCam"
                    val mimeType = if (isVideo) "video/mp4" else "image/jpeg"
                    toast("Recovering capture to selected external storage…")
                    try {
                        storageExecutor.execute {
                            val copied = StorageDestination.copyCaptureToExternal(applicationContext, source, folder, displayName, mimeType)
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) {
                                    toast(if (copied) "Capture recovered successfully." else "Recovery failed. The original remains inside FusionCam.")
                                    if (copied) showPendingExternalRecoveryDialog()
                                }
                            }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        toast("Recovery could not start. The original remains inside FusionCam.")
                    }
                } else {
                    val pair = pendingRawPairs[which - pendingFiles.size]
                    toast("Recovering matched DNG + JPEG pair…")
                    try {
                        storageExecutor.execute {
                            val copied = StorageDestination.copyMediaPairToExternal(applicationContext, pair.dngUri, pair.jpegUri)
                            if (copied) PendingRawPairStore.remove(this, pair)
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) {
                                    toast(if (copied) "RAW + JPEG pair recovered successfully." else "RAW recovery failed. Both internal originals are retained.")
                                    if (copied) showPendingExternalRecoveryDialog()
                                }
                            }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        toast("Recovery could not start. Both internal originals are retained.")
                    }
                }
            }
            .setNegativeButton("CLOSE", null)
            .show()
    }

    /**
     * Performs a small write/read/delete check before switching the active
     * destination. A folder can be selectable in Android's picker but still
     * be unavailable for writes (for example, a disconnected or restricted USB
     * volume). Never replace the current destination until this check passes.
     */
    private fun verifyExternalStorageWriteAccess(treeUri: Uri): Boolean {
        var probe: DocumentFile? = null
        return try {
            val root = DocumentFile.fromTreeUri(this, treeUri)
                ?: return false
            if (!root.isDirectory || !root.canWrite()) return false

            probe = root.createFile(
                "application/octet-stream",
                ".fusioncam-check-${java.util.UUID.randomUUID()}.tmp"
            ) ?: return false

            val marker = 0x46
            contentResolver.openOutputStream(probe.uri, "w")?.use { output ->
                output.write(marker)
                output.flush()
            } ?: return false

            val verified = contentResolver.openInputStream(probe.uri)?.use { input ->
                input.read() == marker
            } ?: false

            // A folder is not a safe capture destination if the provider can
            // create files but cannot remove its own temporary files. Treat a
            // failed cleanup as a failed probe so we never silently leave test
            // artifacts on a user's SD card or USB drive.
            val activeProbe = probe ?: return false
            val cleaned = activeProbe.delete() || !activeProbe.exists()
            verified && cleaned
        } catch (_: Exception) {
            false
        } finally {
            // Retry cleanup after any write/read/delete exception. This probe
            // contains no user data and must never be retained intentionally.
            try {
                probe?.takeIf { it.exists() }?.delete()
            } catch (_: Exception) {
                // Do not mask the original validation result.
            }
        }
    }

    private fun showStorageDestinationDialog() {
        val choices = arrayOf("Internal storage", "External storage (SD card / USB drive)")
        val selected = if (StorageDestination.mode(this) == StorageDestination.MODE_EXTERNAL) 1 else 0
        AlertDialog.Builder(this)
            .setTitle("SAVE LOCATION")
            .setSingleChoiceItems(choices, selected) { dialog, which ->
                if (which == 0) {
                    StorageDestination.setInternal(this)
                    dialog.dismiss()
                    toast("Internal storage selected.")
                } else {
                    dialog.dismiss()
                    externalStoragePicker.launch(StorageDestination.treeUri(this))
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun openGallery() {
        AlertDialog.Builder(this)
            .setTitle("OPEN GALLERY")
            .setItems(arrayOf("PHOTOS", "VIDEOS")) { _, which ->
                if (which == 0) {
                    openMediaCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*", "Choose a photo")
                } else {
                    openMediaCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*", "Choose a video")
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    /**
     * Opens the complete system MediaStore collection for the requested media
     * type. This deliberately avoids ACTION_VIEW on a single latest-capture URI,
     * which made the Gallery control appear to contain only one item.
     */
    private fun openMediaCollection(collection: Uri, mimeType: String, chooserTitle: String) {
        val galleryIntent = android.content.Intent(
            android.content.Intent.ACTION_PICK,
            collection
        ).apply {
            type = mimeType
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        try {
            startActivity(galleryIntent)
        } catch (_: Exception) {
            // Fall back to Android's document/media picker on devices without
            // an OEM ACTION_PICK handler for this collection.
            val pickerIntent = android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).apply {
                type = mimeType
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(android.content.Intent.createChooser(pickerIntent, chooserTitle))
            } catch (_: Exception) {
                toast("No gallery app found")
            }
        }
    }

    /**
     * Stages captures privately until a removable-storage copy is verified.
     * filesDir is persistent app storage; cacheDir may be purged before a
     * failed external copy can be retried or recovered.
     */
    private fun createExternalStagingFile(displayName: String): File {
        val directory = File(filesDir, "pending_external")
        check(directory.isDirectory || directory.mkdirs()) {
            "Could not create the internal recovery folder."
        }
        // Multiple captures can happen within one second. Never reuse a
        // staging filename: an older failed copy may still need recovery.
        return File(directory, "${java.util.UUID.randomUUID()}_$displayName")
    }

    /** Copies completed media to removable storage without blocking the camera/UI thread. */
    private fun copyExternalCaptureAsync(
        source: File,
        relativeFolder: String,
        displayName: String,
        mimeType: String,
        successMessage: String,
        failureMessage: String
    ) {
        try {
            storageExecutor.execute {
                val copied = StorageDestination.copyCaptureToExternal(
                    applicationContext, source, relativeFolder, displayName, mimeType
                )
                runOnUiThread {
                    // A removable-storage copy may finish after the camera screen
                    // has been closed. Never post UI feedback to a dead Activity.
                    if (!isFinishing && !isDestroyed) {
                        toast(if (copied) successMessage else failureMessage)
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // The Activity is shutting down; keep the completed capture in its
            // temporary location rather than crashing on a rejected task.
            if (!isFinishing && !isDestroyed) {
                toast("Storage copy could not be queued; the capture remains available internally.")
            }
        }
    }

    private fun hasCameraPermission() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun stamp() = formatCaptureTimestamp(System.currentTimeMillis())
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun text(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER
    }
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 12f; isAllCaps = false
        setTextColor(Color.WHITE); setBackgroundColor(0x55333333)
        setOnClickListener { action() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun circleBackground(recordingNow: Boolean = false): android.graphics.drawable.Drawable {
        val outer = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(if (recordingNow) 0xFFE53935.toInt() else 0x66000000)
            setStroke(dp(4), Color.WHITE)
        }
        val inner = android.graphics.drawable.GradientDrawable().apply {
            shape = if (recordingNow) android.graphics.drawable.GradientDrawable.RECTANGLE
                else android.graphics.drawable.GradientDrawable.OVAL
            cornerRadius = if (recordingNow) dp(5).toFloat() else 0f
            setColor(if (recordingNow) Color.WHITE else if (videoMode) 0xFFE53935.toInt() else Color.WHITE)
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(outer, inner)).apply {
            val inset = if (recordingNow) dp(25) else dp(11)
            setLayerInset(1, inset, inset, inset, inset)
        }
    }

    private fun setRecordingVisual(recordingNow: Boolean) {
        if (!::shutterButton.isInitialized) return
        shutterButton.background = circleBackground(recordingNow)
        shutterButton.text = ""
        shutterButton.contentDescription = when {
            recordingNow -> "Stop video recording"
            videoMode -> "Start video recording"
            else -> "Take photo"
        }
    }
    /**
     * Invalidates pending focus callbacks and removes the transient reticle.
     * A focus future can complete after this Activity has left the foreground;
     * it must not update stale UI or leave a delayed callback attached to it.
     */
    private fun clearFocusFeedback() {
        focusRequestId++
        focusIndicatorHideRunnable?.let { runnable ->
            if (::focusIndicator.isInitialized) focusIndicator.removeCallbacks(runnable)
        }
        focusIndicatorHideRunnable = null
        if (::focusIndicator.isInitialized) focusIndicator.visibility = View.GONE
    }

    override fun onStop() {
        // Do not keep the device awake after the camera screen is no longer visible.
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Invalidate any asynchronous camera bind still waiting for CameraX.
        cameraStartRequestId++
        clearFocusFeedback()
        exposureRequestId++
        // Never allow a delayed microphone permission result to start recording
        // after the camera screen has left the foreground.
        pendingVideoStart = false
        pendingVideoStartAfterCameraReady = false
        // Leaving the camera screen cancels its countdown silently; a toast
        // here would be confusing when the user intentionally switches apps.
        cancelPendingTimer(notifyUser = false)
        // A constrained high-speed Camera2 session must be stopped before the Activity backgrounds.
        if (highSpeedController != null) {
            stopHighSpeedRecording()
        } else if (activeHighSpeedMode != null) {
            activeHighSpeedMode = null
            highSpeedStartWhenSurfaceAvailable = false
            highSpeedPreviewView.visibility = View.GONE
            previewView.visibility = View.VISIBLE
        }
        // Lifecycle stop is not a bitrate retry opportunity.
        if (recording != null) recordingStopRequested = true
        // Finish an active recording cleanly when the camera screen leaves foreground.
        recording?.stop()
        // Release an in-flight exclusive Camera2 RAW session when leaving the screen.
        // Defer the next CameraX bind until Camera2 confirms device shutdown; otherwise
        // a quick app switch/resume can race the old session and leave preview unavailable.
        rawCaptureController?.let { controller ->
            rawCaptureController = null
            rawCameraClosing = true
            controller.close {
                runOnUiThread {
                    rawCameraClosing = false
                    if (!isFinishing && !isDestroyed &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                        ::previewView.isInitialized && previewView.isAttachedToWindow &&
                        previewView.width > 0 && previewView.height > 0
                    ) {
                        startCamera()
                    }
                }
            }
        }
        // Stop preview analysis as well as the camera when the Activity backgrounds.
        suspendAiAnalysis()
        cameraBindingInProgress = false
        videoCaptureBound = false
        pendingVideoStartRetry = false
        cameraProvider?.unbindAll()
        camera = null
        previewUseCase = null
        super.onStop()
    }

    override fun onPause() {
        stopFlashFocusAssist()
        persistUserSettings()
        super.onPause()
    }

    override fun onDestroy() {
        stopFlashFocusAssist()
        cameraStartRequestId++
        timerRunnable?.let { mainHandler.removeCallbacks(it) }
        timerRunnable = null
        recordingTimerRunnable?.let { mainHandler.removeCallbacks(it) }
        recordingTimerRunnable = null
        if (highSpeedController != null) stopHighSpeedRecording()
        if (recording != null) recordingStopRequested = true
        recording?.stop()
        recording = null
        recordingStartReceived = false
        rawCaptureController?.close()
        rawCaptureController = null
        suspendAiAnalysis()
        cameraProvider?.unbindAll()
        camera = null
        previewUseCase = null
        imageCapture = null
        videoCapture = null
        cameraProvider = null
        sceneAnalysisExecutor.shutdown()
        cameraExecutor.shutdown()
        storageExecutor.shutdown()
        rawCapabilityExecutor.shutdown()
        super.onDestroy()
    }
}