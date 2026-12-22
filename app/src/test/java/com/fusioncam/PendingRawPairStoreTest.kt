package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingRawPairStoreTest {
    @Test
    fun roundTripsMatchedMediaUris() {
        val dng = "content://media/external/images/media/101"
        val jpeg = "content://media/external/images/media/102"
        val decoded = PendingRawPairStore.decode(PendingRawPairStore.encode(dng, jpeg)!!)
        assertEquals(EncodedPendingRawPair(dng, jpeg), decoded)
    }

    @Test
    fun rejectsMalformedEntries() {
        assertNull(PendingRawPairStore.decode(""))
        assertNull(PendingRawPairStore.decode("only-one-uri"))
        assertNull(PendingRawPairStore.decode("not-a-uri\ncontent://media/2"))
    }

    @Test
    fun rejectsEmptyOrDelimiterContainingUriValues() {
        assertNull(PendingRawPairStore.encode("", "content://media/2"))
        assertNull(PendingRawPairStore.encode("content://media/1", "content://media/2\nextra"))
        assertNull(PendingRawPairStore.encode("not-a-uri", "content://media/2"))
    }

    @Test
    fun acceptsValidDifferentUriSchemes() {
        val dng = "content://media/external/images/101"
        val jpeg = "file:///storage/emulated/0/FusionCam/photo.jpg"
        val encoded = PendingRawPairStore.encode(dng, jpeg)
        assertEquals(EncodedPendingRawPair(dng, jpeg), encoded?.let(PendingRawPairStore::decode))
    }

    @Test
    fun rejectsMissingSecondUriAndTrailingDelimiter() {
        assertNull(PendingRawPairStore.decode("content://media/1\n"))
        assertNull(PendingRawPairStore.decode("\ncontent://media/2"))
        assertNull(PendingRawPairStore.decode("content://media/1\nnot-a-uri"))
        assertNull(PendingRawPairStore.decode("content://media/1\ncontent://media/2\nextra"))
    }
}
