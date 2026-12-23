package com.fusioncam

/**
 * Interprets static Camera2 metadata conservatively for experimental RAW video.
 *
 * Camera2's RAW_SENSOR capability and minimum output frame duration describe
 * supported stream configurations, but they do not certify a repeating RAW
 * capture session, sustained throughput, thermal stability, or an encoder.
 */
internal enum class RawVideoReadiness(
    val displayName: String,
    val explanation: String
) {
    NO_RAW_SENSOR_SOURCE(
        "No advertised RAW_SENSOR source",
        "This camera does not advertise both RAW capability and a RAW_SENSOR output size. Genuine RAW video cannot be attempted through this advertised path."
    ),
    NO_RAW_STREAM_SLOT(
        "No simultaneous RAW output slot",
        "The camera reports no available simultaneous RAW output stream. A RAW recording session cannot be considered available."
    ),
    METADATA_INCOMPLETE(
        "RAW metadata incomplete",
        "Camera2 metadata is missing or invalid. RAW video support remains unknown; missing values are not treated as support."
    ),
    SESSION_TEST_REQUIRED(
        "Candidate only · real-time session test required",
        "A RAW_SENSOR source is advertised, but sustained repeating capture, preview coexistence, throughput, thermal stability and encoding remain unverified."
    )
}

internal object RawVideoReadinessAssessment {
    fun assess(
        rawCapabilityAdvertised: Boolean,
        rawOutputSizeCount: Int,
        maximumRawStreams: Int?
    ): RawVideoReadiness {
        if (!rawCapabilityAdvertised || rawOutputSizeCount <= 0) {
            return RawVideoReadiness.NO_RAW_SENSOR_SOURCE
        }
        if (maximumRawStreams == 0) {
            return RawVideoReadiness.NO_RAW_STREAM_SLOT
        }
        if (maximumRawStreams == null || maximumRawStreams < 0) {
            return RawVideoReadiness.METADATA_INCOMPLETE
        }
        return RawVideoReadiness.SESSION_TEST_REQUIRED
    }
}
