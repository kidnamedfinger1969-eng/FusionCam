package com.fusioncam

import android.hardware.camera2.CaptureResult
import android.os.Build

/**
 * Small, immutable subset of per-frame Camera2 metadata needed by a future
 * RAW-video writer. Values are nullable because not every HAL reports every key.
 */
internal data class RawCaptureMetadata(
    val sensorTimestampNs: Long,
    val exposureTimeNs: Long?,
    val sensitivityIso: Int?,
    val frameDurationNs: Long?,
    val rollingShutterSkewNs: Long?,
    val aperture: Float?,
    val focalLengthMm: Float?,
    val aeState: Int?,
    val afState: Int?,
    val awbState: Int?,
    val dynamicBlackLevel: List<Float>? = null,
    val dynamicWhiteLevel: Int? = null,
    val colorCorrectionGains: List<Float>? = null,
    /** Row-major 3x3 Camera2 sensor-RGB to output-RGB correction transform. */
    val colorCorrectionTransform: List<Float>? = null
) {
    companion object {
        fun from(result: CaptureResult): RawCaptureMetadata? {
            val timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP)
                ?.takeIf { it > 0L } ?: return null
            return RawCaptureMetadata(
                sensorTimestampNs = timestamp,
                exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                sensitivityIso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                frameDurationNs = result.get(CaptureResult.SENSOR_FRAME_DURATION),
                rollingShutterSkewNs = if (Build.VERSION.SDK_INT >= 28) {
                    result.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW)
                } else null,
                aperture = result.get(CaptureResult.LENS_APERTURE),
                focalLengthMm = result.get(CaptureResult.LENS_FOCAL_LENGTH),
                aeState = result.get(CaptureResult.CONTROL_AE_STATE),
                afState = result.get(CaptureResult.CONTROL_AF_STATE),
                awbState = result.get(CaptureResult.CONTROL_AWB_STATE),
                dynamicBlackLevel = if (Build.VERSION.SDK_INT >= 24) {
                    result.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL)?.toList()
                } else null,
                dynamicWhiteLevel = if (Build.VERSION.SDK_INT >= 24) {
                    result.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL)
                } else null,
                colorCorrectionGains = result.get(CaptureResult.COLOR_CORRECTION_GAINS)?.let { gains ->
                    listOf(gains.red, gains.greenEven, gains.greenOdd, gains.blue)
                },
                colorCorrectionTransform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { transform ->
                    List(9) { index -> transform.getElement(index / 3, index % 3).toFloat() }
                }
            ).sanitizedForStorage()
        }
    }

    /**
     * HAL metadata is treated as untrusted input. Preserve valid optional
     * values, but drop impossible/non-finite values before a future RAW writer
     * serializes them into sidecar metadata or uses them for image processing.
     */
    fun sanitizedForStorage(): RawCaptureMetadata = copy(
        exposureTimeNs = exposureTimeNs?.takeIf { it > 0L },
        sensitivityIso = sensitivityIso?.takeIf { it > 0 },
        frameDurationNs = frameDurationNs?.takeIf { it > 0L },
        rollingShutterSkewNs = rollingShutterSkewNs?.takeIf { it >= 0L },
        aperture = aperture?.takeIf { it.isFinite() && it > 0f },
        focalLengthMm = focalLengthMm?.takeIf { it.isFinite() && it > 0f },
        dynamicBlackLevel = dynamicBlackLevel?.takeIf { values ->
            values.isNotEmpty() && values.all { it.isFinite() && it >= 0f }
        },
        dynamicWhiteLevel = dynamicWhiteLevel?.takeIf { it > 0 },
        colorCorrectionGains = colorCorrectionGains?.takeIf { values ->
            values.size == 4 && values.all { it.isFinite() && it > 0f }
        },
        colorCorrectionTransform = colorCorrectionTransform?.takeIf { values ->
            values.size == 9 && values.all { it.isFinite() }
        }
    )
}

/**
 * Bounded exact-timestamp join between asynchronous Camera2 capture results
 * and RAW Image timestamps. It deliberately never pairs by callback order.
 */
internal class RawCaptureMetadataCache(private val maxEntries: Int = 32) {
    data class Stats(
        val pendingResults: Int,
        val matchedFrames: Long,
        val unmatchedFrames: Long,
        val evictedResults: Long,
        val invalidResults: Long,
        val duplicateResults: Long
    )

    private val lock = Any()
    private val results = LinkedHashMap<Long, RawCaptureMetadata>()
    private var matchedFrames = 0L
    private var unmatchedFrames = 0L
    private var evictedResults = 0L
    private var invalidResults = 0L
    private var duplicateResults = 0L

    init {
        require(maxEntries > 0) { "maxEntries must be greater than zero." }
    }

    fun record(metadata: RawCaptureMetadata?) = synchronized(lock) {
        if (metadata == null || metadata.sensorTimestampNs <= 0L) {
            invalidResults++
            return@synchronized
        }
        // Never replace metadata already recorded for this sensor frame.
        // A duplicate timestamp is ambiguous and must not silently change
        // which exposure/colour values will be joined to the RAW image.
        if (results.containsKey(metadata.sensorTimestampNs)) {
            duplicateResults++
            return@synchronized
        }
        results[metadata.sensorTimestampNs] = metadata
        while (results.size > maxEntries) {
            val oldest = results.entries.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
                evictedResults++
            }
        }
    }

    /** Lookup that leaves misses uncounted because the result may arrive later. */
    fun takeIfAvailable(sensorTimestampNs: Long): RawCaptureMetadata? = synchronized(lock) {
        results.remove(sensorTimestampNs)?.also { matchedFrames++ }
    }

    /** Returns metadata only for an exact sensor timestamp; never guesses. */
    fun take(sensorTimestampNs: Long): RawCaptureMetadata? = synchronized(lock) {
        val metadata = results.remove(sensorTimestampNs)
        if (metadata == null) unmatchedFrames++ else matchedFrames++
        metadata
    }

    fun clear() = synchronized(lock) { results.clear() }

    fun stats(): Stats = synchronized(lock) {
        Stats(results.size, matchedFrames, unmatchedFrames, evictedResults, invalidResults, duplicateResults)
    }
}
