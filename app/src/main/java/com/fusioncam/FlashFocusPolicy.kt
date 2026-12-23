package com.fusioncam

/**
 * Policy for the short autofocus preflight used by regular rear-camera flash
 * photos. Pro mode and non-flash captures stay on the user's existing path.
 */
internal object FlashFocusPolicy {
    const val FOCUS_TIMEOUT_MS = 2_200L
    const val POST_FOCUS_SETTLE_MS = 200L
    private const val RECENT_TAP_FOCUS_MAX_AGE_MS = 5_000L

    fun shouldRunPreCaptureFocus(
        flashEnabled: Boolean,
        rearCamera: Boolean,
        photoMode: Boolean,
        proCameraActive: Boolean
    ): Boolean = flashEnabled && rearCamera && photoMode && !proCameraActive

    fun shouldUseRecentTapFocus(
        nowElapsedMs: Long,
        lastTapElapsedMs: Long
    ): Boolean = lastTapElapsedMs > 0L &&
        nowElapsedMs >= lastTapElapsedMs &&
        nowElapsedMs - lastTapElapsedMs <= RECENT_TAP_FOCUS_MAX_AGE_MS
}
