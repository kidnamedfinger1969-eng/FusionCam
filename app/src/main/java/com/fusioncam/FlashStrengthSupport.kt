package com.fusioncam

/**
 * Capability gate for Camera2's multi-level flash output control (API 35+).
 *
 * An advertised strength key alone is not enough: the active camera must
 * report a flash unit and support more than one output level for both SINGLE
 * and TORCH operation. This reports capability only; it does not apply a
 * flash strength to CameraX's automatic still-capture sequence.
 */
internal data class FlashStrengthSupport(
    val supported: Boolean,
    val description: String
) {
    companion object {
        private const val FIRST_SUPPORTED_API = 35

        fun evaluate(
            apiLevel: Int,
            flashUnitAvailable: Boolean,
            singleStrengthMaxLevel: Int?,
            torchStrengthMaxLevel: Int?,
            hasStrengthRequestKey: Boolean
        ): FlashStrengthSupport {
            val description = when {
                apiLevel < FIRST_SUPPORTED_API ->
                    "requires Android API 35 or newer"
                !flashUnitAvailable ->
                    "unavailable: no flash unit reported"
                singleStrengthMaxLevel == null || torchStrengthMaxLevel == null ->
                    "not advertised by this camera"
                singleStrengthMaxLevel <= 1 || torchStrengthMaxLevel <= 1 ->
                    "not supported: hardware reports no multi-level flash output"
                !hasStrengthRequestKey ->
                    "not supported: FLASH_STRENGTH_LEVEL request key missing"
                else ->
                    "advertised (runtime request validation still required)"
            }
            return FlashStrengthSupport(
                supported = description.startsWith("advertised"),
                description = description
            )
        }
    }
}
