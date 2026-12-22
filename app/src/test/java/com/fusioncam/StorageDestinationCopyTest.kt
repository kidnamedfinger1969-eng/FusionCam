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

    @Test
    fun acceptsMatchingCopyWhenProviderReportsNegativeUnknownLength() {
        assertTrue(isVerifiedCaptureCopy(128L, 128L, -1L))
    }
}


class StorageDestinationPairPreflightTest {
    @Test
    fun rejectsKnownEmptyRawOrJpegSource() {
        assertFalse(isAvailableCaptureSource(0L, 65))
    }

    @Test
    fun acceptsReadableSourceWithKnownLength() {
        assertTrue(isAvailableCaptureSource(4096L, 65))
    }

    @Test
    fun acceptsUnknownProviderLengthForStreamVerification() {
        assertTrue(isAvailableCaptureSource(-1L, 65))
    }

    @Test
    fun rejectsEmptyStreamWhenProviderLengthIsUnknown() {
        assertFalse(isAvailableCaptureSource(-1L, -1))
    }

    @Test
    fun rejectsEmptyStreamEvenWhenProviderReportsPositiveLength() {
        assertFalse(isAvailableCaptureSource(4096L, -1))
    }
}
