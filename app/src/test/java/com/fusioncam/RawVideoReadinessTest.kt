package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Test

class RawVideoReadinessTest {
    @Test
    fun missingRawCapabilityIsNotTreatedAsRawVideoSupport() {
        assertEquals(
            RawVideoReadiness.NO_RAW_SENSOR_SOURCE,
            RawVideoReadinessAssessment.assess(
                rawCapabilityAdvertised = false,
                rawOutputSizeCount = 4,
                maximumRawStreams = 1
            )
        )
    }

    @Test
    fun missingRawOutputSizesAreNotTreatedAsRawVideoSupport() {
        assertEquals(
            RawVideoReadiness.NO_RAW_SENSOR_SOURCE,
            RawVideoReadinessAssessment.assess(
                rawCapabilityAdvertised = true,
                rawOutputSizeCount = 0,
                maximumRawStreams = 1
            )
        )
    }

    @Test
    fun zeroRawStreamSlotsRejectsARecordingCandidate() {
        assertEquals(
            RawVideoReadiness.NO_RAW_STREAM_SLOT,
            RawVideoReadinessAssessment.assess(
                rawCapabilityAdvertised = true,
                rawOutputSizeCount = 2,
                maximumRawStreams = 0
            )
        )
    }

    @Test
    fun missingOrInvalidStreamMetadataRemainsUnknown() {
        assertEquals(
            RawVideoReadiness.METADATA_INCOMPLETE,
            RawVideoReadinessAssessment.assess(true, 1, null)
        )
        assertEquals(
            RawVideoReadiness.METADATA_INCOMPLETE,
            RawVideoReadinessAssessment.assess(true, 1, -1)
        )
    }

    @Test
    fun advertisedRawStreamIsOnlyACandidateUntilARealSessionIsTested() {
        assertEquals(
            RawVideoReadiness.SESSION_TEST_REQUIRED,
            RawVideoReadinessAssessment.assess(
                rawCapabilityAdvertised = true,
                rawOutputSizeCount = 3,
                maximumRawStreams = 1
            )
        )
    }
}
