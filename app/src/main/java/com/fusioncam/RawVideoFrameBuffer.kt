package com.fusioncam

import java.io.Closeable
import java.util.ArrayDeque

/**
 * Bounded, thread-safe staging buffer for experimental RAW video frames.
 *
 * Camera Image planes are copied before their Image is closed. The queue owns
 * those bytes and never retains an Image or camera callback object. Oldest
 * frames are evicted under pressure so memory use cannot grow without bound.
 *
 * This is a pipeline building block, not a RAW video recorder or encoder.
 */
internal class RawVideoFrameBuffer(
    private val maxFrames: Int = 4,
    private val maxBytes: Long = 128L * 1024L * 1024L
) : Closeable {

    data class Frame(
        val timestampNs: Long,
        val data: ByteArray,
        val width: Int = 0,
        val height: Int = 0,
        val rowStride: Int = 0,
        val pixelStride: Int = 0,
        val captureMetadata: RawCaptureMetadata? = null,
        val sensorFormat: RawSensorFormat? = null
    )

    data class Stats(
        val queuedFrames: Int,
        val queuedBytes: Long,
        val peakQueuedBytes: Long,
        val acceptedFrames: Long,
        val polledFrames: Long,
        val evictedFrames: Long,
        val rejectedFrames: Long,
        /** Accepted frames whose sensor timestamp did not advance. */
        val nonMonotonicTimestampFrames: Long
    )

    private val lock = Any()
    private val frames = ArrayDeque<Frame>()
    private var queuedBytes = 0L
    private var peakQueuedBytes = 0L
    private var acceptedFrames = 0L
    private var polledFrames = 0L
    private var evictedFrames = 0L
    private var rejectedFrames = 0L
    private var nonMonotonicTimestampFrames = 0L
    private var lastAcceptedTimestampNs: Long? = null
    private var closed = false

    init {
        require(maxFrames > 0) { "maxFrames must be greater than zero." }
        require(maxBytes > 0L) { "maxBytes must be greater than zero." }
    }

    /** Copies caller-owned bytes so later caller mutation cannot alter a queued frame. */
    fun offer(
        timestampNs: Long,
        bytes: ByteArray,
        width: Int = 0,
        height: Int = 0,
        rowStride: Int = 0,
        pixelStride: Int = 0
    ): Boolean {
        // Reject invalid timestamps and oversized input before copying. RAW
        // frames can be very large, so validation only inside enqueue() would
        // still allow a needless full-size temporary allocation on the caller thread.
        if (timestampNs <= 0L || bytes.isEmpty() || bytes.size.toLong() > maxBytes ||
            !hasValidMetadata(width, height, rowStride, pixelStride, bytes.size)
        ) {
            return synchronized(lock) {
                rejectedFrames++
                false
            }
        }
        return enqueue(
            timestampNs, bytes.copyOf(), width, height, rowStride, pixelStride, null
        )
    }

    /**
     * Takes ownership of a freshly allocated byte array without another copy.
     * The caller must not modify or reuse the array after calling this method.
     */
    fun offerOwned(
        timestampNs: Long,
        ownedBytes: ByteArray,
        width: Int = 0,
        height: Int = 0,
        rowStride: Int = 0,
        pixelStride: Int = 0,
        captureMetadata: RawCaptureMetadata? = null,
        sensorFormat: RawSensorFormat? = null
    ): Boolean = enqueue(
        timestampNs, ownedBytes, width, height, rowStride, pixelStride, captureMetadata, sensorFormat
    )

    private fun enqueue(
        timestampNs: Long,
        bytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        captureMetadata: RawCaptureMetadata? = null,
        sensorFormat: RawSensorFormat? = null
    ): Boolean = synchronized(lock) {
        if (closed || timestampNs <= 0L || bytes.isEmpty() || bytes.size.toLong() > maxBytes ||
            !hasValidMetadata(width, height, rowStride, pixelStride, bytes.size)
        ) {
            rejectedFrames++
            return@synchronized false
        }

        while (frames.isNotEmpty() &&
            (frames.size >= maxFrames || queuedBytes > maxBytes - bytes.size.toLong())
        ) {
            val removed = frames.removeFirst()
            queuedBytes -= removed.data.size.toLong()
            evictedFrames++
        }

        // Keep the frame for diagnostics rather than silently discarding it:
        // a repeated or regressing sensor timestamp is evidence that the
        // upstream source needs investigation before frames are encoded.
        val previousTimestamp = lastAcceptedTimestampNs
        if (previousTimestamp != null && timestampNs <= previousTimestamp) {
            nonMonotonicTimestampFrames++
        }
        lastAcceptedTimestampNs = timestampNs
        frames.addLast(Frame(timestampNs, bytes, width, height, rowStride, pixelStride, captureMetadata, sensorFormat))
        queuedBytes += bytes.size.toLong()
        acceptedFrames++
        if (queuedBytes > peakQueuedBytes) peakQueuedBytes = queuedBytes
        true
    }

    /**
     * Metadata is optional for generic callers (all zeros), but partial or
     * negative plane descriptions are never useful to a downstream RAW reader.
     */
    private fun hasValidMetadata(
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        dataSize: Int
    ): Boolean {
        if (width < 0 || height < 0 || rowStride < 0 || pixelStride < 0) return false
        // Generic buffer users may omit all plane metadata. Camera RAW users
        // must provide the complete tuple; partial metadata is ambiguous and
        // can cause downstream row/plane reads to address invalid memory.
        val metadataFree = width == 0 && height == 0 && rowStride == 0 && pixelStride == 0
        val complete = width > 0 && height > 0 && rowStride > 0 && pixelStride > 0
        if (metadataFree) return true
        if (!complete) return false

        // Validate the final addressed sample, not just the metadata tuple.
        // Camera RAW planes can include row padding, but the stride must still
        // cover every pixel and the byte array must contain the final row.
        // The final pixel does not need trailing pixel-stride padding:
        // only its sample bytes must be present. For 16-bit RAW samples this
        // is two bytes; smaller strides remain supported for generic callers.
        // RAW_SENSOR stores each sample in at least two bytes. The final
        // sample needs both bytes, but no padding after that sample is needed.
        if (pixelStride < 2) return false
        val requiredRowBytes = (width.toLong() - 1L) * pixelStride.toLong() + 2L
        if (rowStride.toLong() < requiredRowBytes) return false
        val finalRowOffset = (height.toLong() - 1L) * rowStride.toLong()
        // Compare against the remaining byte count instead of adding the
        // final row width, keeping the bounds check safe from integer overflow.
        if (finalRowOffset > dataSize.toLong()) return false
        return requiredRowBytes <= dataSize.toLong() - finalRowOffset
    }

    /**
     * Attaches a late Camera2 result to a frame that arrived first. Only an
     * exact sensor timestamp is accepted; already-polled/evicted frames cannot
     * be modified. The RAW byte array is retained without copying.
     */
    fun attachCaptureMetadata(metadata: RawCaptureMetadata): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        val pending = frames.toList()
        val index = pending.indexOfFirst { it.timestampNs == metadata.sensorTimestampNs }
        if (index < 0 || pending[index].captureMetadata != null) return@synchronized false
        frames.clear()
        pending.forEachIndexed { frameIndex, frame ->
            frames.addLast(
                if (frameIndex == index) frame.copy(captureMetadata = metadata) else frame
            )
        }
        true
    }

    /** Returns the oldest queued frame, transferring ownership to the caller. */
    fun poll(): Frame? = synchronized(lock) {
        if (closed || frames.isEmpty()) return@synchronized null
        frames.removeFirst().also {
            queuedBytes -= it.data.size.toLong()
            polledFrames++
        }
    }

    fun stats(): Stats = synchronized(lock) {
        Stats(
            queuedFrames = frames.size,
            queuedBytes = queuedBytes,
            peakQueuedBytes = peakQueuedBytes,
            acceptedFrames = acceptedFrames,
            polledFrames = polledFrames,
            evictedFrames = evictedFrames,
            rejectedFrames = rejectedFrames,
            nonMonotonicTimestampFrames = nonMonotonicTimestampFrames
        )
    }

    fun clear() = synchronized(lock) {
        frames.clear()
        queuedBytes = 0L
    }

    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            frames.clear()
            queuedBytes = 0L
        }
    }
}
