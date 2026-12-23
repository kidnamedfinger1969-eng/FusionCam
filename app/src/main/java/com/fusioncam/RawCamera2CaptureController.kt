package com.fusioncam

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Experimental still-photo capture path using Camera2 RAW_SENSOR + JPEG outputs.
 *
 * The controller owns the Camera2 device, its two output readers, and the
 * capture session. MainActivity invokes it only after unbinding CameraX, then
 * restores the normal CameraX preview after this controller has fully closed.
 *
 * A successful callback means a timestamp-matched DNG and JPEG pair was
 * written. Advertised RAW support does not guarantee that every camera HAL
 * accepts this particular two-output session configuration.
 */
internal class RawCamera2CaptureController(
    context: Context,
    private val cameraId: String,
    private val listener: Listener,
    private val requestedRawSize: Size? = null,
    private val exposureCompensation: Int = 0,
    /** Physical sensor routed by opening [cameraId] as a logical camera. */
    private val physicalCameraId: String? = null
) : Closeable {

    interface Listener {
        fun onReady(rawSize: Size)
        fun onSaved(dngUri: android.net.Uri, jpegUri: android.net.Uri, externalCopyFailed: Boolean)
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("FusionCam-RAW").apply { start() }
    private val handler = Handler(thread.looper)
    private val closed = AtomicBoolean(false)
    private val closeLock = Any()
    private val closeCallbacks = mutableListOf<() -> Unit>()
    private var closeFinished = false

    @Volatile private var device: CameraDevice? = null
    @Volatile private var session: CameraCaptureSession? = null
    @Volatile private var reader: ImageReader? = null
    @Volatile private var jpegReader: ImageReader? = null
    @Volatile private var characteristics: CameraCharacteristics? = null
    @Volatile private var captureInProgress = false

    // Only one still request is allowed in flight, so this pair belongs to
    // the same capture. Both callbacks are serialized on the RAW handler.
    private var completedResult: CaptureResult? = null
    private var receivedImage: Image? = null
    private var receivedJpeg: Image? = null
    private var setupTimeout: Runnable? = null
    private var setupFailed = false
    private var captureTimeout: Runnable? = null

    fun start() {
        handler.post {
            if (closed.get()) return@post
            setupTimeout?.let(handler::removeCallbacks)
            setupTimeout = Runnable {
                if (session == null && !setupFailed && !closed.get()) {
                    fail("Timed out while opening the camera or configuring its RAW session. Please retry.")
                }
            }.also { handler.postDelayed(it, SESSION_SETUP_TIMEOUT_MS) }
            try {
                if (ContextCompat.checkSelfPermission(
                        appContext, Manifest.permission.CAMERA
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    fail("Camera permission is not granted.")
                    return@post
                }

                val logicalCharacteristics = manager.getCameraCharacteristics(cameraId)
                val chars = if (physicalCameraId != null) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        fail("Physical camera RAW routing requires Android 10 or newer.")
                        return@post
                    }
                    if (physicalCameraId !in logicalCharacteristics.physicalCameraIds) {
                        fail("The selected physical sensor is not exposed by the logical camera.")
                        return@post
                    }
                    // API 29+ exposes static characteristics for physical-only
                    // IDs. The logical camera is still the device we open.
                    manager.getCameraCharacteristics(physicalCameraId)
                } else {
                    logicalCharacteristics
                }
                characteristics = chars
                val capabilities = chars.get(
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                )?.toSet().orEmpty()
                if (!capabilities.contains(
                        CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW
                    )
                ) {
                    fail("This camera does not advertise Camera2 RAW_SENSOR support.")
                    return@post
                }

                val streamMap = chars.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
                ) ?: run {
                    fail("Camera stream configuration is unavailable.")
                    return@post
                }
                val sizes = streamMap.getOutputSizes(ImageFormat.RAW_SENSOR)
                    ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
                    .orEmpty()
                val rawSize = (requestedRawSize?.takeIf { it in sizes } ?: sizes.firstOrNull()) ?: run {
                    fail("No RAW_SENSOR output sizes are advertised.")
                    return@post
                }

                val jpegSize = streamMap.getOutputSizes(ImageFormat.JPEG)
                    ?.filter { it.width <= rawSize.width && it.height <= rawSize.height }
                    ?.maxByOrNull { it.width.toLong() * it.height.toLong() }
                    ?: streamMap.getOutputSizes(ImageFormat.JPEG)
                        ?.maxByOrNull { it.width.toLong() * it.height.toLong() }
                    ?: run {
                        fail("This camera does not advertise a JPEG output size.")
                        return@post
                    }

                reader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2)
                    .also { it.setOnImageAvailableListener({ source -> handleImage(source) }, handler) }
                jpegReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
                    .also { it.setOnImageAvailableListener({ source -> handleJpeg(source) }, handler) }

                if (closed.get()) return@post
                manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (closed.get() || setupFailed) {
                            camera.close()
                            return
                        }
                        device = camera
                        createRawSession(camera, rawSize)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (device === camera) device = null
                        fail("Camera disconnected while preparing RAW capture.")
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (device === camera) device = null
                        fail("Camera2 failed to open (error $error).")
                    }
                }, handler)
            } catch (security: SecurityException) {
                fail("Camera permission was denied.")
            } catch (error: Exception) {
                fail("Could not prepare RAW capture: ${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    private fun createRawSession(camera: CameraDevice, rawSize: Size) {
        val rawSurface = reader?.surface ?: run {
            fail("RAW image reader is unavailable.")
            return
        }
        val jpegSurface = jpegReader?.surface ?: run {
            fail("JPEG image reader is unavailable.")
            return
        }
        try {
            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    if (closed.get() || setupFailed) {
                        configured.close()
                        return
                    }
                    setupTimeout?.let(handler::removeCallbacks)
                    setupTimeout = null
                    session = configured
                    listener.onReady(rawSize)
                }

                override fun onConfigureFailed(failed: CameraCaptureSession) {
                    failed.close()
                    fail(
                        if (physicalCameraId != null) {
                            "The camera HAL rejected a RAW + JPEG session routed to physical sensor $physicalCameraId."
                        } else {
                            "The A54 camera HAL rejected the RAW output session."
                        }
                    )
                }
            }

            if (physicalCameraId == null) {
                camera.createCaptureSession(
                    listOf(rawSurface, jpegSurface),
                    callback,
                    handler
                )
            } else {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    fail("Physical camera output routing requires Android 9 or newer.")
                    return
                }
                // Both outputs are pinned to the same Bayer sensor so that the
                // RAW image, JPEG companion and physical capture result share
                // one sensor timestamp. The logical camera itself is opened.
                val outputs = listOf(
                    OutputConfiguration(rawSurface).apply {
                        setPhysicalCameraId(physicalCameraId)
                    },
                    OutputConfiguration(jpegSurface).apply {
                        setPhysicalCameraId(physicalCameraId)
                    }
                )
                val executor = Executor { command ->
                    if (!handler.post(command)) {
                        throw java.util.concurrent.RejectedExecutionException(
                            "RAW camera handler is no longer accepting session callbacks."
                        )
                    }
                }
                val configuration = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    outputs,
                    executor,
                    callback
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    !camera.isSessionConfigurationSupported(configuration)
                ) {
                    fail(
                        "Camera HAL reports that the requested physical RAW + JPEG stream combination is unsupported."
                    )
                    return
                }
                camera.createCaptureSession(configuration)
            }
        } catch (error: Exception) {
            fail("Could not configure RAW output: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /** Captures one RAW_SENSOR frame. Call only after onReady(). */
    fun takePicture() {
        handler.post {
            if (closed.get()) return@post
            val camera = device
            val activeSession = session
            val rawSurface = reader?.surface
            val jpegSurface = jpegReader?.surface
            val chars = characteristics
            if (camera == null || activeSession == null || rawSurface == null || jpegSurface == null || chars == null) {
                fail("RAW camera session is not ready.")
                return@post
            }
            if (captureInProgress) {
                fail("A RAW capture is already in progress.")
                return@post
            }

            try {
                captureInProgress = true
                captureTimeout?.let(handler::removeCallbacks)
                captureTimeout = Runnable {
                    if (captureInProgress) {
                        fail("RAW capture timed out while waiting for the sensor frame. Please try again.")
                    }
                }.also { handler.postDelayed(it, CAPTURE_TIMEOUT_MS) }
                completedResult = null
                receivedImage?.close()
                receivedImage = null
                receivedJpeg?.close()
                receivedJpeg = null

                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(rawSurface)
                    addTarget(jpegSurface)
                    set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    val compensationRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                    if (compensationRange != null) {
                        set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                            exposureCompensation.coerceIn(compensationRange.lower, compensationRange.upper))
                    }
                }.build()

                activeSession.capture(
                    request,
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: TotalCaptureResult
                        ) {
                            if (!captureInProgress || closed.get()) return
                            val frameResult: CaptureResult = if (physicalCameraId == null) {
                                result
                            } else {
                                val physicalResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    result.physicalCameraTotalResults[physicalCameraId]
                                } else {
                                    result.physicalCameraResults[physicalCameraId]
                                }
                                physicalResult ?: run {
                                    fail("The logical camera did not return capture metadata for physical sensor $physicalCameraId.")
                                    return
                                }
                            }
                            completedResult = frameResult
                            writeWhenPairReady(chars)
                        }

                        override fun onCaptureFailed(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            failure: CaptureFailure
                        ) {
                            if (captureInProgress) {
                                fail("RAW sensor capture failed (reason ${failure.reason}).")
                            }
                        }

                        override fun onCaptureBufferLost(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            target: Surface,
                            frameNumber: Long
                        ) {
                            if (captureInProgress && target == rawSurface) {
                                fail("The camera lost the RAW image buffer for frame $frameNumber. Please try again.")
                            } else if (captureInProgress && target == jpegSurface) {
                                fail("The camera lost the companion JPEG buffer for frame $frameNumber. Please try again.")
                            }
                        }

                        override fun onCaptureSequenceAborted(
                            session: CameraCaptureSession,
                            sequenceId: Int
                        ) {
                            if (captureInProgress) {
                                fail("The camera aborted the RAW capture sequence. Please try again.")
                            }
                        }
                    },
                    handler
                )
            } catch (error: Exception) {
                captureInProgress = false
                fail("Could not capture RAW frame: ${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    private fun handleImage(source: ImageReader) {
        if (!captureInProgress || closed.get()) {
            try {
                source.acquireNextImage()?.close()
            } catch (_: Exception) { }
            return
        }
        val image = try {
            source.acquireNextImage()
        } catch (error: Exception) {
            fail("Could not receive RAW image: ${error.message ?: error.javaClass.simpleName}")
            return
        } ?: return

        if (image.format != ImageFormat.RAW_SENSOR) {
            image.close()
            fail("Camera returned an unexpected image format; RAW_SENSOR was required.")
            return
        }

        receivedImage?.close()
        receivedImage = image
        val chars = characteristics ?: run {
            image.close()
            receivedImage = null
            fail("Camera characteristics were lost before RAW delivery.")
            return
        }
        writeWhenPairReady(chars)
    }

    private fun handleJpeg(source: ImageReader) {
        if (!captureInProgress || closed.get()) {
            try { source.acquireNextImage()?.close() } catch (_: Exception) { }
            return
        }
        val image = try {
            source.acquireNextImage()
        } catch (error: Exception) {
            fail("Could not receive JPEG companion: ${error.message ?: error.javaClass.simpleName}")
            return
        } ?: return
        if (image.format != ImageFormat.JPEG) {
            image.close()
            fail("Camera returned an unexpected companion format; JPEG was required.")
            return
        }
        receivedJpeg?.close()
        receivedJpeg = image
        val chars = characteristics ?: run {
            image.close()
            receivedJpeg = null
            fail("Camera characteristics were lost before JPEG delivery.")
            return
        }
        writeWhenPairReady(chars)
    }

    private fun writeWhenPairReady(chars: CameraCharacteristics) {
        val result = completedResult ?: return
        val image = receivedImage ?: return
        val jpeg = receivedJpeg ?: return
        val resultTimestamp = result.get(CaptureResult.SENSOR_TIMESTAMP)
        if (!hasMatchingRawPairTimestamps(image.timestamp, jpeg.timestamp, resultTimestamp)) {
            receivedImage = null
            receivedJpeg = null
            image.close()
            jpeg.close()
            completedResult = null
            captureInProgress = false
            fail("RAW, JPEG and capture metadata did not match the same sensor frame; both files were discarded.")
            return
        }
        completedResult = null
        receivedImage = null
        receivedJpeg = null

        var dngUri: android.net.Uri? = null
        var jpegUri: android.net.Uri? = null
        try {
            // Validate the camera-owned RAW buffer before DngCreator consumes it.
            val sensorFormat = RawSensorFormat.from(chars, Size(image.width, image.height))
            RawSensorImageAdapter.validateImage(image, sensorFormat)

            dngUri = RawDngWriter.save(appContext, chars, result, image)
            jpegUri = RawDngWriter.saveJpeg(appContext, jpeg)
        } catch (error: Exception) {
            // Roll back only an incomplete internal pair. Once both files exist,
            // later external-storage failures must never delete these originals.
            dngUri?.let { appContext.contentResolver.delete(it, null, null) }
            jpegUri?.let { appContext.contentResolver.delete(it, null, null) }
            fail("Could not save the matched RAW + JPEG pair: ${error.message ?: error.javaClass.simpleName}")
            image.close()
            jpeg.close()
            captureTimeout?.let(handler::removeCallbacks)
            captureTimeout = null
            captureInProgress = false
            return
        }

        val savedDngUri = requireNotNull(dngUri) {
            "Internal DNG save completed without returning a destination."
        }
        val savedJpegUri = requireNotNull(jpegUri) {
            "Internal JPEG save completed without returning a destination."
        }
        var externalCopyFailed = false
        val externalSelected =
            StorageDestination.mode(appContext) == StorageDestination.MODE_EXTERNAL
        if (externalSelected) {
            try {
                // Record a retry before transfer. If persistence or copying fails,
                // keep the complete internal pair available to the user.
                PendingRawPairStore.add(appContext, savedDngUri, savedJpegUri)
                externalCopyFailed =
                    !StorageDestination.copyMediaPairToExternal(appContext, savedDngUri, savedJpegUri)
                if (!externalCopyFailed) {
                    PendingRawPairStore.remove(
                        appContext, PendingRawPair(savedDngUri, savedJpegUri)
                    )
                }
            } catch (_: Exception) {
                externalCopyFailed = true
            }
        }

        try {
            listener.onSaved(savedDngUri, savedJpegUri, externalCopyFailed)
        } finally {
            image.close()
            jpeg.close()
            captureTimeout?.let(handler::removeCallbacks)
            captureTimeout = null
            captureInProgress = false
        }
    }

    private fun fail(message: String) {
        setupFailed = true
        setupTimeout?.let(handler::removeCallbacks)
        setupTimeout = null
        captureTimeout?.let(handler::removeCallbacks)
        captureTimeout = null
        captureInProgress = false
        completedResult = null
        receivedImage?.close()
        receivedImage = null
        receivedJpeg?.close()
        receivedJpeg = null
        if (!closed.get()) listener.onError(message)
    }

    override fun close() = close(afterClose = null)

    /**
     * Releases the Camera2 session and device before invoking [afterClose].
     * Callers that are switching back to CameraX must wait for this callback;
     * otherwise the new preview can race the old camera device's shutdown.
     */
    fun close(afterClose: (() -> Unit)?) {
        var shouldStartCleanup = false
        var invokeCallbackNow = false
        synchronized(closeLock) {
            if (afterClose != null) {
                if (closeFinished) {
                    invokeCallbackNow = true
                } else {
                    closeCallbacks += afterClose
                }
            }
            shouldStartCleanup = closed.compareAndSet(false, true)
        }

        // A second close can arrive after the RAW handler has already quit.
        // Do not post to a dead Handler and silently lose a lifecycle callback.
        if (invokeCallbackNow) afterClose?.invoke()
        if (!shouldStartCleanup) return

        val cleanup = Runnable {
            try {
                releaseCameraResources()
            } finally {
                finishCloseCallbacks()
                thread.quitSafely()
            }
        }
        if (!handler.post(cleanup)) {
            // If the handler thread has already stopped unexpectedly, posting
            // cleanup is impossible. Still release every owned camera resource
            // synchronously before telling CameraX callers that shutdown ended.
            releaseCameraResources()
            finishCloseCallbacks()
            thread.quitSafely()
        }
    }

    /** Releases all Camera2 resources owned by this controller. */
    private fun releaseCameraResources() {
        try { session?.stopRepeating() } catch (_: Exception) { }
        try { session?.abortCaptures() } catch (_: Exception) { }
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        runCatching { receivedImage?.close() }
        receivedImage = null
        runCatching { receivedJpeg?.close() }
        receivedJpeg = null
        completedResult = null
        setupTimeout?.let(handler::removeCallbacks)
        setupTimeout = null
        captureTimeout?.let(handler::removeCallbacks)
        captureTimeout = null
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        reader = null
        runCatching { jpegReader?.setOnImageAvailableListener(null, null) }
        runCatching { jpegReader?.close() }
        jpegReader = null
    }

    /** Marks shutdown complete and invokes each waiting lifecycle callback once. */
    private fun finishCloseCallbacks() {
        val callbacks = synchronized(closeLock) {
            closeFinished = true
            closeCallbacks.toList().also { closeCallbacks.clear() }
        }
        callbacks.forEach { callback -> runCatching { callback() } }
    }

    private companion object {
        const val SESSION_SETUP_TIMEOUT_MS = 15_000L
        const val CAPTURE_TIMEOUT_MS = 15_000L
    }
}
