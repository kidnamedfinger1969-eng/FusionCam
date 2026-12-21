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
        val pixelStride: Int = 0
    )

    data class Stats(
        val queuedFrames: Int,
        val queuedBytes: Long,
        val peakQueuedBytes: Long,
        val acceptedFrames: Long,
        val evictedFrames: Long,
        val rejectedFrames: Long
    )

    private val lock = Any()
    private val frames = ArrayDeque<Frame>()
    private var queuedBytes = 0L
    private var peakQueuedBytes = 0L
    private var acceptedFrames = 0L
    private var evictedFrames = 0L
    private var rejectedFrames = 0L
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
        // Reject oversized input before copying it. RAW frames can be very large,
        // so checking only inside enqueue() would still allow a needless full-size
        // temporary allocation on the caller thread.
        if (bytes.isEmpty() || bytes.size.toLong() > maxBytes) {
            return synchronized(lock) {
                rejectedFrames++
                false
            }
        }
        return enqueue(
            timestampNs, bytes.copyOf(), width, height, rowStride, pixelStride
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
        pixelStride: Int = 0
    ): Boolean = enqueue(
        timestampNs, ownedBytes, width, height, rowStride, pixelStride
    )

    private fun enqueue(
        timestampNs: Long,
        bytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): Boolean = synchronized(lock) {
        if (closed || bytes.isEmpty() || bytes.size.toLong() > maxBytes ||
            !hasValidMetadata(width, height, rowStride, pixelStride)
        ) {
            rejectedFrames++
            return@synchronized false
        }

        while (frames.isNotEmpty() &&
            (frames.size >= maxFrames || queuedBytes + bytes.size.toLong() > maxBytes)
        ) {
            val removed = frames.removeFirst()
            queuedBytes -= removed.data.size.toLong()
            evictedFrames++
        }

        frames.addLast(Frame(timestampNs, bytes, width, height, rowStride, pixelStride))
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
        pixelStride: Int
    ): Boolean {
        if (width < 0 || height < 0 || rowStride < 0 || pixelStride < 0) return false
        // Generic buffer users may omit all plane metadata. Camera RAW users
        // must provide the complete tuple; partial metadata is ambiguous and
        // can cause downstream row/plane reads to address invalid memory.
        val metadataFree = width == 0 && height == 0 && rowStride == 0 && pixelStride == 0
        val complete = width > 0 && height > 0 && rowStride > 0 && pixelStride > 0
        return metadataFree || complete
    }

    /** Returns the oldest queued frame, transferring ownership to the caller. */
    fun poll(): Frame? = synchronized(lock) {
        if (closed || frames.isEmpty()) return@synchronized null
        frames.removeFirst().also { queuedBytes -= it.data.size.toLong() }
    }

    fun stats(): Stats = synchronized(lock) {
        Stats(
            queuedFrames = frames.size,
            queuedBytes = queuedBytes,
            peakQueuedBytes = peakQueuedBytes,
            acceptedFrames = acceptedFrames,
            evictedFrames = evictedFrames,
            rejectedFrames = rejectedFrames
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
