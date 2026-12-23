package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoOutputMetadataFormatterTest {
    @Test
    fun formatsMeasuredBitrateAndDuration() {
        assertEquals(
            "20.5 Mbps average · 12.3 s",
            VideoOutputMetadataFormatter.describe(12_300L, 20_500_000L)
        )
    }

    @Test
    fun formatsDurationWhenBitrateIsUnavailable() {
        assertEquals(
            "8.0 s",
            VideoOutputMetadataFormatter.describe(8_000L, null)
        )
    }

    @Test
    fun formatsBitrateWhenDurationIsUnavailable() {
        assertEquals(
            "6.0 Mbps average",
            VideoOutputMetadataFormatter.describe(null, 6_000_000L)
        )
    }

    @Test
    fun omitsMissingOrInvalidMeasurements() {
        assertEquals("", VideoOutputMetadataFormatter.describe(null, null))
        assertEquals("", VideoOutputMetadataFormatter.describe(0L, -1L))
    }
}
