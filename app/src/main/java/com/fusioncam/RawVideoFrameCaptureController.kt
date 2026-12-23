package com.fusioncam

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Experimental continuous Camera2 RAW_SENSOR frame source.
 *
 * Frames are copied off the ImageReader-owned memory and placed in a bounded
 * queue. This is acquisition/staging only: it does not encode or save video,
 * and Camera2 RAW_SENSOR support does not guarantee a sustainable video rate.
 */
internal class RawVideoFrameCaptureController(
    context: Context,
    private val cameraId: String,
    private val listener: Listener,
    private val requestedSize: Size? = null,
    private val maxQueuedFrames: Int = 4,
    private val maxQueuedBytes: Long = 128L * 1024L * 1024L,
    /** Physical sensor routed through [cameraId] when non-null. */
    private val physicalCameraId: String? = null
) : Closeable {

    interface Listener {
        fun onReady(size: Size)
        fun onFrameAvailable(stats: RawVideoFrameBuffer.Stats)
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("FusionCam-RAW-VIDEO").apply { start() }
    private val handler = Handler(thread.looper)
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val buffer = RawVideoFrameBuffer(maxQueuedFrames, maxQueuedBytes)
    private val metadataCache = RawCaptureMetadataCache()

    @Volatile private var device: CameraDevice? = null
    @Volatile private var session: CameraCaptureSession? = null
    @Volatile private var reader: ImageReader? = null
    @Volatile private var selectedSize: Size? = null
    @Volatile private var sensorFormat: RawSensorFormat? = null
    private var setupTimeout: Runnable? = null

    fun start() {
        // This controller owns one Camera2 device/session for its lifetime.
        // Ignore duplicate start requests instead of opening a second device or
        // replacing an ImageReader while the first session is still active.
        if (closed.get() || !started.compareAndSet(false, true)) return
        val posted = handler.post {
            if (closed.get()) return@post
            setupTimeout = Runnable {
                if (!closed.get() && session == null) {
                    fail("Timed out while opening the camera or configuring the continuous RAW session. Please retry.")
                }
            }.also { handler.postDelayed(it, SESSION_SETUP_TIMEOUT_MS) }
            try {
                if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    fail("Camera permission is not granted.")
                    return@post
                }

                val logicalCharacteristics = manager.getCameraCharacteristics(cameraId)
                val characteristics = if (physicalCameraId != null) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        fail("Physical RAW video routing requires Android 10 or newer.")
                        return@post
                    }
                    if (physicalCameraId !in logicalCharacteristics.physicalCameraIds) {
                        fail("The selected physical sensor is not exposed by the logical camera.")
                        return@post
                    }
                    manager.getCameraCharacteristics(physicalCameraId)
                } else {
                    logicalCharacteristics
                }
                val capabilities = characteristics.get(
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                )?.toSet().orEmpty()
                if (!capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)) {
                    fail("This camera does not advertise RAW_SENSOR support.")
                    return@post
                }
                val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?: run {
                        fail("Camera stream configuration is unavailable.")
                        return@post
                    }
                // Start with the smallest advertised RAW stream by default.
                // This limits frame-copy bandwidth and queue memory while the
                // experimental pipeline is being validated. Callers can still
                // request any explicitly supported size for quality experiments.
                val sizes = map.getOutputSizes(ImageFormat.RAW_SENSOR)
                    ?.sortedWith(
                        compareBy<Size> { it.width.toLong() * it.height.toLong() }
                            .thenBy { it.width }
                            .thenBy { it.height }
                    )
                    .orEmpty()
                val size = requestedSize?.takeIf { it in sizes } ?: sizes.firstOrNull()
                    ?: run {
                        fail("No RAW_SENSOR output sizes are advertised.")
                        return@post
                    }
                selectedSize = size
                val format = RawSensorFormat.from(characteristics, size)
                if (!format.isStructurallyValid()) {
                    fail("Camera reported inconsistent RAW sensor geometry or calibration.")
                    return@post
                }
                sensorFormat = format
                reader = ImageReader.newInstance(size.width, size.height, ImageFormat.RAW_SENSOR, 3)
                    .also { it.setOnImageAvailableListener(::onImageAvailable, handler) }

                manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (closed.get()) {
                            camera.close()
                            return
                        }
                        device = camera
                        configureSession(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (device === camera) device = null
                        fail("Camera disconnected during RAW video acquisition.")
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (device === camera) device = null
                        fail("Camera2 failed to open (error $error).")
                    }
                }, handler)
            } catch (error: Exception) {
                fail("Could not start RAW frame source: ${error.message ?: error.javaClass.simpleName}")
            }
        }
        if (!posted && closed.compareAndSet(false, true)) {
            // The camera looper can stop accepting work during app teardown.
            // Report the failed start and release the queue even though no
            // handler callback can be scheduled to perform normal cleanup.
            try {
                listener.onError("RAW camera handler is shutting down; capture could not start.")
            } finally {
                buffer.close()
                thread.quitSafely()
            }
        }
    }

    private fun configureSession(camera: CameraDevice) {
        val output = reader?.surface ?: run {
            fail("RAW image reader is unavailable.")
            return
        }
        try {
            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    if (closed.get()) {
                        configured.close()
                        return
                    }
                    setupTimeout?.let(handler::removeCallbacks)
                    setupTimeout = null
                    try {
                        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(output)
                            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                        }.build()
                        val captureCallback = object : CameraCaptureSession.CaptureCallback() {
                            override fun onCaptureCompleted(
                                session: CameraCaptureSession,
                                request: CaptureRequest,
                                result: TotalCaptureResult
                            ) {
                                val metadataResult: CaptureResult? = if (physicalCameraId == null) {
                                    result
                                } else {
                                    val physicalResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        result.physicalCameraTotalResults[physicalCameraId]
                                    } else {
                                        result.physicalCameraResults[physicalCameraId]
                                    }
                                    physicalResult ?: run {
                                        fail("The logical camera did not return metadata for physical RAW sensor $physicalCameraId.")
                                        return
                                    }
                                }
                                val metadata = metadataResult?.let { RawCaptureMetadata.from(it) }
                                metadataCache.record(metadata)
                                // A RAW Image can be delivered before its result callback.
                                // Attach late metadata if that exact frame is still queued.
                                if (metadata != null && buffer.attachCaptureMetadata(metadata)) {
                                    metadataCache.takeIfAvailable(metadata.sensorTimestampNs)
                                }
                            }
                        }
                        configured.setRepeatingRequest(request, captureCallback, handler)
                        session = configured
                        selectedSize?.let(listener::onReady)
                    } catch (error: Exception) {
                        configured.close()
                        fail("Could not start repeating RAW requests: ${error.message ?: error.javaClass.simpleName}")
                    }
                }

                override fun onConfigureFailed(failed: CameraCaptureSession) {
                    failed.close()
                    fail("Camera HAL rejected the continuous RAW_SENSOR output session.")
                }
            }

            if (physicalCameraId == null) {
                camera.createCaptureSession(listOf(output), callback, handler)
            } else {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    fail("Physical camera output routing requires Android 9 or newer.")
                    return
                }
                val outputs = listOf(
                    OutputConfiguration(output).apply {
                        setPhysicalCameraId(physicalCameraId)
                    }
                )
                val executor = Executor { command ->
                    if (!handler.post(command)) {
                        throw java.util.concurrent.RejectedExecutionException(
                            "RAW video camera handler is no longer accepting session callbacks."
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
                    fail("Camera HAL reports that the physical RAW video stream configuration is unsupported.")
                    return
                }
                camera.createCaptureSession(configuration)
            }
        } catch (error: Exception) {
            fail("Could not configure RAW frame session: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun onImageAvailable(source: ImageReader) {
        if (closed.get()) {
            try { source.acquireLatestImage()?.close() } catch (_: Exception) { }
            return
        }
        // A recorder must not intentionally skip queued sensor frames.
        // acquireNextImage preserves delivery order; the bounded staging queue
        // applies explicit back-pressure/old-frame eviction downstream.
        val image = try {
            source.acquireNextImage()
        } catch (error: Exception) {
            fail("Could not acquire RAW frame: ${error.message ?: error.javaClass.simpleName}")
            return
        } ?: return

        try {
            if (image.format != ImageFormat.RAW_SENSOR) {
                fail("Camera returned a non-RAW frame; frame discarded.")
                return
            }
            val plane = image.planes.firstOrNull()
                ?: run {
                    fail("RAW frame contained no image plane.")
                    return
                }
            // Validate plane geometry before copying a potentially large RAW buffer.
            val frameBytes = plane.buffer.remaining()
            val expectedFormat = sensorFormat
            // Use the same last-sample bounds rule as the still-RAW adapter.
            // The final pixel needs its two sample bytes, not an additional
            // pixelStride of unused padding at the end of every row.
            if (expectedFormat == null ||
                image.width != expectedFormat.rawOutputWidth ||
                image.height != expectedFormat.rawOutputHeight ||
                frameBytes.toLong() > maxQueuedBytes ||
                !isValidRawPlaneLayout(
                    image.width,
                    image.height,
                    plane.rowStride,
                    plane.pixelStride,
                    frameBytes
                )
            ) {
                fail("RAW frame plane geometry is invalid or exceeds the staging limit.")
                return
            }
            // Preserve row/pixel stride; consumers must not assume tight packing.
            val bytes = copyRemaining(plane.buffer)
            // Camera2 callbacks and ImageReader delivery are asynchronous.
            // Join only on the exact SENSOR_TIMESTAMP / Image.timestamp value.
            val captureMetadata = metadataCache.takeIfAvailable(image.timestamp)
            if (!buffer.offerOwned(
                    image.timestamp, bytes, image.width, image.height,
                    plane.rowStride, plane.pixelStride, captureMetadata, sensorFormat
                )
            ) {
                fail("RAW frame exceeded the staging buffer limit and was rejected.")
                return
            }
            listener.onFrameAvailable(buffer.stats())
        } catch (error: Exception) {
            fail("Could not stage RAW frame: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            image.close()
        }
    }

    /** Transfers the oldest staged frame to the caller; safe from any thread. */
    fun pollFrame(): RawVideoFrameBuffer.Frame? = buffer.poll()

    fun stats(): RawVideoFrameBuffer.Stats = buffer.stats()

    /**
     * A failed source is terminal. Report only the first error, release every
     * owned camera resource on the camera handler, and stop its thread. This
     * prevents a rejected session from leaving the camera busy indefinitely.
     */
    private fun fail(message: String) {
        if (!closed.compareAndSet(false, true)) return
        setupTimeout?.let(handler::removeCallbacks)
        setupTimeout = null
        try {
            listener.onError(message)
        } finally {
            releaseResources()
            thread.quitSafely()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (!handler.post {
                releaseResources()
                thread.quitSafely()
            }) {
            // The looper can reject cleanup if it has already begun shutting
            // down. In that exceptional case, make a best-effort release on
            // the caller thread rather than abandoning the camera resources.
            releaseResources()
            thread.quitSafely()
        }
    }

    /** Must run on the camera handler thread. Safe to call more than once. */
    private fun releaseResources() {
        setupTimeout?.let(handler::removeCallbacks)
        setupTimeout = null
        try { session?.stopRepeating() } catch (_: Exception) { }
        try { session?.abortCaptures() } catch (_: Exception) { }
        try { session?.close() } catch (_: Exception) { }
        session = null
        try { device?.close() } catch (_: Exception) { }
        device = null
        try { reader?.setOnImageAvailableListener(null, null) } catch (_: Exception) { }
        try { reader?.close() } catch (_: Exception) { }
        reader = null
        sensorFormat = null
        metadataCache.clear()
        buffer.close()
    }

    private companion object {
        const val SESSION_SETUP_TIMEOUT_MS = 15_000L
    }

    private fun copyRemaining(source: ByteBuffer): ByteArray {
        val view = source.duplicate()
        return ByteArray(view.remaining()).also { view.get(it) }
    }
}
