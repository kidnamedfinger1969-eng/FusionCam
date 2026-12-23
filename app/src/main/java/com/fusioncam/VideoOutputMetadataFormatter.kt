package com.fusioncam

import java.util.Locale

/** Pure formatting for measurements read from a finalized encoded video. */
internal object VideoOutputMetadataFormatter {
    fun describe(
        durationMs: Long?,
        averageBitrateBitsPerSecond: Long?
    ): String {
        val parts = mutableListOf<String>()
        averageBitrateBitsPerSecond?.takeIf { it > 0L }?.let {
            parts += String.format(Locale.US, "%.1f Mbps average", it / 1_000_000.0)
        }
        durationMs?.takeIf { it > 0L }?.let {
            parts += String.format(Locale.US, "%.1f s", it / 1000.0)
        }
        return parts.joinToString(" · ")
    }
}
