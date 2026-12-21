package com.fusioncam

import java.io.Closeable
import java.util.ArrayDeque

/**
 * Bounded, thread-safe staging buffer for experimental RAW video frames.
 *
 * Camera Image planes must be copied before the Image is closed. This class
 * deliberately owns only those copied bytes; it never retains an Image or
 * camera callback object. Oldest frames are evicted under pressure so memory
 * use cannot grow without bound.
 *
 * This is a pipeline building block, not a RAW video recorder or encoder.
 */
internal class RawVideoFrameBuffer(
    private val maxFrames: Int = 4,
    private val maxBytes: Long = 128L * 1024L * 1024L
) : Closeable {

    data class Frame(
        val timestampNs: Long,
        val data: ByteArray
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

    /**
     * Copies one completed RAW frame into the bounded queue.
     * Returns false when closed or when a single frame exceeds the byte cap.
     */
    fun offer(timestampNs: Long, bytes: ByteArray): Boolean = synchronized(lock) {
        if (closed || bytes.isEmpty() || bytes.size.toLong() > maxBytes) {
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

        val ownedCopy = bytes.copyOf()
        frames.addLast(Frame(timestampNs, ownedCopy))
        queuedBytes += ownedCopy.size.toLong()
        acceptedFrames++
        if (queuedBytes > peakQueuedBytes) peakQueuedBytes = queuedBytes
        true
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
