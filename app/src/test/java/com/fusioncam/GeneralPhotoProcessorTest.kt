package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneralPhotoProcessorTest {
    @Test
    fun preservesSelectedJpegQualityAndClampsInvalidValues() {
        assertEquals(100, GeneralPhotoProcessor.normalizeJpegQuality(100))
        assertEquals(95, GeneralPhotoProcessor.normalizeJpegQuality(95))
        assertEquals(85, GeneralPhotoProcessor.normalizeJpegQuality(85))
        assertEquals(1, GeneralPhotoProcessor.normalizeJpegQuality(0))
        assertEquals(100, GeneralPhotoProcessor.normalizeJpegQuality(101))
    }

    @Test
    fun keepsAlphaAndProducesValidChannelValues() {
        val result = GeneralPhotoProcessor.enhancePixelForTest(
            center = 0x7f7890a8,
            left = 0x7f7088a0,
            right = 0x7f8098b0,
            above = 0x7f748ca4,
            below = 0x7f7c94ac
        )
        assertEquals(0x7f, result ushr 24)
        assertTrue(((result ushr 16) and 0xff) in 0..255)
        assertTrue(((result ushr 8) and 0xff) in 0..255)
        assertTrue((result and 0xff) in 0..255)
    }

    @Test
    fun keepsNeutralGrayNeutralInAFlatArea() {
        val gray = 0xff808080.toInt()
        val result = GeneralPhotoProcessor.enhancePixelForTest(gray, gray, gray, gray, gray)
        val red = (result ushr 16) and 0xff
        val green = (result ushr 8) and 0xff
        val blue = result and 0xff
        assertTrue(kotlin.math.abs(red - green) <= 1)
        assertTrue(kotlin.math.abs(green - blue) <= 1)
        assertTrue(kotlin.math.abs(red - 128) <= 3)
    }

    @Test
    fun flatNeighbourhoodDoesNotGetAggressivelySharpened() {
        val pixel = 0xff707070.toInt()
        val result = GeneralPhotoProcessor.enhancePixelForTest(pixel, pixel, pixel, pixel, pixel)
        val outputLuma = (result ushr 16) and 0xff
        assertTrue(kotlin.math.abs(outputLuma - 112) <= 3)
    }

    @Test
    fun edgeDetailReceivesARestrainedSharpeningResponse() {
        val center = 0xffb0b0b0.toInt()
        val dark = 0xff606060.toInt()
        val result = GeneralPhotoProcessor.enhancePixelForTest(center, dark, dark, dark, dark)
        val output = (result ushr 16) and 0xff
        assertTrue(output > 176)
        assertTrue(output < 220)
    }

    @Test
    fun repeatedChromaticTextureIsProtectedFromChromaSmoothing() {
        val green = 0xff00b300.toInt()
        val magenta = 0xffff4dff.toInt()
        val result = GeneralPhotoProcessor.enhancePixelForTest(
            center = green,
            left = magenta,
            right = magenta,
            above = magenta,
            below = magenta,
            upperLeft = green,
            upperRight = green,
            lowerLeft = green,
            lowerRight = green
        )
        val chromaDrift = chromaDistance(result, green)
        val sourceChromaContrast = chromaDistance(green, magenta)
        assertTrue(chromaDrift < sourceChromaContrast * 0.06f)
    }

    private fun chromaDistance(first: Int, second: Int): Float {
        fun cb(pixel: Int): Float {
            val red = (pixel ushr 16) and 0xff
            val green = (pixel ushr 8) and 0xff
            val blue = pixel and 0xff
            return 128f - 0.168736f * red - 0.331264f * green + 0.5f * blue
        }
        fun cr(pixel: Int): Float {
            val red = (pixel ushr 16) and 0xff
            val green = (pixel ushr 8) and 0xff
            val blue = pixel and 0xff
            return 128f + 0.5f * red - 0.418688f * green - 0.081312f * blue
        }
        val deltaCb = cb(first) - cb(second)
        val deltaCr = cr(first) - cr(second)
        return kotlin.math.sqrt(deltaCb * deltaCb + deltaCr * deltaCr)
    }

    @Test
    fun uniformPixelRemainsWithinByteRangeAtBlackAndWhiteLimits() {
        val black = 0xff000000.toInt()
        val white = 0xffffffff.toInt()
        val processedBlack = GeneralPhotoProcessor.enhancePixelForTest(black, black, black, black, black)
        val processedWhite = GeneralPhotoProcessor.enhancePixelForTest(white, white, white, white, white)
        assertEquals(0, processedBlack and 0xff)
        assertEquals(255, processedWhite and 0xff)
    }
}
