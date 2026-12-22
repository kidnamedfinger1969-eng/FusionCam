package com.fusioncam

import android.hardware.camera2.CameraCharacteristics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSensorDemosaicerTest {
    private fun reader(
        arrangement: Int,
        width: Int = 6,
        height: Int = 6,
        valueFor: (RawSensorMosaicReader.SiteColor, Int, Int) -> Int
    ): RawSensorMosaicReader {
        val bytes = ByteArray(width * height * 2)
        val colors = RawSensorMosaicReader.SiteColor.values()
        fun colorAt(x: Int, y: Int): RawSensorMosaicReader.SiteColor {
            val evenX = x and 1 == 0
            val evenY = y and 1 == 0
            return when (arrangement) {
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB ->
                    if (evenY) { if (evenX) colors[0] else colors[1] }
                    else { if (evenX) colors[1] else colors[2] }
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG ->
                    if (evenY) { if (evenX) colors[1] else colors[0] }
                    else { if (evenX) colors[2] else colors[1] }
                CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG ->
                    if (evenY) { if (evenX) colors[1] else colors[2] }
                    else { if (evenX) colors[0] else colors[1] }
                else ->
                    if (evenY) { if (evenX) colors[2] else colors[1] }
                    else { if (evenX) colors[1] else colors[0] }
            }
        }
        for (y in 0 until height) for (x in 0 until width) {
            val sample = valueFor(colorAt(x, y), x, y)
            val offset = (y * width + x) * 2
            bytes[offset] = (sample and 0xff).toByte()
            bytes[offset + 1] = (sample shr 8).toByte()
        }
        val format = RawSensorFormat(
            pixelArrayWidth = width, pixelArrayHeight = height,
            activeArrayLeft = 0, activeArrayTop = 0,
            activeArrayRight = width, activeArrayBottom = height,
            colorFilterArrangement = arrangement,
            blackLevelOffsets = listOf(0, 0, 0, 0),
            whiteLevel = 1000, rawOutputWidth = width, rawOutputHeight = height
        )
        return RawSensorMosaicReader(
            RawVideoFrameBuffer.Frame(
                timestampNs = 1L, data = bytes, width = width, height = height,
                rowStride = width * 2, pixelStride = 2, sensorFormat = format
            )
        )
    }

    @Test
    fun reconstructsConstantNeutralFieldAtEveryBayerSiteAndBorder() {
        val arrangements = listOf(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR
        )
        arrangements.forEach { arrangement ->
            val image = RawSensorDemosaicer(
                reader(arrangement) { _, _, _ -> 500 }
            ).demosaic()
            for (y in 0 until image.height) for (x in 0 until image.width) {
                assertEquals(0.5f, image.redAt(x, y), 0.0001f)
                assertEquals(0.5f, image.greenAt(x, y), 0.0001f)
                assertEquals(0.5f, image.blueAt(x, y), 0.0001f)
            }
        }
    }

    @Test
    fun reconstructsIndependentFlatRedGreenAndBlueChannels() {
        val image = RawSensorDemosaicer(
            reader(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB) { color, _, _ ->
                when (color) {
                    RawSensorMosaicReader.SiteColor.RED -> 800
                    RawSensorMosaicReader.SiteColor.GREEN -> 400
                    RawSensorMosaicReader.SiteColor.BLUE -> 200
                }
            }
        ).demosaic()
        for (y in 0 until image.height) for (x in 0 until image.width) {
            assertEquals(0.8f, image.redAt(x, y), 0.0001f)
            assertEquals(0.4f, image.greenAt(x, y), 0.0001f)
            assertEquals(0.2f, image.blueAt(x, y), 0.0001f)
        }
    }

    @Test
    fun rollingRowCacheMatchesReferenceAcrossAllBayerArrangementsAndRingWraps() {
        val arrangements = listOf(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG,
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR
        )
        for (arrangement in arrangements) {
            val source = reader(arrangement, width = 7, height = 13) { color, x, y ->
                val base = when (color) {
                    RawSensorMosaicReader.SiteColor.RED -> 700
                    RawSensorMosaicReader.SiteColor.GREEN -> 400
                    RawSensorMosaicReader.SiteColor.BLUE -> 150
                }
                base + x * 3 + y * 5
            }
            val actual = RawSensorDemosaicer(source).demosaic()
            val targets = RawSensorMosaicReader.SiteColor.values()

            for (y in 0 until source.height) {
                for (x in 0 until source.width) {
                    for ((channel, target) in targets.withIndex()) {
                        var nearestDistance = Int.MAX_VALUE
                        var sum = 0f
                        var count = 0
                        for (sampleY in maxOf(0, y - 2)..minOf(source.height - 1, y + 2)) {
                            for (sampleX in maxOf(0, x - 2)..minOf(source.width - 1, x + 2)) {
                                if (source.colorAt(sampleX, sampleY) != target) continue
                                val dx = sampleX - x
                                val dy = sampleY - y
                                val distance = dx * dx + dy * dy
                                if (distance < nearestDistance) {
                                    nearestDistance = distance
                                    sum = source.normalizedSampleAt(sampleX, sampleY)
                                    count = 1
                                } else if (distance == nearestDistance) {
                                    sum += source.normalizedSampleAt(sampleX, sampleY)
                                    count++
                                }
                            }
                        }
                        val expected = sum / count
                        val observed = when (channel) {
                            0 -> actual.redAt(x, y)
                            1 -> actual.greenAt(x, y)
                            else -> actual.blueAt(x, y)
                        }
                        assertEquals(
                            "CFA=$arrangement pixel=($x,$y) channel=$target",
                            expected,
                            observed,
                            0.000001f
                        )
                    }
                }
            }
        }
    }

    @Test
    fun rejectsRgbDimensionsThatWouldOverflowArrayIndexing() {
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorDemosaicer.RgbImage(Int.MAX_VALUE, 2, FloatArray(0))
        }
    }

    @Test
    fun rejectsImagesSmallerThanOneBayerCell() {
        val tiny = reader(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            width = 1, height = 2
        ) { _, _, _ -> 500 }
        assertThrows(IllegalArgumentException::class.java) {
            RawSensorDemosaicer(tiny).demosaic()
        }

        val minimum = reader(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            width = 2, height = 2
        ) { _, _, _ -> 500 }
        assertEquals(2, RawSensorDemosaicer(minimum).demosaic().width)
    }
    @Test
    fun streamedRowsAreDeliveredInOrderUsingOneReusableBuffer() {
        val source = reader(
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,
            width = 7,
            height = 13
        ) { color, x, y ->
            val base = when (color) {
                RawSensorMosaicReader.SiteColor.RED -> 700
                RawSensorMosaicReader.SiteColor.GREEN -> 400
                RawSensorMosaicReader.SiteColor.BLUE -> 150
            }
            base + x * 3 + y * 5
        }
        val demosaicer = RawSensorDemosaicer(source)
        val rowIndices = mutableListOf<Int>()
        var firstRowBuffer: FloatArray? = null
        var allRowsShareBuffer = true

        demosaicer.forEachRgbRow { rowIndex, row ->
            rowIndices += rowIndex
            if (firstRowBuffer == null) {
                firstRowBuffer = row
            } else if (firstRowBuffer !== row) {
                allRowsShareBuffer = false
            }
        }

        assertEquals((0 until source.height).toList(), rowIndices)
        assertTrue("Streaming must reuse one RGB row buffer.", allRowsShareBuffer)
        assertEquals(source.width * 3, requireNotNull(firstRowBuffer).size)
    }

}
