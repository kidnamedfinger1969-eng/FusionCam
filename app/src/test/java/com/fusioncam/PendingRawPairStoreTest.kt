package com.fusioncam

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingRawPairStoreTest {
    @Test
    fun roundTripsMatchedMediaUris() {
        val dng = Uri.parse("content://media/external/images/media/101")
        val jpeg = Uri.parse("content://media/external/images/media/102")
        val decoded = PendingRawPairStore.decode(PendingRawPairStore.encode(dng, jpeg)!!)
        assertEquals(PendingRawPair(dng, jpeg), decoded)
    }

    @Test
    fun rejectsMalformedEntries() {
        assertNull(PendingRawPairStore.decode(""))
        assertNull(PendingRawPairStore.decode("only-one-uri"))
        assertNull(PendingRawPairStore.decode("not-a-uri\ncontent://media/2"))
    }

    @Test
    fun rejectsEmptyOrDelimiterContainingUriValues() {
        assertNull(PendingRawPairStore.encode(Uri.EMPTY, Uri.parse("content://media/2")))
        assertNull(PendingRawPairStore.encode(Uri.parse("content://media/1"), Uri.parse("content://media/2\nextra")))
    }
}
