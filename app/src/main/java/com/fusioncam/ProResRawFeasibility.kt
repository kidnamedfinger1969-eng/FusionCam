package com.fusioncam

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Size
import java.util.Locale

/**
 * Read-only hardware survey for the experimental ProRes RAW video path.
 *
 * RAW_SENSOR still-image support is not evidence of a continuous RAW video
 * pipeline. This report records advertised stream sizes and minimum frame
 * durations so the device can be evaluated before attempting sustained capture.
 */
internal object ProResRawFeasibility {

    data class RawStream(
        val size: Size,
        val minimumFrameDurationNs: Long,
        val estimatedMaximumFps: Double,
        val estimatedBytesPerSecondAt30Fps: Long
    )

    data class Report(
        val cameraId: String,
        val hardwareLevel: Int?,
        val rawCapabilityAdvertised: Boolean,
        val sensorPixelArray: Size?,
        val maximumRawStreams: Int?,
        val maximumProcessedStreams: Int?,
        val aeTargetFpsRanges: List<String>,
        val rawStreams: List<RawStream>,
        val notes: List<String>
    ) {
        fun toDisplayText(): String = buildString {
            appendLine("PRORES RAW · HARDWARE SURVEY")
            appendLine("Camera ID: $cameraId")
            appendLine("Hardware level: ${hardwareLevel?.let(ProResRawFeasibility::hardwareLevelName) ?: "unknown"}")
            appendLine("RAW_SENSOR capability: ${if (rawCapabilityAdvertised) "advertised" else "not advertised"}")
            appendLine("Sensor pixel array: ${sensorPixelArray?.let { "${it.width} × ${it.height}" } ?: "unknown"}")
            appendLine("Maximum RAW outputs in one session: ${maximumRawStreams?.toString() ?: "not reported"}")
            appendLine("Maximum processed outputs in one session: ${maximumProcessedStreams?.toString() ?: "not reported"}")
            val readiness = RawVideoReadinessAssessment.assess(
                rawCapabilityAdvertised = rawCapabilityAdvertised,
                rawOutputSizeCount = rawStreams.size,
                maximumRawStreams = maximumRawStreams
            )
            appendLine("RAW video readiness: ${readiness.displayName}")
            appendLine(readiness.explanation)
            appendLine(
                "Advertised AE target FPS ranges: " +
                    if (aeTargetFpsRanges.isEmpty()) "not reported" else aeTargetFpsRanges.joinToString()
            )
            appendLine("Note: AE FPS ranges describe request options, not guaranteed RAW recording rates.")
            appendLine()
            if (rawStreams.isEmpty()) {
                appendLine("No RAW_SENSOR output sizes are advertised.")
            } else {
                appendLine("Advertised RAW_SENSOR outputs (not proof of video support):")
                rawStreams.forEach { stream ->
                    appendLine(
                        "• ${stream.size.width} × ${stream.size.height} · " +
                            "${String.format(Locale.US, "%.1f", stream.estimatedMaximumFps)} fps theoretical " +
                            "· ~${formatBytes(stream.estimatedBytesPerSecondAt30Fps)}/s at 30 fps"
                    )
                }
            }
            appendLine()
            notes.forEach { appendLine("• $it") }
        }
    }

    /**
     * Surveys every rear-facing Camera2 ID. A single first-camera survey can
     * miss a RAW-capable auxiliary lens because camera ID ordering is vendor-defined.
     */
    fun inspectAllRearCameras(context: Context): String {
        val manager = try {
            context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        } catch (error: Exception) {
            return "PRORES RAW · HARDWARE SURVEY\nCamera service is unavailable: ${error.javaClass.simpleName}"
        }

        val cameraIds = try {
            manager.cameraIdList.toList()
        } catch (error: Exception) {
            return "PRORES RAW · HARDWARE SURVEY\nCamera enumeration failed: ${error.javaClass.simpleName}"
        }
        if (cameraIds.isEmpty()) {
            return "PRORES RAW · HARDWARE SURVEY\nAndroid reports no Camera2 camera IDs."
        }

        // Inspect each ID independently. A broken auxiliary-camera metadata
        // query must not hide a different rear camera that might support RAW.
        val rearIds = mutableListOf<String>()
        val failedIds = mutableListOf<String>()
        cameraIds.forEach { id ->
            try {
                if (manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
                ) {
                    rearIds += id
                }
            } catch (_: Exception) {
                failedIds += id
            }
        }

        if (rearIds.isEmpty() && failedIds.isEmpty()) {
            return "PRORES RAW · HARDWARE SURVEY\nNo rear-facing Camera2 cameras are reported."
        }

        val physicalOnlySensors = mutableListOf<Pair<String, String>>()
        val physicalQueryFailures = mutableListOf<Pair<String, String>>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            rearIds.forEach { logicalId ->
                try {
                    val logical = manager.getCameraCharacteristics(logicalId)
                    val logicalMulti = logical.get(
                        CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                    )?.contains(
                        CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA
                    ) == true
                    if (logicalMulti) {
                        logical.physicalCameraIds.sorted().forEach physicalLoop@ { physicalId ->
                            // Standalone IDs are already inspected above. Only
                            // enumerate physical-only sensors through this route.
                            if (physicalId in cameraIds) return@physicalLoop
                            try {
                                manager.getCameraCharacteristics(physicalId)
                                physicalOnlySensors += logicalId to physicalId
                            } catch (_: Exception) {
                                physicalQueryFailures += logicalId to physicalId
                            }
                        }
                    }
                } catch (_: Exception) {
                    physicalQueryFailures += logicalId to "<physical ID enumeration>"
                }
            }
        }

