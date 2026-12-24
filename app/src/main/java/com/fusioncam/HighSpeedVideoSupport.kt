package com.fusioncam

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CameraManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Size
import kotlin.math.roundToLong

internal data class HighSpeedVideoSize(val width: Int, val height: Int) {
    val isValid: Boolean get() = width > 0 && height > 0
}

internal data class HighSpeedFpsRange(val lower: Int, val upper: Int) {
    val isValid: Boolean get() = lower > 0 && upper >= lower
    fun contains(fps: Int): Boolean = isValid && fps in lower..upper
}

/**
 * Selects a practical high-speed AVC bitrate target from frame workload and
 * the selected encoder's advertised range. The 0.20 bits/pixel/frame value is
 * a quality-oriented heuristic, not a guarantee of visual quality or throughput.
 */
internal object HighSpeedVideoBitratePolicy {
    const val TARGET_BITS_PER_PIXEL_PER_FRAME = 0.20

    fun select(
        width: Int,
        height: Int,
        frameRate: Int,
        supportedRange: IntRange
    ): Int? {
        if (width <= 0 || height <= 0 || frameRate <= 0 ||
            supportedRange.isEmpty() || supportedRange.first <= 0
        ) return null

        val pixels = width.toLong() * height.toLong()
        if (pixels > Long.MAX_VALUE / frameRate.toLong()) return null
        val pixelFramesPerSecond = pixels * frameRate.toLong()
        val target = (pixelFramesPerSecond.toDouble() *
            TARGET_BITS_PER_PIXEL_PER_FRAME).roundToLong()
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
            .toInt()
        return target.coerceIn(supportedRange.first, supportedRange.last)
    }
}

internal data class HighSpeedVideoMode(
    val size: HighSpeedVideoSize,
    val fpsRange: HighSpeedFpsRange
)

/** Filters Camera2 constrained-high-speed modes without implying they are recordable by this app. */
internal object HighSpeedVideoSupport {
    const val TARGET_FPS = 120

    fun modes(
        sizes: List<HighSpeedVideoSize>,
        rangesBySize: Map<HighSpeedVideoSize, List<HighSpeedFpsRange>>
    ): List<HighSpeedVideoMode> = sizes.asSequence()
        .filter { it.isValid }
        .distinct()
        .flatMap { size ->
            rangesBySize[size].orEmpty().asSequence()
                .filter { it.isValid }
                .distinct()
                .map { HighSpeedVideoMode(size, it) }
        }
        .sortedWith(
            compareByDescending<HighSpeedVideoMode> { it.size.width.toLong() * it.size.height }
                .thenByDescending { it.fpsRange.upper }
                .thenBy { it.fpsRange.lower }
        )
        .toList()

    fun modesForFps(modes: List<HighSpeedVideoMode>, fps: Int): List<HighSpeedVideoMode> {
        if (fps <= 0) return emptyList()
        return modes.filter { it.fpsRange.contains(fps) }
    }
}

/**
 * A rear Camera2 constrained-high-speed mode that also has a matching AVC
 * encoder size/rate capability. Capability discovery is not a capture test.
 */
internal data class HighSpeedVideoRecordingMode(
    val cameraId: String,
    val size: HighSpeedVideoSize,
    val fpsRange: HighSpeedFpsRange,
    val encoderName: String,
    val videoBitrate: Int,
    val requestedFps: Int
) {
    // The advertised range upper bound is not the user's requested recording rate.
    // Keep the target explicit so a 30–240 FPS range does not configure the
    // MediaRecorder for 240 FPS when FusionCam is recording in 120 FPS mode.
    val frameRate: Int get() = requestedFps
}

/**
 * Chooses 50 Hz exposure compensation for 50 Hz mains lighting where the
 * camera advertises it. AUTO is a safe fallback; unsupported modes are never forced.
 */
internal object HighSpeedVideoAntibandingSupport {
    fun preferredMode(advertisedModes: IntArray?): Int? {
        val modes = advertisedModes?.toSet().orEmpty()
        return when {
            CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ in modes ->
                CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ
            CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO in modes ->
                CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO
            else -> null
        }
    }
}

