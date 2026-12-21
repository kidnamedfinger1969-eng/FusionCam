package com.fusioncam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageDestinationCopyTest {
    @Test
    fun rejectsEmptyTransferEvenWhenProviderCannotReportSourceLength() {
        assertFalse(isVerifiedCaptureCopy(0L, -1L, 0L))
    }

    @Test
    fun acceptsNonEmptyTransferWhenProviderCannotReportLengths() {
        assertTrue(isVerifiedCaptureCopy(128L, -1L, 0L))
    }

    @Test
    fun rejectsTransferShorterThanKnownSource() {
        assertFalse(isVerifiedCaptureCopy(127L, 128L, 0L))
    }

    @Test
    fun rejectsDestinationLengthMismatch() {
        assertFalse(isVerifiedCaptureCopy(128L, 128L, 127L))
    }

    @Test
    fun acceptsMatchingSourceAndDestinationLengths() {
        assertTrue(isVerifiedCaptureCopy(128L, 128L, 128L))
    }

    @Test
    fun acceptsMatchingCopyWhenProviderOmitsDestinationLength() {
        assertTrue(isVerifiedCaptureCopy(128L, 128L, 0L))
    }
}
