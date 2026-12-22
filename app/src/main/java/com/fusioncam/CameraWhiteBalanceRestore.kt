package com.fusioncam

/** Pure capability gate for restoring a saved Camera2 white-balance preset. */
internal object CameraWhiteBalanceRestore {
    fun supportedModeOrNull(
        preferredMode: Int,
        availableModes: Set<Int>,
        hasAwbModeRequestKey: Boolean
    ): Int? = if (hasAwbModeRequestKey && preferredMode in availableModes) preferredMode else null
}