        return buildString {
            appendLine("PRORES RAW · ALL REAR CAMERA SURVEY")
            appendLine("Camera IDs reported: ${cameraIds.size}")
            appendLine("Rear cameras identified: ${rearIds.size}")
            appendLine("Physical-only sensors identified: ${physicalOnlySensors.size}")
            appendLine("Camera IDs whose facing could not be inspected: ${failedIds.size}")
            appendLine("This is a hardware survey only; it does not record or encode ProRes RAW.")
            rearIds.forEachIndexed { index, id ->
                appendLine()
                appendLine("=== REAR CAMERA ${index + 1} · ID $id ===")
                try {
                    append(inspect(context, id).toDisplayText())
                } catch (error: Exception) {
                    appendLine("Inspection failed: ${error.javaClass.simpleName}: ${error.message ?: "no details"}")
                    appendLine("This camera's RAW support is unknown; it is not counted as unsupported.")
                }
            }
            if (physicalOnlySensors.isNotEmpty()) {
                appendLine()
                appendLine("PHYSICAL SENSORS ROUTED THROUGH LOGICAL REAR CAMERAS")
                physicalOnlySensors.forEachIndexed { index, (parentId, physicalId) ->
                    appendLine()
                    appendLine("=== PHYSICAL SENSOR ${index + 1} · ID $physicalId · PARENT $parentId ===")
                    appendLine("This sensor cannot be opened directly; capture must route each output through its parent logical camera.")
                    try {
                        append(inspect(context, physicalId).toDisplayText())
                    } catch (error: Exception) {
                        appendLine("Inspection failed: ${error.javaClass.simpleName}: ${error.message ?: "no details"}")
                        appendLine("This physical sensor's RAW support remains unknown.")
                    }
                }
            }
            if (failedIds.isNotEmpty() || physicalQueryFailures.isNotEmpty()) {
                appendLine()
                appendLine("CAMERA METADATA ERRORS")
                failedIds.forEach { id ->
                    appendLine("Camera ID $id: facing/capability query failed; support is unknown.")
                }
                physicalQueryFailures.forEach { (parentId, physicalId) ->
                    appendLine("Parent $parentId / physical ID $physicalId: physical metadata query failed; support is unknown.")
                }
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                appendLine()
                appendLine("Physical-only sensor metadata enumeration requires Android 10 or newer.")
            }
        }
    }

    fun inspect(context: Context, preferredCameraId: String? = null): Report {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = preferredCameraId ?: manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: manager.cameraIdList.firstOrNull()
            ?: throw IllegalStateException("No Camera2 cameras are available.")

        val chars = manager.getCameraCharacteristics(cameraId)
        val capabilities = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.toSet().orEmpty()
        val rawAdvertised = capabilities.contains(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW
        )
        val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val streams = if (rawAdvertised && streamMap != null) {
            streamMap.getOutputSizes(ImageFormat.RAW_SENSOR).orEmpty().map { size ->
                val duration = try {
                    streamMap.getOutputMinFrameDuration(ImageFormat.RAW_SENSOR, size)
                } catch (_: Exception) {
                    0L
                }
                val fps = RawVideoCapacityEstimator.maximumFramesPerSecond(duration)
                val bytesPerSecond = RawVideoCapacityEstimator.bytesPerSecondAt30Fps(
                    size.width, size.height
                )
                RawStream(size, duration, fps, bytesPerSecond)
            }.sortedByDescending { it.size.width.toLong() * it.size.height.toLong() }
        } else emptyList()

        val notes = mutableListOf<String>()
        if (!rawAdvertised) {
            notes += "This camera does not advertise Camera2 RAW_SENSOR capability."
        } else {
            notes += "RAW_SENSOR is a still-image capability; Android does not guarantee a sustained RAW video stream."
        }
        if (streams.any { it.minimumFrameDurationNs <= 0L }) {
            notes += "Some RAW stream frame durations are unavailable; their sustainable frame rate is unknown."
        }
        val rawStreamLimit = chars.get(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_RAW)
        val processedStreamLimit = chars.get(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_PROC)
        val aeTargetFpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.map { "${it.lower}–${it.upper} fps" }
            .orEmpty()
        when {
            rawStreamLimit == null -> {
                notes += "The device did not report its simultaneous RAW output stream limit; availability is unknown."
            }
            rawStreamLimit < 1 -> {
                notes += "The device reports zero available simultaneous RAW output streams."
            }
            else -> {
                notes += "The device advertises up to $rawStreamLimit simultaneous RAW output stream(s); this does not guarantee a stable real-time configuration."
            }
        }
        if (processedStreamLimit != null) {
            notes += "The device advertises up to $processedStreamLimit processed output stream(s), relevant to preview coexistence."
        }
        notes += "Theoretical frame-rate values are derived from Camera2 minimum frame duration and are not measured sustained recording rates."
        notes += "Bandwidth estimates assume 16 bits per pixel and exclude row padding, metadata, buffering and processing overhead."
        notes += "This survey does not test concurrent preview + RAW stream configuration, sustained throughput, thermal limits or ProRes RAW encoding."
        notes += "ProRes RAW encoding requires a supported and properly licensed implementation; ordinary video encoders cannot produce ProRes RAW."
        return Report(
            cameraId = cameraId,
            hardwareLevel = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL),
            rawCapabilityAdvertised = rawAdvertised,
            sensorPixelArray = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE),
            maximumRawStreams = chars.get(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_RAW),
            maximumProcessedStreams = chars.get(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_PROC),
            aeTargetFpsRanges = aeTargetFpsRanges,
            rawStreams = streams,
            notes = notes
        )
    }

    private fun hardwareLevelName(level: Int): String = when (level) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> "unknown ($level)"
    }

    private fun formatBytes(bytes: Long): String {
        val mib = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MiB", mib)
    }
}
