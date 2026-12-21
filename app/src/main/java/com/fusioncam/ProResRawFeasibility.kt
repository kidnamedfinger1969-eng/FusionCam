package com.fusioncam

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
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
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val rearIds = manager.cameraIdList.filter { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        }
        if (rearIds.isEmpty()) return "PRORES RAW · HARDWARE SURVEY\nNo rear-facing Camera2 cameras are reported."
        return buildString {
            appendLine("PRORES RAW · ALL REAR CAMERA SURVEY")
            appendLine("Rear camera IDs reported: ${rearIds.size}")
            appendLine("This is a hardware survey only; it does not record or encode ProRes RAW.")
            rearIds.forEachIndexed { index, id ->
                appendLine()
                appendLine("=== REAR CAMERA ${index + 1} ===")
                append(inspect(context, id).toDisplayText())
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
        if (rawStreamLimit == null || rawStreamLimit < 1) {
            notes += "The device reports no available simultaneous RAW output stream slot."
        } else {
            notes += "The device advertises up to $rawStreamLimit simultaneous RAW output stream(s); this does not guarantee a stable real-time configuration."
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
