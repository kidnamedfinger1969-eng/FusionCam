package com.fusioncam

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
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
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var cameraExecutor: ExecutorService
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var videoMode = false
    private var frontCamera = false
    private var flashOn = false
    private var zoomRatio = 1f
    private var exposureIndex = 0
    private var pendingVideoStart = false
    private lateinit var modeButton: Button
    private lateinit var shutterButton: Button
    private lateinit var flashButton: Button
    private lateinit var zoomLabel: TextView
    private lateinit var exposureLabel: TextView
    private lateinit var zoomSeekBar: SeekBar
    private lateinit var exposureSeekBar: SeekBar
    private var exposureStepEv = 0f
    private lateinit var videoQualityButton: Button
    private lateinit var photoQualityButton: Button
    private lateinit var timerButton: Button
    private var selectedJpegQuality = 100
    private val mainHandler = Handler(Looper.getMainLooper())
    private var selectedTimerSeconds = 0
    private var timerRemaining = 0
    private var timerTriggered = false
    private var timerRunnable: Runnable? = null
    private var supportedVideoQualities: List<Quality> = emptyList()
    private var selectedVideoQuality: Quality = Quality.FHD
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.CAMERA] == true) startCamera()
        else if (!hasCameraPermission()) toast("Camera permission is required for FusionCam.")
        if (pendingVideoStart) {
            pendingVideoStart = false
            if (result[Manifest.permission.RECORD_AUDIO] == true && hasCameraPermission()) {
                captureOrRecord()
            } else {
                toast("Microphone permission is needed to record video with audio.")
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
        if (hasCameraPermission()) startCamera() else permissions.launch(arrayOf(Manifest.permission.CAMERA))
    }

    private fun buildCameraUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 18, 16, 12)
            setBackgroundColor(0x66000000)
        }
        flashButton = button("FLASH OFF") { cycleFlash() }.apply {
            textSize = 11f
            minHeight = 48
        }
        val title = text("FUSIONCAM", 17f, Color.WHITE).apply { gravity = Gravity.CENTER }
        val switch = button("↺") { switchCamera() }
        top.addView(flashButton, LinearLayout.LayoutParams(0, 48, 1f))
        top.addView(title, LinearLayout.LayoutParams(0, 48, 1.4f))
        top.addView(switch, LinearLayout.LayoutParams(0, 48, 0.7f))
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(12, 8, 12, 12)
            setBackgroundColor(0xCC101010.toInt())
        }
        zoomLabel = text("1.0×", 14f, Color.WHITE)
        panel.addView(zoomLabel)
        zoomSeekBar = SeekBar(this).apply {
            max = 1000
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) {
                    if (user) {
                        val state = camera?.cameraInfo?.zoomState?.value ?: return
                        val ratio = state.minZoomRatio + (state.maxZoomRatio - state.minZoomRatio) * p / 1000f
                        setZoom(ratio)
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        panel.addView(zoomSeekBar, LinearLayout.LayoutParams(-1, 28))
        exposureLabel = text("EXPOSURE  0", 12f, Color.WHITE)
        panel.addView(exposureLabel)
        exposureSeekBar = SeekBar(this).apply {
            max = 12
            progress = 6
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) {
                    if (user) {
                        val range = camera?.cameraInfo?.exposureState?.exposureCompensationRange ?: return
                        setExposure(p + range.lower)
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        panel.addView(exposureSeekBar, LinearLayout.LayoutParams(-1, 26))

        timerButton = button("PHOTO TIMER  ·  OFF") { cyclePhotoTimer() }.apply {
            textSize = 11f
            minHeight = 40
        }
        panel.addView(timerButton, LinearLayout.LayoutParams(-1, 40))

        photoQualityButton = button("PHOTO QUALITY  ·  MAX (100%)") { cyclePhotoQuality() }.apply {
            textSize = 11f
            minHeight = 40
        }
        panel.addView(photoQualityButton, LinearLayout.LayoutParams(-1, 40))

        videoQualityButton = button("VIDEO QUALITY  ·  AUTO") { cycleVideoQuality() }.apply {
            textSize = 11f
            minHeight = 40
            visibility = View.GONE
        }
        panel.addView(videoQualityButton, LinearLayout.LayoutParams(-1, 40))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        modeButton = button("PHOTO  ▾") { toggleMode() }.apply {
            textSize = 14f
            minHeight = 52
        }
        shutterButton = button("●") { captureOrRecord() }.apply {
            textSize = 30f
            setTextColor(Color.WHITE)
            background = circleBackground()
        }
        val gallery = button("GALLERY") { openGallery() }
        controls.addView(modeButton, LinearLayout.LayoutParams(0, 52, 1f))
        controls.addView(shutterButton, LinearLayout.LayoutParams(0, 64, 1.2f))
        controls.addView(gallery, LinearLayout.LayoutParams(0, 52, 1f))
        panel.addView(controls)
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)

        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val state = camera?.cameraInfo?.zoomState?.value ?: return false
                setZoom((state.zoomRatio * detector.scaleFactor).coerceIn(state.minZoomRatio, state.maxZoomRatio))
                return true
            }
        })
        var scalingGesture = false
        previewView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> scalingGesture = true
                MotionEvent.ACTION_UP -> {
                    if (!scalingGesture && event.pointerCount == 1) {
                        val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                        camera?.cameraControl?.startFocusAndMetering(
                            FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                .setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                        )
                    }
                    scalingGesture = false
                }
                MotionEvent.ACTION_CANCEL -> scalingGesture = false
            }
            scaleDetector.onTouchEvent(event)
            true
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setJpegQuality(selectedJpegQuality)
                .setFlashMode(if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
                .build()
            val selector = if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            try {
                supportedVideoQualities = QualitySelector.getSupportedQualities(provider.getCameraInfo(selector))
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
                    }
                    updateVideoQualityLabel()
                }
                val recorderSelector = if (supportedVideoQualities.isEmpty()) {
                    QualitySelector.from(Quality.SD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
                } else {
                    QualitySelector.from(selectedVideoQuality, FallbackStrategy.lowerQualityOrHigherThan(selectedVideoQuality))
                }
                val recorder = Recorder.Builder().setQualitySelector(recorderSelector).build()
                videoCapture = VideoCapture.withOutput(recorder)
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, preview, imageCapture, videoCapture)
                val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true
                flashButton.isEnabled = hasFlash
                if (!hasFlash) {
                    flashOn = false
                    flashButton.text = if (videoMode) "TORCH OFF" else "FLASH OFF"
                }
                camera?.cameraControl?.enableTorch(videoMode && flashOn && hasFlash)
                val zoomState = camera?.cameraInfo?.zoomState?.value
                if (zoomState != null) {
                    zoomRatio = zoomRatio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                    zoomSeekBar.progress = (((zoomRatio - zoomState.minZoomRatio) / (zoomState.maxZoomRatio - zoomState.minZoomRatio).coerceAtLeast(0.001f)) * 1000f).toInt().coerceIn(0, 1000)
                    zoomLabel.text = String.format(Locale.US, "%.1f×", zoomRatio)
                }
                val exposureState = camera?.cameraInfo?.exposureState
                val range = exposureState?.exposureCompensationRange
                exposureStepEv = exposureState?.exposureCompensationStep?.toFloat() ?: 0f
                if (range != null) {
                    exposureSeekBar.max = (range.upper - range.lower).coerceAtLeast(0)
                    exposureIndex = 0.coerceIn(range.lower, range.upper)
                    exposureSeekBar.progress = exposureIndex - range.lower
                    camera?.cameraControl?.setExposureCompensationIndex(exposureIndex)
                    updateExposureLabel()
                    exposureSeekBar.isEnabled = range.lower != range.upper
                } else {
                    exposureLabel.text = "EXPOSURE  N/A"
                    exposureSeekBar.isEnabled = false
                }
            } catch (e: Exception) { toast("Camera unavailable: ${e.message}") }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun captureOrRecord() {
        // While a video is already recording, the shutter must stop it immediately.
        // The self-timer applies only to starting a capture, never to stopping a recording.
        if (videoMode && recording != null && timerRunnable == null) {
            timerTriggered = false
            shutterButton.isEnabled = false
            shutterButton.text = "…"
            recording?.stop()
            return
        }
        if (timerRunnable != null) {
            timerRunnable?.let { mainHandler.removeCallbacks(it) }
            timerRunnable = null
            shutterButton.isEnabled = true
            shutterButton.text = "●"
            toast("Photo timer cancelled")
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
                        shutterButton.text = timerRemaining.toString()
                        mainHandler.postDelayed(this, 1000L)
                    } else {
                        timerRunnable = null
                        timerTriggered = true
                        shutterButton.isEnabled = true
                        shutterButton.text = "●"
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
                recording?.stop()
                return
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                pendingVideoStart = true
                permissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                return
            }
            val name = "FusionCam_${stamp()}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FusionCam")
            }
            val output = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(values).build()
            var pending = videoCapture?.output?.prepareRecording(this, output)?.withAudioEnabled()
            recording = pending?.start(ContextCompat.getMainExecutor(this)) { event ->
                if (event is VideoRecordEvent.Start) {
                    shutterButton.text = "■"
                    camera?.cameraControl?.enableTorch(flashOn)
                } else if (event is VideoRecordEvent.Finalize) {
                    camera?.cameraControl?.enableTorch(videoMode && flashOn)
                    recording = null
                    shutterButton.isEnabled = true
                    shutterButton.text = "●"
                    if (!event.hasError()) toast("Video saved to Movies/FusionCam")
                    else toast("Video failed: ${event.error}")
                }
            }
        } else {
            timerTriggered = false
            val capture = imageCapture ?: return
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "FusionCam_${stamp()}.jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FusionCam")
            }
            val output = ImageCapture.OutputFileOptions.Builder(
                contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ).build()
            capture.takePicture(output, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) = runOnUiThread { toast("Photo saved to Pictures/FusionCam") }
                override fun onError(exception: ImageCaptureException) = runOnUiThread { toast("Photo failed: ${exception.message}") }
            })
        }
    }

    private fun toggleMode() {
        if (recording != null) {
            toast("Stop recording before changing camera mode.")
            return
        }
        videoMode = !videoMode
        camera?.cameraControl?.enableTorch(videoMode && flashOn)
        flashButton.text = if (videoMode) { if (flashOn) "TORCH ON" else "TORCH OFF" } else { if (flashOn) "FLASH ON" else "FLASH OFF" }
        modeButton.text = if (videoMode) "VIDEO  ▾" else "PHOTO  ▾"
        videoQualityButton.visibility = if (videoMode) View.VISIBLE else View.GONE
        photoQualityButton.visibility = if (videoMode) View.GONE else View.VISIBLE
        timerButton.visibility = View.VISIBLE
        updateTimerButtonLabel()
        shutterButton.text = "●"
    }

    private fun cyclePhotoTimer() {
        selectedTimerSeconds = when (selectedTimerSeconds) {
            0 -> 3
            3 -> 5
            5 -> 10
            else -> 0
        }
        updateTimerButtonLabel()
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
        videoQualityButton.text = "VIDEO QUALITY  ·  " + label
    }

    private fun cycleVideoQuality() {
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
        updateVideoQualityLabel()
        startCamera()
    }

    private fun cycleFlash() {
        if (camera?.cameraInfo?.hasFlashUnit() != true) {
            toast("Flash or torch is not available on this camera.")
            return
        }
        flashOn = !flashOn
        flashButton.text = if (videoMode) { if (flashOn) "TORCH ON" else "TORCH OFF" } else { if (flashOn) "FLASH ON" else "FLASH OFF" }
        imageCapture?.flashMode = if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        camera?.cameraControl?.enableTorch(videoMode && flashOn)
    }

    private fun switchCamera() {
        if (recording != null) { toast("Stop recording before switching cameras"); return }
        frontCamera = !frontCamera
        startCamera()
    }

    private fun setZoom(value: Float) {
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        zoomRatio = value.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        camera?.cameraControl?.setZoomRatio(zoomRatio)
        val span = (state.maxZoomRatio - state.minZoomRatio).coerceAtLeast(0.001f)
        zoomSeekBar.progress = (((zoomRatio - state.minZoomRatio) / span) * 1000f).toInt().coerceIn(0, 1000)
        zoomLabel.text = String.format(Locale.US, "%.1f×", zoomRatio)
    }

    private fun setExposure(index: Int) {
        val state = camera?.cameraInfo?.exposureState ?: return
        val range = state.exposureCompensationRange
        val actual = index.coerceIn(range.lower, range.upper)
        camera?.cameraControl?.setExposureCompensationIndex(actual)
        exposureIndex = actual
        exposureSeekBar.progress = actual - range.lower
        updateExposureLabel()
    }

    private fun updateExposureLabel() {
        val ev = exposureIndex * exposureStepEv
        val formatted = if (ev > 0f) "+%.1f".format(Locale.US, ev) else "%.1f".format(Locale.US, ev)
        exposureLabel.text = "EXPOSURE  $formatted EV"
    }

    private fun openGallery() {
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try { startActivity(intent) } catch (_: Exception) { toast("No gallery app found") }
    }

    private fun hasCameraPermission() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun text(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER
    }
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 12f; isAllCaps = false
        setTextColor(Color.WHITE); setBackgroundColor(0x55333333)
        setOnClickListener { action() }
    }
    private fun circleBackground(): android.graphics.drawable.Drawable {
        return android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(0xFFE53935.toInt())
            setStroke(5, Color.WHITE)
        }
    }
    override fun onDestroy() {
        timerRunnable?.let { mainHandler.removeCallbacks(it) }
        timerRunnable = null
        super.onDestroy()
        recording?.stop()
        cameraExecutor.shutdown()
    }
}
