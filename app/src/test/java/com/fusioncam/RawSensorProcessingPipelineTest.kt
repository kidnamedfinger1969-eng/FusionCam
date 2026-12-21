package com.fusioncam

import android.hardware.camera2.CameraCharacteristics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSensorProcessingPipelineTest {
    @Test
    fun processesSmallRggbFrameIntoOpaqueDisplayPixels() {
        // 2x2 RGGB mosaic: R, G / G, B. Samples are unsigned little-endian 16-bit.
        val bytes = byteArrayOf(
            0x00, 0x03, 0x00, 0x02,
            0x00, 0x02, 0x00, 0x01
        )
        val frame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = bytes,
            width = 2,
            height = 2,
            rowStride = 4,
            pixelStride = 2,
            sensorFormat = RawSensorFormat(
                pixelArrayWidth = 2,
                pixelArrayHeight = 2,
                activeArrayLeft = 0,
                activeArrayTop = 0,
                activeArrayRight = 2,
                activeArrayBottom = 2,
                colorFilterArrangement = CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                blackLevelOffsets = listOf(0, 0, 0, 0),
                whiteLevel = 1023,
                rawOutputWidth = 2,
                rawOutputHeight = 2
            )
        )

        val pixels = RawSensorProcessingPipeline.renderDisplayArgb(frame)

        assertEquals(4, pixels.size)
        assertTrue(pixels.all { it ushr 24 == 0xFF })
    }

    @Test
    fun exposureCompensationChangesRenderedBrightness() {
        val frame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = byteArrayOf(
                0x00, 0x02, 0x00, 0x02,
                0x00, 0x02, 0x00, 0x02
            ),
            width = 2,
            height = 2,
            rowStride = 4,
            pixelStride = 2,
            sensorFormat = RawSensorFormat(
                pixelArrayWidth = 2,
                pixelArrayHeight = 2,
                activeArrayLeft = 0,
                activeArrayTop = 0,
                activeArrayRight = 2,
                activeArrayBottom = 2,
                colorFilterArrangement = CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                blackLevelOffsets = listOf(0, 0, 0, 0),
                whiteLevel = 1023,
                rawOutputWidth = 2,
                rawOutputHeight = 2
            )
        )

        val normal = RawSensorProcessingPipeline.renderDisplayArgb(frame)[0] and 0xFF
        val brighter = RawSensorProcessingPipeline.renderDisplayArgb(frame, 1f)[0] and 0xFF

        assertTrue(brighter > normal)
    }

    @Test
    fun appliesWhiteBalanceAndColourTransformFromTheSameRawFrame() {
        val bytes = byteArrayOf(
            0x00, 0x02, 0x00, 0x02,
            0x00, 0x02, 0x00, 0x02
        )
        val format = RawSensorFormat(
            pixelArrayWidth = 2,
            pixelArrayHeight = 2,
            activeArrayLeft = 0,
            activeArrayTop = 0,
            activeArrayRight = 2,
            activeArrayBottom = 2,
            colorFilterArrangement = CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            blackLevelOffsets = listOf(0, 0, 0, 0),
            whiteLevel = 1023,
            rawOutputWidth = 2,
            rawOutputHeight = 2
        )
        val uncorrectedFrame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = bytes,
            width = 2,
            height = 2,
            rowStride = 4,
            pixelStride = 2,
            sensorFormat = format
        )
        val metadata = RawCaptureMetadata(
            sensorTimestampNs = 1L,
            exposureTimeNs = null,
            sensitivityIso = null,
            frameDurationNs = null,
            rollingShutterSkewNs = null,
            aperture = null,
            focalLengthMm = null,
            aeState = null,
            afState = null,
            awbState = null,
            colorCorrectionGains = listOf(2f, 1f, 1f, 1f),
            // Swap red and green after white balance; preserve blue.
            colorCorrectionTransform = listOf(
                0f, 1f, 0f,
                1f, 0f, 0f,
                0f, 0f, 1f
            )
        )
        val correctedFrame = uncorrectedFrame.copy(captureMetadata = metadata)

        val baseline = RawSensorProcessingPipeline.renderDisplayArgb(uncorrectedFrame)
        val corrected = RawSensorProcessingPipeline.renderDisplayArgb(correctedFrame)

        assertTrue(baseline[0] != corrected[0])
        val correctedRed = (corrected[0] ushr 16) and 0xFF
        val correctedGreen = (corrected[0] ushr 8) and 0xFF
        assertTrue("The frame's red/green transform should swap the brighter channels.", correctedGreen > correctedRed)
    }
}
