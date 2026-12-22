package com.fusioncam

internal data class RawCameraOutputSize(val width: Int, val height: Int)

internal data class RearRawCameraCandidate(
    val cameraId: String,
    val isRearCamera: Boolean,
    val rawCapabilityAdvertised: Boolean,
    val rawSizes: List<RawCameraOutputSize>
)

internal data class RearRawCameraSelection(
    val cameraId: String,
    val rawSizes: List<RawCameraOutputSize>
)

internal enum class RearRawAvailability {
    AVAILABLE,
    UNSUPPORTED,
    UNKNOWN
}

/**
 * Result of reading one Camera2 camera's characteristics.
 * A null facing or failed query means the camera's capabilities are unknown.
 */
internal data class CameraRawProbe(
    val isRearCamera: Boolean?,
    val querySucceeded: Boolean,
    val rawCapabilityAdvertised: Boolean = false,
    val rawOutputSizeCount: Int = 0
)

internal object CameraRawSupport {
    fun hasUsableRearRaw(
        isRearCamera: Boolean,
        rawCapabilityAdvertised: Boolean,
        rawOutputSizeCount: Int
    ): Boolean = isRearCamera && rawCapabilityAdvertised && rawOutputSizeCount > 0

    /**
     * Selects the highest-resolution genuine RAW path from rear cameras only.
     * Invalid dimensions, front cameras, and cameras without the RAW capability
     * flag are excluded even when they advertise a RAW_SENSOR size by itself.
     */
    fun selectBestRearRawCamera(
        candidates: List<RearRawCameraCandidate>
    ): RearRawCameraSelection? {
        return candidates.mapNotNull { candidate ->
            val validSizes = candidate.rawSizes
                .filter { it.width > 0 && it.height > 0 }
                .distinctBy { it.width to it.height }
                .sortedByDescending { it.width.toLong() * it.height.toLong() }
            if (!hasUsableRearRaw(
                    candidate.isRearCamera,
                    candidate.rawCapabilityAdvertised,
                    validSizes.size
                )
            ) {
                null
            } else {
                RearRawCameraSelection(candidate.cameraId, validSizes)
            }
        }.maxByOrNull { selection ->
            val largest = selection.rawSizes.first()
            largest.width.toLong() * largest.height.toLong()
        }
    }

    /**
     * Never turn an inspection error into a definitive unsupported result.
     * A known usable rear camera wins; otherwise every camera must have been
     * inspected successfully before we can say RAW is unsupported.
     */
    fun availability(probes: List<CameraRawProbe>): RearRawAvailability {
        if (probes.isEmpty()) return RearRawAvailability.UNKNOWN
        if (probes.any {
                it.querySucceeded && it.isRearCamera == true &&
                    hasUsableRearRaw(true, it.rawCapabilityAdvertised, it.rawOutputSizeCount)
            }
        ) return RearRawAvailability.AVAILABLE
        if (probes.any { !it.querySucceeded || it.isRearCamera == null }) {
            return RearRawAvailability.UNKNOWN
        }
        if (probes.none { it.isRearCamera == true }) return RearRawAvailability.UNKNOWN
        return RearRawAvailability.UNSUPPORTED
    }
}