/** Read-only survey and mode selection for a future/active high-speed recorder. */
internal object HighSpeedVideoFeasibility {
    /**
     * Picks the strongest rear-camera mode that includes the requested FPS and
     * has at least one AVC encoder reporting the same dimensions and rate.
     * Exact fixed ranges are preferred over variable ranges containing the FPS.
     */
    fun findBestRecordingMode(
        context: Context,
        targetFps: Int = HighSpeedVideoSupport.TARGET_FPS
    ): HighSpeedVideoRecordingMode? {
        if (targetFps <= 0) return null
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val encoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                info.isEncoder && info.supportedTypes.any {
                    it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)
                }
            }
        }.getOrDefault(emptyList())
        if (encoders.isEmpty()) return null

        val candidates = mutableListOf<HighSpeedVideoRecordingMode>()
        manager.cameraIdList.forEach cameraLoop@{ cameraId ->
            try {
                val chars = manager.getCameraCharacteristics(cameraId)
                if (chars.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) {
                    return@cameraLoop
                }
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?: return@cameraLoop
                val sizes = map.highSpeedVideoSizes.orEmpty().map {
                    HighSpeedVideoSize(it.width, it.height)
                }
                val rangesBySize = sizes.distinct().associateWith { size ->
                    runCatching {
                        map.getHighSpeedVideoFpsRangesFor(Size(size.width, size.height))
                            .orEmpty()
                            .map { HighSpeedFpsRange(it.lower, it.upper) }
                    }.getOrDefault(emptyList())
                }
                val modes = HighSpeedVideoSupport.modes(sizes, rangesBySize)
                    .filter { it.fpsRange.contains(targetFps) }
                modes.forEach modeLoop@{ mode ->
                    encoders.forEach encoderLoop@{ encoder ->
                        val capabilities = runCatching {
                            encoder.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                        }.getOrNull() ?: return@encoderLoop
                        val videoCapabilities = capabilities.videoCapabilities
                        val supportsSizeRate = runCatching {
                            videoCapabilities.areSizeAndRateSupported(
                                mode.size.width, mode.size.height, targetFps.toDouble()
                            )
                        }.getOrDefault(false)
                        if (supportsSizeRate) {
                            val bitrate = HighSpeedVideoBitratePolicy.select(
                                width = mode.size.width,
                                height = mode.size.height,
                                frameRate = targetFps,
                                supportedRange = videoCapabilities.bitrateRange.lower..videoCapabilities.bitrateRange.upper
                            ) ?: return@encoderLoop
                            candidates += HighSpeedVideoRecordingMode(
                                cameraId = cameraId,
                                size = mode.size,
                                fpsRange = mode.fpsRange,
                                encoderName = encoder.name,
                                videoBitrate = bitrate,
                                requestedFps = targetFps
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                // One inaccessible rear camera must not hide another usable candidate.
            }
        }
        return candidates.sortedWith(
            compareBy<HighSpeedVideoRecordingMode> {
                if (it.fpsRange.lower == targetFps && it.fpsRange.upper == targetFps) 0 else 1
            }.thenByDescending { it.size.width.toLong() * it.size.height }
                .thenBy { it.fpsRange.upper - it.fpsRange.lower }
                .thenBy { it.encoderName }
        ).firstOrNull()
    }

    fun inspectAllRearCameras(context: Context): String {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val rearIds = manager.cameraIdList.filter { id ->
            runCatching {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            }.getOrDefault(false)
        }
        if (rearIds.isEmpty()) {
            return "120 FPS · REAR CAMERA SURVEY\nNo rear-facing Camera2 cameras are reported."
        }

        val avcEncoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                info.isEncoder && info.supportedTypes.any {
                    it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)
                }
            }
        }.getOrDefault(emptyList())

        return buildString {
            appendLine("120 FPS · REAR CAMERA SURVEY")
            appendLine("Rear Camera2 IDs: ${rearIds.size}")
            appendLine("AVC encoders reported: ${avcEncoders.size}")
            appendLine("This is a capability survey only; it does not record video.")
            rearIds.forEachIndexed { index, cameraId ->
                appendLine()
                appendLine("=== REAR CAMERA ${index + 1} · ID ${cameraId} ===")
                try {
                    val characteristics = manager.getCameraCharacteristics(cameraId)
                    val streamMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    val sizes = streamMap?.highSpeedVideoSizes.orEmpty().map {
                        HighSpeedVideoSize(it.width, it.height)
                    }
                    val rangesBySize = sizes.distinct().associateWith { size ->
                        runCatching {
                            streamMap?.getHighSpeedVideoFpsRangesFor(Size(size.width, size.height))
                                .orEmpty()
                                .map { HighSpeedFpsRange(it.lower, it.upper) }
                        }.getOrDefault(emptyList())
                    }
                    val allModes = HighSpeedVideoSupport.modes(sizes, rangesBySize)
                    val targetModes = HighSpeedVideoSupport.modesForFps(
                        allModes, HighSpeedVideoSupport.TARGET_FPS
                    )
                    if (allModes.isEmpty()) {
                        appendLine("Camera2 constrained-high-speed sizes/ranges: not advertised")
                    } else {
                        appendLine("Camera2 constrained-high-speed modes:")
                        allModes.forEach { mode ->
                            appendLine(
                                "• ${mode.size.width} × ${mode.size.height} · " +
                                    "${mode.fpsRange.lower}–${mode.fpsRange.upper} FPS"
                            )
                        }
                    }
                    if (targetModes.isEmpty()) {
                        appendLine("120 FPS camera mode: NOT ADVERTISED")
                    } else {
                        appendLine("120 FPS camera mode: ADVERTISED")
                        targetModes.forEach { mode ->
                            val encoderSupports = avcEncoders.any { encoder ->
                                supportsAvcSizeAndRate(
                                    encoder, mode.size.width, mode.size.height,
                                    HighSpeedVideoSupport.TARGET_FPS
                                )
                            }
                            appendLine(
                                "• ${mode.size.width} × ${mode.size.height}: " +
                                    if (encoderSupports) {
                                        "AVC encoder reports 120 FPS size/rate support"
                                    } else {
                                        "no matching AVC encoder support reported"
                                    }
                            )
                        }
                    }
                } catch (error: Exception) {
                    appendLine("Survey failed: ${error.message ?: error.javaClass.simpleName}")
                }
            }
            appendLine()
            appendLine("IMPORTANT")
            appendLine("Camera2 high-speed modes and encoder capability queries are necessary checks, not proof of a stable recording pipeline.")
            appendLine("FusionCam now includes a dedicated CameraConstrainedHighSpeedCaptureSession recording path. Successful operation, encoded frame rate, dropped frames and sustained thermal stability still require validation on the physical A54.")
            appendLine("The existing CameraX normal-speed recorder remains unchanged.")
        }
    }

    private fun supportsAvcSizeAndRate(
        encoder: MediaCodecInfo, width: Int, height: Int, fps: Int
    ): Boolean = runCatching {
        encoder.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            .videoCapabilities
            .areSizeAndRateSupported(width, height, fps.toDouble())
    }.getOrDefault(false)
}
