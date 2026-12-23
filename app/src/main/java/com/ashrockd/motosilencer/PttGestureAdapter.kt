package com.ashrockd.motosilencer

/**
 * Adapts Motorola Walkie-Talkie / Push-To-Talk system broadcasts
 * (`android.intent.action.PTT.down` and `android.intent.action.PTT.up`)
 * into [KeyGestureDetector] press/release events.
 *
 * On Android 17, Motorola's `MykeyGestureManager.doPressAction()` has a known
 * regression where pressing the button emits `PTT.down` AND an immediate ghost
 * `PTT.up` in the exact same millisecond (0ms delta), followed by the real
 * `PTT.up` when the user physically releases the button.
 *
 * When [isGhostUpFilterEnabled] is true, at most ONE `PTT.up` arriving within
 * [ghostUpWindowMs] of `PTT.down` is ignored per press so long-press holds
 * work reliably while short taps (even when queued/batched) still cancel cleanly.
 */
class PttGestureAdapter(
    private val detector: KeyGestureDetector,
    private val isGhostUpFilterEnabled: () -> Boolean,
    private val ghostUpWindowMs: Long = DEFAULT_GHOST_UP_WINDOW_MS,
    private val onTrace: (String) -> Unit = {}
) {
    private var activeDownAtMs: Long = -1L
    private var ghostUpSkippedForPress: Boolean = false

    fun onPttDown(recvTimeMs: Long) {
        if (activeDownAtMs >= 0L) {
            onTrace("PTT.down while previous press still active (${recvTimeMs - activeDownAtMs}ms old) -> resetting")
            detector.onCancel()
        }
        activeDownAtMs = recvTimeMs
        ghostUpSkippedForPress = false
        onTrace("PTT.down at ${recvTimeMs}ms -> onKeyDown")
        detector.onKeyDown(eventTimeMs = recvTimeMs, repeatCount = 0)
    }

    fun onPttUp(recvTimeMs: Long) {
        if (activeDownAtMs < 0L) {
            onTrace("PTT.up ignored (no active PTT.down)")
            return
        }
        val deltaMs = (recvTimeMs - activeDownAtMs).coerceAtLeast(0L)
        if (isGhostUpFilterEnabled() && !ghostUpSkippedForPress && deltaMs <= ghostUpWindowMs) {
            ghostUpSkippedForPress = true
            onTrace("PTT.up skipped as Android 17 instant-UP ghost (delta=${deltaMs}ms <= ${ghostUpWindowMs}ms)")
            return
        }
        activeDownAtMs = -1L
        ghostUpSkippedForPress = false
        onTrace("PTT.up at ${recvTimeMs}ms (delta=${deltaMs}ms) -> onKeyUp")
        detector.onKeyUp(eventTimeMs = recvTimeMs)
    }

    fun reset() {
        activeDownAtMs = -1L
        ghostUpSkippedForPress = false
        detector.onCancel()
    }

    companion object {
        const val DEFAULT_GHOST_UP_WINDOW_MS = 65L
    }
}
