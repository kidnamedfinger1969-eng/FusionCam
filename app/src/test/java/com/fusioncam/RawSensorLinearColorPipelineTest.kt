package com.fusioncam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSensorLinearColorPipelineTest {
    private fun image() = RawSensorDemosaicer.RgbImage(
        width = 2,
        height = 1,
        pixels = floatArrayOf(0.2f, 0.4f, 0.6f, 0.7f, 0.3f, 0.1f)
    )

    private fun metadata(
        gains: List<Float>? = listOf(2f, 1f, 1.5f, 0.5f),
        transform: List<Float>? = listOf(
            1.1f, 0.1f, 0f,
            0f, 0.9f, 0.1f,
            0.05f, 0f, 1f
        )
    ) = RawCaptureMetadata(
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
        colorCorrectionGains = gains,
        colorCorrectionTransform = transform
    )

    @Test
    fun fusedPassMatchesSeparateWhiteBalanceThenColourCorrection() {
        val source = image()
        val metadata = metadata()
        val separate = RawSensorColorCorrector.apply(
            RawSensorWhiteBalancer.apply(source, metadata.colorCorrectionGains!!),
            metadata.colorCorrectionTransform!!
        )
        val fused = RawSensorLinearColorPipeline.applyIfAvailable(source, metadata)

        assertArrayEquals(separate.pixels, fused.pixels, 0.000001f)
        // The fused stage returns one new output, without modifying its input.
        assertArrayEquals(floatArrayOf(0.2f, 0.4f, 0.6f, 0.7f, 0.3f, 0.1f), source.pixels, 0f)
    }

    @Test
    fun malformedOptionalMetadataIsIgnoredIndependently() {
        val source = image()
        assertSame(source, RawSensorLinearColorPipeline.applyIfAvailable(
            source,
            metadata(gains = listOf(Float.NaN), transform = listOf(1f))
        ))
    }

    @Test
    fun appliesOnlyValidTransformWhenWhiteBalanceGainsAreMalformed() {
        val source = image()
        val transform = listOf(
            0f, 1f, 0f,
            1f, 0f, 0f,
            0f, 0f, 1f
        )
        val fused = RawSensorLinearColorPipeline.applyIfAvailable(
            source,
            metadata(gains = listOf(0f, 1f, 1f, 1f), transform = transform)
        )
        assertArrayEquals(
            floatArrayOf(0.4f, 0.2f, 0.6f, 0.3f, 0.7f, 0.1f),
            fused.pixels,
            0.000001f
        )
    }

    @Test
    fun returnsOriginalImageWhenHalColourMetadataIsAnIdentityTransform() {
        val source = image()
        val result = RawSensorLinearColorPipeline.applyIfAvailable(
            source,
            metadata(
                gains = listOf(1f, 1f, 1f, 1f),
                transform = listOf(
                    1f, 0f, 0f,
                    0f, 1f, 0f,
                    0f, 0f, 1f
                )
            )
        )
        assertSame(source, result)
    }

    @Test
    fun equalWhiteBalanceGainsWithoutMatrixDoNotAllocateACorrectedFrame() {
        val source = image()
        val result = RawSensorLinearColorPipeline.applyIfAvailable(
            source,
            metadata(gains = listOf(2f, 2f, 2f, 2f), transform = null)
        )
        assertSame(source, result)
    }

    @Test
    fun singularHalMatrixIsIgnoredInsteadOfCollapsingColourChannels() {
        val source = image()
        val singular = listOf(
            1f, 2f, 3f,
            2f, 4f, 6f,
            0f, 0f, 0f
        )
        val result = RawSensorLinearColorPipeline.applyIfAvailable(
            source,
            metadata(gains = listOf(1f, 1f, 1f, 1f), transform = singular)
        )
        assertSame(source, result)
    }

    @Test
    fun validMatrixWithLargeFiniteCoefficientsIsValidatedWithoutOverflow() {
        val source = image()
        val largeInvertible = listOf(
            1e30f, 0f, 0f,
            0f, 2e30f, 0f,
            0f, 0f, 3e30f
        )
        val result = RawSensorLinearColorPipeline.applyIfAvailable(
            source,
            metadata(gains = null, transform = largeInvertible)
        )
        // The matrix remains usable; the transform must not be discarded
        // merely because an unscaled determinant would overflow Float.
        assertTrue(result !== source)
        assertTrue(result.pixels.all { it.isFinite() && it > 0f })
    }

}
