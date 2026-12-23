package com.fusioncam

import android.hardware.camera2.CaptureRequest
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineFaceDetectionSupportTest {
    @Test
    fun fullFaceDetectionIsPreferredWhenAdvertised() {
        val mode = OfflineFaceDetectionSupport.selectMode(
            availableModes = intArrayOf(
                CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE,
                CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
            ),
            hasRequestKey = true,
            hasResultKey = true
        )

        assertEquals(CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL, mode)
    }

    @Test
    fun simpleFaceDetectionIsUsedWhenFullIsUnavailable() {
        val mode = OfflineFaceDetectionSupport.selectMode(
            availableModes = intArrayOf(CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE),
            hasRequestKey = true,
            hasResultKey = true
        )

        assertEquals(CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE, mode)
    }

    @Test
    fun faceDetectionIsDisabledWhenRequestOrResultMetadataIsUnavailable() {
        val modes = intArrayOf(
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE,
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
        )

        assertEquals(
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF,
            OfflineFaceDetectionSupport.selectMode(modes, false, true)
        )
        assertEquals(
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF,
            OfflineFaceDetectionSupport.selectMode(modes, true, false)
        )
        assertEquals(
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF,
            OfflineFaceDetectionSupport.selectMode(null, true, true)
        )
    }

    @Test
    fun onlyFacesAtOrAboveConfidenceThresholdAreCounted() {
        assertEquals(2, OfflineFaceDetectionSupport.countConfidentFaces(listOf(49, 50, 89, 12)))
        assertEquals(0, OfflineFaceDetectionSupport.countConfidentFaces(emptyList()))
    }
}
