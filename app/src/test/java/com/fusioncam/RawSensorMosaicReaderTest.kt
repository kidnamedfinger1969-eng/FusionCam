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
    fun readsSamplesWhenPixelStrideContainsInterleavedPadding() {
        // Two-byte samples are four bytes apart, with row padding as well.
        // This guards against assuming that RAW samples are tightly packed.
        val bytes = byteArrayOf(
            0x34, 0x12, 0x55, 0x55, 0x78, 0x56, 0x55, 0x55, 0x00, 0x00,
            0xbc.toByte(), 0x9a.toByte(), 0x55, 0x55, 0xf0.toByte(), 0xde.toByte(),
            0x55, 0x55
        )
        val reader = RawSensorMosaicReader(
            frame(
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                bytes,
                rowStride = 10,
                pixelStride = 4
            )
        )
        assertEquals(0x1234, reader.sampleAt(0, 0))
        assertEquals(0x5678, reader.sampleAt(1, 0))
        assertEquals(0x9abc, reader.sampleAt(0, 1))
        assertEquals(0xdef0, reader.sampleAt(1, 1))
    }

    @Test
    fun acceptsRowsWithoutTrailingPaddingAfterFinalPixel() {
        // Pixel stride is four bytes, but each row needs only the final
        // sample's two bytes after the preceding pixel offset.
        val bytes = byteArrayOf(
            0x34, 0x12, 0x55, 0x55, 0x78, 0x56,
            0xbc.toByte(), 0x9a.toByte(), 0x55, 0x55, 0xf0.toByte(), 0xde.toByte()
        )
        val reader = RawSensorMosaicReader(
            frame(
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                bytes,
                rowStride = 6,
                pixelStride = 4
            )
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
    fun rejectsUnsupportedCfaArrangementBeforeProcessingStarts() {
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorMosaicReader(frame(-1, ByteArray(8)))
        }
    }

    @Test
    fun rejectsFrameWhoseDimensionsDisagreeWithSensorDescriptor() {
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            ByteArray(8)
        )
        val mismatched = base.copy(
            sensorFormat = base.sensorFormat!!.copy(rawOutputWidth = 4)
        )
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorMosaicReader(mismatched)
        }
    }

    @Test
    fun rejectsStructurallyInvalidSensorCalibrationBeforeReadingSamples() {
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            ByteArray(8)
        )
        val invalid = base.copy(
            sensorFormat = base.sensorFormat!!.copy(blackLevelOffsets = listOf(0, -1, 0, 0))
        )
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorMosaicReader(invalid)
        }
    }
    @Test
    fun normalizesSamplesUsingPerFrameBlackAndWhiteLevels() {
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            byteArrayOf(
                0x58, 0x02, 0x8a.toByte(), 0x02,
                0xbc.toByte(), 0x02, 0xee.toByte(), 0x02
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

    @Test
    fun mapsDynamicBlackLevelsByCfaColourAndGreenRowForEveryBayerPattern() {
        // Camera2 calibration order is R, G_even, G_odd, B. The 2x2
        // positional order differs for three of the four Bayer patterns.
        val cases = listOf(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB to listOf(0, 1, 2, 3),
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG to listOf(1, 0, 3, 2),
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG to listOf(1, 3, 0, 2),
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR to listOf(3, 1, 2, 0)
        )
        val blackLevels = listOf(100, 200, 300, 400)
        cases.forEach { (arrangement, channelsByPixel) ->
            val bytes = ByteArray(8)
            channelsByPixel.forEachIndexed { pixel, channel ->
                val sample = blackLevels[channel] + (1100 - blackLevels[channel]) / 2
                bytes[pixel * 2] = (sample and 0xff).toByte()
                bytes[pixel * 2 + 1] = (sample shr 8).toByte()
            }
            val base = frame(arrangement, bytes)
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
                dynamicBlackLevel = blackLevels.map { it.toFloat() },
                dynamicWhiteLevel = 1100
            )
            val reader = RawSensorMosaicReader(base.copy(captureMetadata = metadata))
            for (y in 0 until 2) {
                for (x in 0 until 2) {
                    assertEquals("arrangement=$arrangement x=$x y=$y",
                        0.5f, reader.normalizedSampleAt(x, y), 0.0001f)
                }
            }
        }
    }

    @Test
    fun usesStaticBlackLevelPatternByPixelPositionNotCfaColour() {
        // Static SENSOR_BLACK_LEVEL_PATTERN values are indexed by 2x2
        // sensor position, unlike dynamic R/G_even/G_odd/B calibration.
        val offsets = listOf(100, 200, 300, 400)
        val samples = listOf(600, 650, 700, 750)
        val bytes = ByteArray(8)
        samples.forEachIndexed { pixel, sample ->
            bytes[pixel * 2] = (sample and 0xff).toByte()
            bytes[pixel * 2 + 1] = (sample shr 8).toByte()
        }
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR,
            bytes
        )
        val format = base.sensorFormat!!.copy(
            blackLevelOffsets = offsets,
            whiteLevel = 1100
        )
        val reader = RawSensorMosaicReader(base.copy(sensorFormat = format))

        for (y in 0 until 2) {
            for (x in 0 until 2) {
                assertEquals(0.5f, reader.normalizedSampleAt(x, y), 0.0001f)
            }
        }
    }

    @Test
    fun fallsBackToStaticCalibrationWhenDynamicHalValuesAreMalformed() {
        val offsets = listOf(100, 200, 300, 400)
        val samples = listOf(600, 650, 700, 750)
        val bytes = ByteArray(8)
        samples.forEachIndexed { pixel, sample ->
            bytes[pixel * 2] = (sample and 0xff).toByte()
            bytes[pixel * 2 + 1] = (sample shr 8).toByte()
        }
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR,
            bytes
        )
        val format = base.sensorFormat!!.copy(
            blackLevelOffsets = offsets,
            whiteLevel = 1100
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
            dynamicBlackLevel = listOf(-100f, Float.NaN, Float.POSITIVE_INFINITY, -1f),
            dynamicWhiteLevel = 50
        )
        val reader = RawSensorMosaicReader(
            base.copy(sensorFormat = format, captureMetadata = metadata)
        )

        for (y in 0 until 2) {
            for (x in 0 until 2) {
                assertEquals(0.5f, reader.normalizedSampleAt(x, y), 0.0001f)
            }
        }
    }


    @Test
    fun fallsBackToStaticWhiteLevelWhenDynamicWhiteIsNotAboveBlack() {
        val bytes = byteArrayOf(0x58, 0x02, 0x8a.toByte(), 0x02, 0xbc.toByte(), 0x02, 0xee.toByte(), 0x02)
        val base = frame(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB, bytes)
        val format = base.sensorFormat!!.copy(blackLevelOffsets = listOf(100, 100, 100, 100), whiteLevel = 1100)
        val metadata = RawCaptureMetadata(
            sensorTimestampNs = 1L, exposureTimeNs = null, sensitivityIso = null,
            frameDurationNs = null, rollingShutterSkewNs = null, aperture = null,
            focalLengthMm = null, aeState = null, afState = null, awbState = null,
            dynamicBlackLevel = listOf(100f, 100f, 100f, 100f), dynamicWhiteLevel = 50
        )
        val reader = RawSensorMosaicReader(base.copy(sensorFormat = format, captureMetadata = metadata))
        assertEquals(0.5f, reader.normalizedSampleAt(0, 0), 0.0001f)
    }

    @Test
    fun fallsBackToStaticBlackLevelWhenDynamicBlackLevelIsNegative() {
        val bytes = byteArrayOf(0x58, 0x02, 0x8a.toByte(), 0x02, 0xbc.toByte(), 0x02, 0xee.toByte(), 0x02)
        val base = frame(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB, bytes)
        val format = base.sensorFormat!!.copy(blackLevelOffsets = listOf(100, 100, 100, 100), whiteLevel = 1100)
        val metadata = RawCaptureMetadata(
            sensorTimestampNs = 1L, exposureTimeNs = null, sensitivityIso = null,
            frameDurationNs = null, rollingShutterSkewNs = null, aperture = null,
            focalLengthMm = null, aeState = null, afState = null, awbState = null,
            dynamicBlackLevel = listOf(-1f, 100f, 100f, 100f), dynamicWhiteLevel = 1100
        )
        val reader = RawSensorMosaicReader(base.copy(sensorFormat = format, captureMetadata = metadata))
        assertEquals(0.5f, reader.normalizedSampleAt(0, 0), 0.0001f)
    }


    @Test
    fun normalizesUsingDynamicCalibrationWhenStaticCalibrationIsAbsent() {
        val bytes = byteArrayOf(
            0x58, 0x02, 0x8a.toByte(), 0x02,
            0xbc.toByte(), 0x02, 0xee.toByte(), 0x02
        )
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            bytes
        )
        val format = base.sensorFormat!!.copy(
            blackLevelOffsets = null,
            whiteLevel = null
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
        val reader = RawSensorMosaicReader(
            base.copy(sensorFormat = format, captureMetadata = metadata)
        )

        for (y in 0 until 2) {
            for (x in 0 until 2) {
                assertEquals(0.5f, reader.normalizedSampleAt(x, y), 0.0001f)
            }
        }
    }

    @Test
    fun reportsUnavailableCalibrationInsteadOfCrashingWhenOptionalLevelsAreMissing() {
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            ByteArray(8)
        )
        val format = base.sensorFormat!!.copy(
            blackLevelOffsets = null,
            whiteLevel = null
        )
        val reader = RawSensorMosaicReader(base.copy(sensorFormat = format))

        assertThrows(IllegalStateException::class.java) {
            reader.normalizedSampleAt(0, 0)
        }
    }


    @Test
    fun normalizedRowMatchesPerPixelResultsAndSupportsReusedDestination() {
        val bytes = byteArrayOf(
            0x58, 0x02, 0x8a.toByte(), 0x02, 0x00, 0x00,
            0xbc.toByte(), 0x02, 0xee.toByte(), 0x02, 0x00, 0x00
        )
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            bytes,
            rowStride = 6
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
        val destination = FloatArray(4) { -1f }

        reader.normalizedRowInto(0, destination, 1)
        assertEquals(-1f, destination[0], 0f)
        assertEquals(reader.normalizedSampleAt(0, 0), destination[1], 0.0001f)
        assertEquals(reader.normalizedSampleAt(1, 0), destination[2], 0.0001f)

        reader.normalizedRowInto(1, destination, 1)
        assertEquals(reader.normalizedSampleAt(0, 1), destination[1], 0.0001f)
        assertEquals(reader.normalizedSampleAt(1, 1), destination[2], 0.0001f)
        assertEquals(-1f, destination[3], 0f)
    }

    @Test
    fun normalizedRowRejectsInvalidRowsAndInsufficientDestinationCapacity() {
        val reader = RawSensorMosaicReader(
            frame(
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                ByteArray(8)
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            reader.normalizedRowInto(2, FloatArray(2))
        }
        assertThrows(IllegalArgumentException::class.java) {
            reader.normalizedRowInto(0, FloatArray(2), 1)
        }
    }


    @Test
    fun normalizedRowSupportsAvailableChannelsWhenAnotherCfaChannelIsUncalibrated() {
        val bytes = byteArrayOf(
            0x58, 0x02, 0x8a.toByte(), 0x02,
            0xbc.toByte(), 0x02, 0xee.toByte(), 0x02
        )
        val base = frame(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            bytes
        )
        val format = base.sensorFormat!!.copy(
            blackLevelOffsets = null,
            whiteLevel = null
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
            dynamicBlackLevel = listOf(100f, 200f, Float.NaN, 400f),
            dynamicWhiteLevel = 1100
        )
        val reader = RawSensorMosaicReader(
            base.copy(sensorFormat = format, captureMetadata = metadata)
        )
        val row = FloatArray(2)

        reader.normalizedRowInto(0, row)
        assertEquals(0.5f, row[0], 0.0001f)
        assertEquals(0.5f, row[1], 0.0001f)
        assertThrows(IllegalStateException::class.java) {
            reader.normalizedRowInto(1, row)
        }
    }

    @Test
    fun normalizedRowsUseCorrectDynamicCalibrationForEveryBayerArrangement() {
        val cases = listOf(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB to
                arrayOf(intArrayOf(0, 1), intArrayOf(2, 3)),
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG to
                arrayOf(intArrayOf(1, 0), intArrayOf(3, 2)),
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG to
                arrayOf(intArrayOf(1, 3), intArrayOf(0, 2)),
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR to
                arrayOf(intArrayOf(3, 1), intArrayOf(2, 0))
        )
        val blackLevels = intArrayOf(100, 200, 300, 400)
        val whiteLevel = 1100

        cases.forEach { (arrangement, channels) ->
            val width = 4
            val height = 4
            val bytes = ByteArray(width * height * 2)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val channel = channels[y and 1][x and 1]
                    val black = blackLevels[channel]
                    val sample = black + (whiteLevel - black) / 2
                    val offset = (y * width + x) * 2
                    bytes[offset] = (sample and 0xff).toByte()
                    bytes[offset + 1] = (sample shr 8).toByte()
                }
            }
            val base = frame(
                arrangement,
                bytes,
                width = width,
                height = height,
                rowStride = width * 2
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
                dynamicBlackLevel = blackLevels.map { it.toFloat() },
                dynamicWhiteLevel = whiteLevel
            )
            val reader = RawSensorMosaicReader(base.copy(captureMetadata = metadata))
            val row = FloatArray(width)
            for (y in 0 until height) {
                reader.normalizedRowInto(y, row)
                row.forEachIndexed { x, value ->
                    assertEquals(
                        "arrangement=$arrangement x=$x y=$y",
                        0.5f,
                        value,
                        0.0001f
                    )
                }
            }
        }
    }

}
