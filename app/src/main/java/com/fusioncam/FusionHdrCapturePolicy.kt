package com.fusioncam

/** Eligibility rules for FusionCam's automatic multi-exposure photo bracket. */
internal object FusionHdrCapturePolicy {
    /** Custom HDR changes exposure automatically and therefore must never run in Pro mode. */
    fun canStart(proCameraActive: Boolean, flashEnabled: Boolean): Boolean =
        !proCameraActive && !flashEnabled
}
