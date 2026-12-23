package com.fusioncam

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Range
import android.view.Surface
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.io.File

/**
 * Dedicated Camera2 constrained-high-speed recording path.
 *
 * It intentionally lives outside CameraX Recorder: Camera2 requires a
 * CameraConstrainedHighSpeedCaptureSession and a repeating burst created by
 * createHighSpeedRequestList(). The supplied preview Surface and output file
 * are owned by this controller until it finishes.
 */
internal class HighSpeedVideoRecordingController(
    context: Context,
    private val mode: HighSpeedVideoRecordingMode,
    private val previewSurface: Surface,
    private val outputFile: File,
    private val orientationHintDegrees: Int,
    private val listener: Listener
) : Closeable {

    interface Listener {
        fun onStarted()
        /** Rolling camera sensor cadence from SENSOR_TIMESTAMP, not encoded-file FPS. */
        fun onCaptureRate(fps: Double)
        fun onStopped(
            file: File,
            success: Boolean,
            errorMessage: String?,
            encodedFrameRate: EncodedVideoFrameRateStats?
        )
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("FusionCam-120FPS").apply { start() }
    private val handler = Handler(thread.looper)

    @Volatile private var stopping = false
    @Volatile private var recordingStarted = false
    private var device: CameraDevice? = null
    private var session: CameraConstrainedHighSpeedCaptureSession? = null
    private var mediaRecorder: MediaRecorder? = null
    private var errorDelivered = false
    private var sessionSetupTimeout: Runnable? = null
    private val captureFrameRateMonitor = CameraFrameRateMonitor()
    private var lastCaptureRateCallbackMs = 0L

    fun start() {
        handler.post {
            if (stopping) return@post
            sessionSetupTimeout?.let(handler::removeCallbacks)
            sessionSetupTimeout = Runnable {
                if (!stopping && !recordingStarted && session == null) {
                    fail("Timed out while opening the rear camera or configuring the 120 FPS session. Please retry.")
                }
            }.also { handler.postDelayed(it, SESSION_SETUP_TIMEOUT_MS) }
            try {
                if (ContextCompat.checkSelfPermission(
                        appContext, Manifest.permission.CAMERA
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    fail("Camera permission is required for 120 FPS recording.")
                    return@post
                }
                if (ContextCompat.checkSelfPermission(
                        appContext, Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    fail("Microphone permission is required for 120 FPS video with audio.")
                    return@post
                }
                if (!previewSurface.isValid) {
                    fail("The 120 FPS preview surface is not ready.")
                    return@post
                }
                if (mode.frameRate < 120 || !mode.fpsRange.contains(120) ||
                    !mode.size.isValid
                ) {
                    fail("The selected camera mode does not include 120 FPS.")
                    return@post
                }
                val characteristics = cameraManager.getCameraCharacteristics(mode.cameraId)
                if (characteristics.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) !=
                    android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
                ) {
                    fail("120 FPS recording is restricted to the rear camera.")
                    return@post
                }

                val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    MediaRecorder(appContext)
                } else {
                    @Suppress("DEPRECATION")
                    MediaRecorder()
                }
                mediaRecorder = recorder
                recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
                recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                recorder.setOutputFile(outputFile.absolutePath)
                recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                recorder.setVideoSize(mode.size.width, mode.size.height)
                // Store the current device orientation in MP4 rotation metadata.
                recorder.setOrientationHint(orientationHintDegrees)
                recorder.setVideoFrameRate(mode.frameRate)
                recorder.setVideoEncodingBitRate(mode.videoBitrate)
                recorder.setAudioEncodingBitRate(128_000)
                recorder.setAudioSamplingRate(48_000)
                recorder.prepare()

                cameraManager.openCamera(mode.cameraId, object : CameraDevice.StateCallback() {
                    override fun onOpened(opened: CameraDevice) {
                        if (stopping) {
                            opened.close()
                            return
                        }
                        device = opened
                        createHighSpeedSession(opened)
                    }

                    override fun onDisconnected(disconnected: CameraDevice) {
                        disconnected.close()
                        if (device === disconnected) device = null
                        fail("The rear camera disconnected during 120 FPS recording.")
                    }

                    override fun onError(failedDevice: CameraDevice, error: Int) {
                        failedDevice.close()
                        if (device === failedDevice) device = null
                        fail("Camera2 could not open the 120 FPS camera (error $error).")
                    }
                }, handler)
            } catch (error: SecurityException) {
                fail("Camera or microphone permission was denied.")
            } catch (error: Exception) {
                fail("Could not prepare 120 FPS recording: ${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    private fun createHighSpeedSession(camera: CameraDevice) {
        val recorderSurface = mediaRecorder?.surface ?: run {
            fail("The video encoder surface is unavailable.")
            return
        }
        try {
            camera.createConstrainedHighSpeedCaptureSession(
                listOf(previewSurface, recorderSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(configured: CameraCaptureSession) {
                        if (stopping) {
                            configured.close()
                            return
                        }
                        val highSpeedSession = configured as? CameraConstrainedHighSpeedCaptureSession
                            ?: run {
                                configured.close()
                                fail("Android did not create a constrained high-speed capture session.")
                                return
                            }
                        session = highSpeedSession
                        sessionSetupTimeout?.let(handler::removeCallbacks)
                        sessionSetupTimeout = null
                        try {
                            val antibandingMode = runCatching {
                                val characteristics = cameraManager.getCameraCharacteristics(mode.cameraId)
                                HighSpeedVideoAntibandingSupport.preferredMode(
                                    characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)
                                )
                            }.getOrNull()
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                addTarget(previewSurface)
                                addTarget(recorderSurface)
                                antibandingMode?.let {
                                    set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, it)
                                }
                                set(
                                    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                                    Range(mode.fpsRange.lower, mode.fpsRange.upper)
                                )
                                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                set(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                                )
                            }.build()
                            val highSpeedRequests = highSpeedSession.createHighSpeedRequestList(request)
                            highSpeedSession.setRepeatingBurst(
                                highSpeedRequests,
                                object : CameraCaptureSession.CaptureCallback() {
                                    override fun onCaptureCompleted(
                                        session: CameraCaptureSession,
                                        request: CaptureRequest,
                                        result: TotalCaptureResult
                                    ) {
                                        val fps = captureFrameRateMonitor.addTimestamp(
                                            result.get(CaptureResult.SENSOR_TIMESTAMP)
                                        ) ?: return
                                        val nowMs = SystemClock.elapsedRealtime()
                                        if (nowMs - lastCaptureRateCallbackMs >= SENSOR_RATE_REPORT_INTERVAL_MS) {
                                            lastCaptureRateCallbackMs = nowMs
                                            listener.onCaptureRate(fps)
                                        }
                                    }

                                    override fun onCaptureFailed(
                                        session: CameraCaptureSession,
                                        request: CaptureRequest,
                                        failure: CaptureFailure
                                    ) {
                                        if (!recordingStarted && !stopping) {
                                            fail("The camera rejected the 120 FPS capture request (reason ${failure.reason}).")
                                        }
                                    }
                                },
                                handler
                            )
                            mediaRecorder?.start()
                                ?: throw IllegalStateException("Video encoder was released before start.")
                            recordingStarted = true
                            listener.onStarted()
                        } catch (error: Exception) {
                            fail("The 120 FPS session could not start recording: ${error.message ?: error.javaClass.simpleName}")
                        }
                    }

                    override fun onConfigureFailed(failed: CameraCaptureSession) {
                        failed.close()
                        fail("The Samsung camera HAL rejected the 720p/120 FPS recording session.")
                    }
                },
                handler
            )
        } catch (error: Exception) {
            fail("Could not configure the 120 FPS camera session: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    fun stop() {
        handler.post {
            if (stopping) return@post
            stopping = true
            var success = false
            var errorMessage: String? = null
            var encodedFrameRate: EncodedVideoFrameRateStats? = null
            try {
                session?.stopRepeating()
                session?.abortCaptures()
                if (recordingStarted) {
                    mediaRecorder?.stop()
                    success = outputFile.isFile && outputFile.length() > 0L
                    if (!success) {
                        errorMessage = "The encoder produced an empty video file."
                    } else {
                        // Inspect the finalized MP4, not only Camera2 timestamps
                        // or MediaRecorder's requested 120 FPS setting.
                        encodedFrameRate = EncodedVideoFileInspector.inspect(outputFile)
                    }
                } else {
                    errorMessage = "The 120 FPS recording did not start."
                }
            } catch (error: Exception) {
                errorMessage = "The 120 FPS video could not be finalized: ${error.message ?: error.javaClass.simpleName}"
            }
            cleanup()
            recordingStarted = false
            listener.onStopped(outputFile, success, errorMessage, encodedFrameRate)
            thread.quitSafely()
        }
    }

    private fun fail(message: String) {
        if (stopping || errorDelivered) return
        stopping = true
        sessionSetupTimeout?.let(handler::removeCallbacks)
        sessionSetupTimeout = null
        errorDelivered = true
        if (recordingStarted) {
            runCatching { mediaRecorder?.stop() }
        }
        recordingStarted = false
        cleanup()
        runCatching { outputFile.delete() }
        listener.onError(message)
        thread.quitSafely()
    }

    private fun cleanup() {
        sessionSetupTimeout?.let(handler::removeCallbacks)
        sessionSetupTimeout = null
        runCatching { session?.stopRepeating() }
        runCatching { session?.abortCaptures() }
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        runCatching { previewSurface.release() }
    }

    override fun close() {
        handler.post {
            if (stopping) return@post
            stopping = true
            if (recordingStarted) runCatching { mediaRecorder?.stop() }
            recordingStarted = false
            cleanup()
            runCatching { outputFile.delete() }
            thread.quitSafely()
        }
    }

    private companion object {
        const val SESSION_SETUP_TIMEOUT_MS = 15_000L
        const val SENSOR_RATE_REPORT_INTERVAL_MS = 750L
    }
}
