package com.fusioncam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSensorDisplayRendererTest {
    private fun testDemosaicer(width: Int = 4, height: Int = 2): RawSensorDemosaicer {
        val bytes = ByteArray(width * height * 2)
        for (index in 0 until width * height) {
            val sample = 2048
            bytes[index * 2] = (sample and 0xff).toByte()
            bytes[index * 2 + 1] = (sample shr 8).toByte()
        }
        val format = RawSensorFormat(
            pixelArrayWidth = width,
            pixelArrayHeight = height,
            activeArrayLeft = 0,
            activeArrayTop = 0,
            activeArrayRight = width,
            activeArrayBottom = height,
            colorFilterArrangement = android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            blackLevelOffsets = listOf(0, 0, 0, 0),
            whiteLevel = 4095,
            rawOutputWidth = width,
            rawOutputHeight = height
        )
        val frame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = bytes,
            width = width,
            height = height,
            rowStride = width * 2,
            pixelStride = 2,
            sensorFormat = format
        )
        return RawSensorDemosaicer(RawSensorMosaicReader(frame))
    }

    @Test
    fun returnsOpaqueArgbForEveryPixel() {
        val image = RawSensorDemosaicer.RgbImage(2, 1, floatArrayOf(
            0.1f, 0.2f, 0.3f,
            0.4f, 0.5f, 0.6f
        ))
        val result = RawSensorDisplayRenderer.renderArgb(image)
        assertEquals(2, result.size)
        assertTrue(result.all { it ushr 24 == 0xFF })
    }

    @Test
    fun brighterLinearInputProducesBrighterDisplayOutput() {
        fun pixel(value: Float) = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(value, value, value)
        )
        val dark = RawSensorDisplayRenderer.renderArgb(pixel(0.1f))[0] and 0xFF
        val bright = RawSensorDisplayRenderer.renderArgb(pixel(0.8f))[0] and 0xFF
        assertTrue(bright > dark)
    }

    @Test
    fun highlightValuesRollOffWithoutWrapping() {
        val image = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(1f, 4f, 20f)
        )
        val pixel = RawSensorDisplayRenderer.renderArgb(image)[0]
        val red = (pixel ushr 16) and 0xFF
        val green = (pixel ushr 8) and 0xFF
        val blue = pixel and 0xFF
        assertTrue(red in 1..255)
        assertTrue(green >= red)
        assertTrue(blue >= green)
        assertEquals(0xFF, pixel ushr 24)
    }

    @Test
    fun positiveExposureBrightensAndNegativeExposureDarkens() {
        val image = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.25f, 0.25f, 0.25f))
        val darker = RawSensorDisplayRenderer.renderArgb(image, -1f)[0] and 0xFF
        val normal = RawSensorDisplayRenderer.renderArgb(image)[0] and 0xFF
        val brighter = RawSensorDisplayRenderer.renderArgb(image, 1f)[0] and 0xFF
        assertTrue(darker < normal)
        assertTrue(normal < brighter)
    }

    @Test
    fun extremePositiveLinearValuesSaturateToWhiteInsteadOfWrappingToBlack() {
        val image = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        )
        val pixel = RawSensorDisplayRenderer.renderArgb(image)[0]
        assertEquals(0xFFFFFFFF.toInt(), pixel)
    }

    @Test
    fun nonFiniteSensorSamplesAreHandledWithoutProducingInvalidArgb() {
        val image = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        )
        assertEquals(0xFF00FF00.toInt(), RawSensorDisplayRenderer.renderArgb(image)[0])
    }

    @Test
    fun fusedColourCorrectionMatchesCorrectedIntermediateWithoutExtraRgbFrame() {
        val image = RawSensorDemosaicer.RgbImage(
            2, 1, floatArrayOf(0.2f, 0.4f, 0.6f, 0.7f, 0.3f, 0.1f)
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
            colorCorrectionGains = listOf(2f, 1f, 1.5f, 0.5f),
            colorCorrectionTransform = listOf(
                1.1f, 0.1f, 0f,
                0f, 0.9f, 0.1f,
                0.05f, 0f, 1f
            )
        )
        val correctedIntermediate = RawSensorLinearColorPipeline.applyIfAvailable(image, metadata)
        val expected = RawSensorDisplayRenderer.renderArgb(correctedIntermediate, 0.5f)
        val actual = RawSensorDisplayRenderer.renderArgb(image, 0.5f, metadata)

        assertArrayEquals(expected, actual)
    }

    @Test
    fun rejectsNonFiniteExposure() {
        val image = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.2f, 0.2f))
        try {
            RawSensorDisplayRenderer.renderArgb(image, Float.NaN)
            throw AssertionError("Expected invalid exposure to be rejected.")
        } catch (_: IllegalArgumentException) { }
    }

    @Test
    fun clampsNegativeAndInfiniteLinearChannelsWithoutCorruptingOtherChannels() {
        val image = RawSensorDemosaicer.RgbImage(
            1, 1, floatArrayOf(-0.5f, Float.POSITIVE_INFINITY, 0.25f)
        )
        val pixel = RawSensorDisplayRenderer.renderArgb(image)[0]
        assertEquals(0, (pixel ushr 16) and 0xFF)
        assertEquals(255, (pixel ushr 8) and 0xFF)
        assertTrue((pixel and 0xFF) in 1..254)
        assertEquals(0xFF, pixel ushr 24)
    }

    @Test
    fun rejectsExposureValuesWhoseScaleOverflowsOrUnderflows() {
        val image = RawSensorDemosaicer.RgbImage(1, 1, floatArrayOf(0.2f, 0.2f, 0.2f))
        listOf(Float.MAX_VALUE, -Float.MAX_VALUE, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { exposure ->
            try {
                RawSensorDisplayRenderer.renderArgb(image, exposure)
                throw AssertionError("Expected exposure $exposure to be rejected.")
            } catch (_: IllegalArgumentException) { }
        }
    }


    @Test
    fun rowStreamingRendererMatchesFullFrameRendererWithColourMetadata() {
        val width = 4
        val height = 4
        val bytes = ByteArray(width * height * 2)
        for (pixel in 0 until width * height) {
            val sample = 2048
            bytes[pixel * 2] = (sample and 0xff).toByte()
            bytes[pixel * 2 + 1] = (sample shr 8).toByte()
        }
        val format = RawSensorFormat(
            pixelArrayWidth = width,
            pixelArrayHeight = height,
            activeArrayLeft = 0,
            activeArrayTop = 0,
            activeArrayRight = width,
            activeArrayBottom = height,
            colorFilterArrangement = android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            blackLevelOffsets = listOf(0, 0, 0, 0),
            whiteLevel = 4095,
            rawOutputWidth = width,
            rawOutputHeight = height
        )
        val frame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = bytes,
            width = width,
            height = height,
            rowStride = width * 2,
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
            colorCorrectionGains = listOf(1.8f, 1f, 1.2f, 1.4f),
            colorCorrectionTransform = listOf(
                1.1f, 0.05f, 0f,
                0f, 0.95f, 0.05f,
                0.02f, 0f, 1.05f
            )
        )
        val demosaicer = RawSensorDemosaicer(
            RawSensorMosaicReader(frame.copy(captureMetadata = metadata))
        )

        val expected = RawSensorDisplayRenderer.renderArgb(
            demosaicer.demosaic(),
            exposureCompensationEv = 0.5f,
            metadata = metadata
        )
        val actual = RawSensorDisplayRenderer.renderArgb(
            demosaicer,
            exposureCompensationEv = 0.5f,
            metadata = metadata
        )

        assertArrayEquals(expected, actual)
    }


    @Test
    fun fullSizeThumbnailMatchesTheExistingFullResolutionRenderer() {
        val demosaicer = testDemosaicer()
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
            colorCorrectionGains = listOf(1.8f, 1f, 1.2f, 1.4f),
            colorCorrectionTransform = listOf(
                1.1f, 0.05f, 0f,
                0f, 0.95f, 0.05f,
                0.02f, 0f, 1.05f
            )
        )
        val expected = RawSensorDisplayRenderer.renderArgb(
            demosaicer.demosaic(), 0.5f, metadata
        )
        val actual = RawSensorDisplayRenderer.renderThumbnail(
            demosaicer, maxDimension = 4, exposureCompensationEv = 0.5f,
            metadata = metadata
        )

        assertEquals(4, actual.width)
        assertEquals(2, actual.height)
        assertArrayEquals(expected, actual.pixels)
    }

    @Test
    fun downsampledThumbnailMatchesLinearAreaAverageOfSourcePixels() {
        val width = 4
        val height = 4
        val bytes = ByteArray(width * height * 2)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val sample = 512 + x * 450 + y * 230
                val offset = (y * width + x) * 2
                bytes[offset] = (sample and 0xff).toByte()
                bytes[offset + 1] = (sample ushr 8).toByte()
            }
        }
        val frame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = bytes,
            width = width,
            height = height,
            rowStride = width * 2,
            pixelStride = 2,
            sensorFormat = RawSensorFormat(
                pixelArrayWidth = width,
                pixelArrayHeight = height,
                activeArrayLeft = 0,
                activeArrayTop = 0,
                activeArrayRight = width,
                activeArrayBottom = height,
                colorFilterArrangement = android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
                blackLevelOffsets = listOf(0, 0, 0, 0),
                whiteLevel = 4095,
                rawOutputWidth = width,
                rawOutputHeight = height
            )
        )
        val demosaicer = RawSensorDemosaicer(RawSensorMosaicReader(frame))
        val totalRgb = FloatArray(3)
        var pixelCount = 0
        demosaicer.forEachRgbRow { _, row ->
            for (x in 0 until width) {
                val offset = x * 3
                totalRgb[0] += row[offset]
                totalRgb[1] += row[offset + 1]
                totalRgb[2] += row[offset + 2]
                pixelCount++
            }
        }
        val averageRgb = FloatArray(3) { totalRgb[it] / pixelCount.toFloat() }
        val expected = RawSensorDisplayRenderer.renderArgb(
            RawSensorDemosaicer.RgbImage(1, 1, averageRgb)
        ).single()
        val actual = RawSensorDisplayRenderer.renderThumbnail(
            demosaicer, maxDimension = 1
        ).pixels.single()

        assertEquals(expected, actual)
    }

    @Test
    fun thumbnailCapsLongestEdgeWithoutUpscalingOrLargeIntermediateImage() {
        val demosaicer = testDemosaicer()
        val thumbnail = RawSensorDisplayRenderer.renderThumbnail(
            demosaicer, maxDimension = 2
        )

        assertEquals(2, thumbnail.width)
        assertEquals(1, thumbnail.height)
        assertEquals(2, thumbnail.pixels.size)
        assertTrue(thumbnail.pixels.all { it ushr 24 == 0xFF })

        val largerLimit = RawSensorDisplayRenderer.renderThumbnail(
            demosaicer, maxDimension = 100
        )
        assertEquals(4, largerLimit.width)
        assertEquals(2, largerLimit.height)
    }

    @Test
    fun rejectsNonPositiveThumbnailDimensionsAndInvalidExposure() {
        val demosaicer = testDemosaicer()
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorDisplayRenderer.renderThumbnail(demosaicer, maxDimension = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorDisplayRenderer.renderThumbnail(
                demosaicer, maxDimension = 2,
                exposureCompensationEv = Float.NaN
            )
        }
    }


    @Test
    fun thumbnailPreservesLandscapeAndPortraitOrientationWithinRequestedBound() {
        val landscape = RawSensorDisplayRenderer.renderThumbnail(
            testDemosaicer(width = 4, height = 2),
            maxDimension = 2
        )
        val portrait = RawSensorDisplayRenderer.renderThumbnail(
            testDemosaicer(width = 2, height = 4),
            maxDimension = 2
        )

        assertEquals(2, landscape.width)
        assertEquals(1, landscape.height)
        assertEquals(1, portrait.width)
        assertEquals(2, portrait.height)
        assertTrue(landscape.pixels.all { it ushr 24 == 0xFF })
        assertTrue(portrait.pixels.all { it ushr 24 == 0xFF })
    }

    @Test
    fun thumbnailRejectsNegativeMaximumDimension() {
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorDisplayRenderer.renderThumbnail(
                testDemosaicer(), maxDimension = -1
            )
        }
    }


}
