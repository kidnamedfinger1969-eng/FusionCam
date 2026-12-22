package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Stress coverage for the synchronized RAW frame staging queue.
 *
 * Multiple camera/processing producers may contend for the same bounded
 * staging buffer. The queue must remain within both configured limits while
 * accounting for every accepted frame and every eviction.
 */
class RawVideoFrameBufferConcurrencyTest {
    @Test
    fun concurrentProducersNeverExceedFrameOrByteBudget() {
        val workerCount = 8
        val offersPerWorker = 500
        val frameBytes = ByteArray(32) { 0x5A }
        val buffer = RawVideoFrameBuffer(maxFrames = 8, maxBytes = 256)
        val executor = Executors.newFixedThreadPool(workerCount)
        val start = CountDownLatch(1)

        try {
            val tasks = (0 until workerCount).map { worker ->
                executor.submit {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    repeat(offersPerWorker) { index ->
                        val timestamp = worker.toLong() * offersPerWorker + index + 1L
                        assertTrue(buffer.offer(timestamp, frameBytes))
                    }
                }
            }

            start.countDown()
            tasks.forEach { it.get(15, TimeUnit.SECONDS) }

            val stats = buffer.stats()
            val expectedAccepted = workerCount.toLong() * offersPerWorker

            assertEquals(expectedAccepted, stats.acceptedFrames)
            assertEquals(0L, stats.rejectedFrames)
            assertTrue(stats.queuedFrames <= 8)
            assertTrue(stats.queuedBytes <= 256L)
            assertTrue(stats.peakQueuedBytes <= 256L)
            assertEquals(stats.queuedFrames.toLong() * frameBytes.size, stats.queuedBytes)
            assertEquals(expectedAccepted - stats.queuedFrames, stats.evictedFrames)
        } finally {
            executor.shutdownNow()
            buffer.close()
        }
    }
}
