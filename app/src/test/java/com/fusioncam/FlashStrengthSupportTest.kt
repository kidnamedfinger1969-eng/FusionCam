package com.fusioncam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashStrengthSupportTest {
    private fun evaluate(
        apiLevel: Int = 37,
        flashUnitAvailable: Boolean = true,
        singleMax: Int? = 5,
        torchMax: Int? = 5,
        hasRequestKey: Boolean = true
    ) = FlashStrengthSupport.evaluate(
        apiLevel = apiLevel,
        flashUnitAvailable = flashUnitAvailable,
        singleStrengthMaxLevel = singleMax,
        torchStrengthMaxLevel = torchMax,
        hasStrengthRequestKey = hasRequestKey
    )

    @Test
    fun requiresApi35OrNewer() {
        val support = evaluate(apiLevel = 34)
        assertFalse(support.supported)
        assertEquals("requires Android API 35 or newer", support.description)
    }

    @Test
    fun requiresAnAdvertisedFlashUnit() {
        val support = evaluate(flashUnitAvailable = false)
        assertFalse(support.supported)
        assertEquals("unavailable: no flash unit reported", support.description)
    }

    @Test
    fun requiresBothSingleAndTorchLevelRanges() {
        assertFalse(evaluate(singleMax = null).supported)
        assertFalse(evaluate(torchMax = null).supported)
        assertEquals(
            "not advertised by this camera",
            evaluate(singleMax = null).description
        )
    }

    @Test
    fun aSingleLevelDoesNotCountAsManualStrengthControl() {
        assertFalse(evaluate(singleMax = 1).supported)
        assertFalse(evaluate(torchMax = 1).supported)
        assertEquals(
            "not supported: hardware reports no multi-level flash output",
            evaluate(torchMax = 1).description
        )
    }

    @Test
    fun requiresTheStrengthRequestKey() {
        val support = evaluate(hasRequestKey = false)
        assertFalse(support.supported)
        assertEquals(
            "not supported: FLASH_STRENGTH_LEVEL request key missing",
            support.description
        )
    }

    @Test
    fun reportsSupportOnlyWhenAllHardwareRequirementsAreAdvertised() {
        val support = evaluate()
        assertTrue(support.supported)
        assertEquals(
            "advertised (runtime request validation still required)",
            support.description
        )
    }
}
