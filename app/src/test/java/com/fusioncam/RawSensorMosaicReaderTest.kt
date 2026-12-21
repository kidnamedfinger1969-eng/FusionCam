package com.fusioncam

import android.hardware.camera2.CameraCharacteristics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RawSensorMosaicReaderTest {
    private fun frame(arrangement: Int, bytes: ByteArray, width: Int = 2, height: Int = 2,
                      rowStride: Int = 4, pixelStride: Int = 2): RawVideoFrameBuffer.Frame {
        val format = RawSensorFormat(
            pixelArrayWidth = width,
            pixelArrayHeight = height,
            activeArrayLeft = 0,
            activeArrayTop = 0,
            activeArrayRight = width,
            activeArrayBottom = height,
            colorFilterArrangement = arrangement,
            blackLevelOffsets = listOf(0, 0, 0, 0),
            whiteLevel = 4095,
            rawOutputWidth = width,
            rawOutputHeight = height
        )
        return RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = bytes,
            width = width,
            height = height,
            rowStride = rowStride,
            pixelStride = pixelStride,
            sensorFormat = format
        )
    }

    @Test
    fun readsUnsignedLittleEndianSamplesUsingRowAndPixelStride() {
        // Two pixels per row, followed by two padding bytes.
        val bytes = byteArrayOf(
            0x34, 0x12, 0x78, 0x56, 0x00, 0x00,
            0xbc.toByte(), 0x9a.toByte(), 0xf0.toByte(), 0xde.toByte()
        )
        val reader = RawSensorMosaicReader(
            frame(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                bytes, rowStride = 6)
        )
        assertEquals(0x1234, reader.sampleAt(0, 0))
        assertEquals(0x5678, reader.sampleAt(1, 0))
        assertEquals(0x9abc, reader.sampleAt(0, 1))
        assertEquals(0xdef0, reader.sampleAt(1, 1))
    }

    @Test
    fun identifiesRggbMosaicSites() {
        val reader = RawSensorMosaicReader(
            frame(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                ByteArray(8))
        )
        assertEquals(RawSensorMosaicReader.SiteColor.RED, reader.colorAt(0, 0))
        assertEquals(RawSensorMosaicReader.SiteColor.GREEN, reader.colorAt(1, 0))
        assertEquals(RawSensorMosaicReader.SiteColor.GREEN, reader.colorAt(0, 1))
        assertEquals(RawSensorMosaicReader.SiteColor.BLUE, reader.colorAt(1, 1))
    }

    @Test
    fun identifiesAllFourBayerArrangementsAtTopLeft() {
        val arrangements = listOf(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB to RawSensorMosaicReader.SiteColor.RED,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG to RawSensorMosaicReader.SiteColor.GREEN,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG to RawSensorMosaicReader.SiteColor.GREEN,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR to RawSensorMosaicReader.SiteColor.BLUE
        )
        arrangements.forEach { (arrangement, expected) ->
            val reader = RawSensorMosaicReader(frame(arrangement, ByteArray(8)))
            assertEquals(expected, reader.colorAt(0, 0))
        }
    }

    @Test
    fun rejectsTruncatedPlaneAndOutOfRangeCoordinates() {
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorMosaicReader(
                frame(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                    ByteArray(7))
            )
        }
        val reader = RawSensorMosaicReader(
            frame(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                ByteArray(8))
        )
        assertThrows(IllegalArgumentException::class.java) { reader.sampleAt(2, 0) }
        assertThrows(IllegalArgumentException::class.java) { reader.colorAt(0, 2) }
    }

    @Test
    fun rejectsUnsupportedCfaArrangementWhenColourIsRequested() {
        val reader = RawSensorMosaicReader(frame(-1, ByteArray(8)))
        assertThrows(IllegalStateException::class.java) { reader.colorAt(0, 0) }
    }
    @Test
    fun normalizesSamplesUsingPerFrameBlackAndWhiteLevels() {
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            byteArrayOf(
                0x58, 0x02, 0xbc.toByte(), 0x02,
                0x20, 0x03, 0x84.toByte(), 0x03
            )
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
            dynamicBlackLevel = listOf(100f, 200f, 300f, 400f),
            dynamicWhiteLevel = 1100
        )
        val reader = RawSensorMosaicReader(base.copy(captureMetadata = metadata))
        assertEquals(0.5f, reader.normalizedSampleAt(0, 0), 0.0001f)
        assertEquals(0.5f, reader.normalizedSampleAt(1, 0), 0.0001f)
        assertEquals(0.5f, reader.normalizedSampleAt(0, 1), 0.0001f)
        assertEquals(0.5f, reader.normalizedSampleAt(1, 1), 0.0001f)
    }

}
