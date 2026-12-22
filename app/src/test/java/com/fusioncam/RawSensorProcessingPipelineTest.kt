package com.fusioncam

import android.hardware.camera2.CameraCharacteristics
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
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

        // The row-streamed renderer must produce exactly the same pixels as
        // the retained full-frame reference path.
        val demosaicer = RawSensorDemosaicer(RawSensorMosaicReader(frame))
        val reference = RawSensorDisplayRenderer.renderArgb(demosaicer.demosaic())
        val streamed = RawSensorDisplayRenderer.renderArgb(demosaicer)
        assertArrayEquals(reference, streamed)
    }

    @Test
    fun rejectsFramesAboveSafeProcessingPixelBudgetBeforeAllocatingOutput() {
        val frame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = byteArrayOf(0, 0),
            width = 12_001,
            height = 1_000,
            rowStride = 8_002,
            pixelStride = 2
        )
        try {
            RawSensorProcessingPipeline.renderDisplayArgb(frame)
            throw AssertionError("Expected oversized RAW frame to be rejected.")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("safe still-processing limit"))
        }
    }

    @Test
    fun estimatesPeakMemoryForRgbArgbInputAndRowCache() {
        val estimated = RawSensorProcessingPipeline.estimatePeakWorkingSetBytes(
            width = 100,
            height = 50,
            inputBytes = 10_000
        )
        // 100*3*4 RGB row + 100*50*4 ARGB + 100*5*4 row cache + input.
        assertEquals(33_200L, estimated)
    }

    @Test
    fun rejectsRawCopyBeforeAllocationWhenWorkingSetExceedsBudget() {
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorProcessingPipeline.requireFrameWithinProcessingBudget(
                width = 2,
                height = 2,
                inputBytes = (RawSensorProcessingPipeline.MAX_ESTIMATED_WORKING_SET_BYTES + 1L).toInt()
            )
        }
    }

    @Test
    fun rejectsWorkingSetEstimateAboveMemoryBudget() {
        val estimated = RawSensorProcessingPipeline.estimatePeakWorkingSetBytes(
            width = 2,
            height = 2,
            inputBytes = (RawSensorProcessingPipeline.MAX_ESTIMATED_WORKING_SET_BYTES + 1L).toInt()
        )
        assertTrue(estimated > RawSensorProcessingPipeline.MAX_ESTIMATED_WORKING_SET_BYTES)
    }

    @Test
    fun returnsUnboundedEstimateForInvalidDimensionsOrOversizedFrames() {
        assertEquals(
            Long.MAX_VALUE,
            RawSensorProcessingPipeline.estimatePeakWorkingSetBytes(0, 2, 8)
        )
        assertEquals(
            Long.MAX_VALUE,
            RawSensorProcessingPipeline.estimatePeakWorkingSetBytes(
                12_001, 1_000, 8
            )
        )
    }

    @Test
    fun rejectsMissingOrInvalidFrameDimensionsBeforeProcessing() {
        val missingWidth = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = byteArrayOf(0, 0),
            width = 0,
            height = 2,
            rowStride = 0,
            pixelStride = 2
        )
        val missingHeight = missingWidth.copy(width = 2, height = 0, rowStride = 4)

        assertThrows(IllegalArgumentException::class.java) {
            RawSensorProcessingPipeline.renderDisplayArgb(missingWidth)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorProcessingPipeline.renderDisplayArgb(missingHeight)
        }
    }

    @Test
    fun rejectsNonFiniteExposureCompensation() {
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

        assertThrows(IllegalArgumentException::class.java) {
            RawSensorProcessingPipeline.renderDisplayArgb(frame, Float.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorProcessingPipeline.renderDisplayArgb(frame, Float.POSITIVE_INFINITY)
        }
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

        // Exercise the row-streamed production path with the same per-frame
        // metadata and exposure as the full-frame reference implementation.
        // This catches differences in white balance, colour correction, and
        // exposure handling without requiring a full-resolution test fixture.
        val demosaicer = RawSensorDemosaicer(RawSensorMosaicReader(correctedFrame))
        val reference = RawSensorDisplayRenderer.renderArgb(
            demosaicer.demosaic(), exposureCompensationEv = 1.25f, metadata = metadata
        )
        val streamed = RawSensorDisplayRenderer.renderArgb(
            demosaicer, exposureCompensationEv = 1.25f, metadata = metadata
        )
        assertArrayEquals(reference, streamed)
    }

    @Test
    fun mapsDynamicBlackLevelsAcrossAllBayerArrangements() {
        val cases = listOf(
            Triple(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB, listOf(110, 120, 130, 140), listOf(10, 20, 30, 40)),
            Triple(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG, listOf(120, 110, 140, 130), listOf(20, 10, 40, 30)),
            Triple(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG, listOf(120, 140, 110, 130), listOf(20, 40, 10, 30)),
            Triple(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR, listOf(140, 120, 130, 110), listOf(40, 20, 30, 10))
        )

        cases.forEach { (arrangement, samples, expectedBlackLevels) ->
            val bytes = ByteArray(8)
            samples.forEachIndexed { index, sample ->
                bytes[index * 2] = (sample and 0xFF).toByte()
                bytes[index * 2 + 1] = (sample ushr 8).toByte()
            }
            val frame = RawVideoFrameBuffer.Frame(
                timestampNs = 1L,
                data = bytes,
                width = 2,
                height = 2,
                rowStride = 4,
                pixelStride = 2,
                captureMetadata = RawCaptureMetadata(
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
                    dynamicBlackLevel = listOf(10f, 20f, 30f, 40f),
                    dynamicWhiteLevel = 1000
                ),
                sensorFormat = RawSensorFormat(
                    pixelArrayWidth = 2,
                    pixelArrayHeight = 2,
                    activeArrayLeft = 0,
                    activeArrayTop = 0,
                    activeArrayRight = 2,
                    activeArrayBottom = 2,
                    colorFilterArrangement = arrangement,
                    blackLevelOffsets = listOf(0, 0, 0, 0),
                    whiteLevel = 1023,
                    rawOutputWidth = 2,
                    rawOutputHeight = 2
                )
            )
            val reader = RawSensorMosaicReader(frame)
            for (y in 0 until 2) {
                for (x in 0 until 2) {
                    val index = y * 2 + x
                    val expected = (samples[index] - expectedBlackLevels[index]).toFloat() /
                        (1000 - expectedBlackLevels[index]).toFloat()
                    assertEquals("Incorrect dynamic black-level channel for CFA $arrangement at ($x,$y).",
                        expected, reader.normalizedSampleAt(x, y), 0.00001f)
                }
            }
        }
    }

    @Test
    fun rendersBoundedThumbnailThroughProductionRawPipeline() {
        val frame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = byteArrayOf(
                0x00, 0x03, 0x00, 0x02,
                0x00, 0x02, 0x00, 0x01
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

        val thumbnail = RawSensorProcessingPipeline.renderThumbnailArgb(
            frame, maxDimension = 1, exposureCompensationEv = 0.5f
        )

        assertEquals(1, thumbnail.width)
        assertEquals(1, thumbnail.height)
        assertEquals(1, thumbnail.pixels.size)
        assertEquals(0xFF, thumbnail.pixels.single() ushr 24)
    }

    @Test
    fun rejectsInvalidThumbnailLimitBeforeRawProcessing() {
        val frame = RawVideoFrameBuffer.Frame(
            timestampNs = 1L,
            data = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0),
            width = 2,
            height = 2,
            rowStride = 4,
            pixelStride = 2
        )
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorProcessingPipeline.renderThumbnailArgb(frame, maxDimension = 0)
        }
    }

    @Test
    fun thumbnailBudgetCountsBoundedOutputInsteadOfFullResolutionArgb() {
        // A padded 12 MP RAW input can exceed the full-frame render budget
        // even though its 2048px thumbnail remains within the same limit.
        val inputBytes = 50_000_000
        val fullResolutionEstimate =
            RawSensorProcessingPipeline.estimatePeakWorkingSetBytes(
                width = 4_000,
                height = 3_000,
                inputBytes = inputBytes
            )
        val thumbnailEstimate =
            RawSensorProcessingPipeline.estimateThumbnailWorkingSetBytes(
                width = 4_000,
                height = 3_000,
                inputBytes = inputBytes,
                maxDimension = 2_048
            )

        assertTrue(fullResolutionEstimate > RawSensorProcessingPipeline.MAX_ESTIMATED_WORKING_SET_BYTES)
        assertTrue(thumbnailEstimate < RawSensorProcessingPipeline.MAX_ESTIMATED_WORKING_SET_BYTES)
        assertTrue(thumbnailEstimate < fullResolutionEstimate)
    }

    @Test
    fun thumbnailBudgetRejectsInvalidDimensionsAndMaximumSize() {
        assertEquals(
            Long.MAX_VALUE,
            RawSensorProcessingPipeline.estimateThumbnailWorkingSetBytes(0, 2, 8, 100)
        )
        assertEquals(
            Long.MAX_VALUE,
            RawSensorProcessingPipeline.estimateThumbnailWorkingSetBytes(2, 2, 8, 0)
        )
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorProcessingPipeline.requireThumbnailWithinProcessingBudget(
                width = 2,
                height = 2,
                inputBytes = 8,
                maxDimension = -1
            )
        }
    }


}
