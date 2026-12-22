package com.ashrockd.motosilencer

/**
 * Pure Kotlin gesture detector for a single hardware button.
 *
 * Fires [onLongPress] immediately once held for [longPressMs] so the user feels
 * haptic confirmation right under their thumb while still holding the key.
 */
class KeyGestureDetector(
    private val scheduler: TaskScheduler,
    private val onSinglePress: () -> Unit,
    private val onDoublePress: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onTrace: (String) -> Unit = {}
) {
    interface Cancellable {
        fun cancel()
    }

    interface TaskScheduler {
        fun postDelayed(delayMs: Long, task: () -> Unit): Cancellable
    }

    var longPressMs: Long = 450L
    var doublePressWindowMs: Long = 320L
    var doublePressEnabled: Boolean = false
    var singlePressEnabled: Boolean = false

    private var isDown = false
    private var downTimestampMs = 0L
    private var longPressFired = false
    private var waitingForSecondTap = false

    private var pendingLongPress: Cancellable? = null
    private var pendingSinglePress: Cancellable? = null

    fun onKeyDown(eventTimeMs: Long, repeatCount: Int) {
        if (repeatCount > 0) {
            onTrace("REPEAT ignored (count=$repeatCount, down=$isDown, holdFired=$longPressFired)")
            return
        }
        if (isDown) {
            onTrace("DOWN ignored (already down, possible duplicate)")
            return
        }

        isDown = true
        downTimestampMs = eventTimeMs
        longPressFired = false

        // Cancel any pending single-tap dispatch if this might be a double tap or hold
        pendingSinglePress?.cancel()
        pendingSinglePress = null

        val holdDelay = longPressMs.coerceIn(200L, 1500L)
        onTrace("DOWN at ${eventTimeMs}ms -> scheduled hold in ${holdDelay}ms (waiting2nd=$waitingForSecondTap)")

        pendingLongPress = scheduler.postDelayed(holdDelay) {
            if (isDown && !longPressFired) {
                longPressFired = true
                waitingForSecondTap = false
                onTrace("LONG_PRESS fired after ${holdDelay}ms")
                onLongPress()
            }
        }
    }

    fun onKeyUp(eventTimeMs: Long) {
        if (!isDown) {
            onTrace("UP ignored (not down)")
            return
        }

        val heldMs = (eventTimeMs - downTimestampMs).coerceAtLeast(0L)
        isDown = false
        pendingLongPress?.cancel()
        pendingLongPress = null

        if (longPressFired) {
            onTrace("UP after long press (held=${heldMs}ms)")
            longPressFired = false
            return
        }

        // Handle short press
        if (doublePressEnabled) {
            if (waitingForSecondTap) {
                waitingForSecondTap = false
                onTrace("DOUBLE_PRESS fired (held=${heldMs}ms)")
                onDoublePress()
            } else {
                waitingForSecondTap = true
                val window = doublePressWindowMs.coerceIn(180L, 600L)
                onTrace("UP short (held=${heldMs}ms) -> waiting ${window}ms for 2nd tap")
                pendingSinglePress = scheduler.postDelayed(window) {
                    if (waitingForSecondTap) {
                        waitingForSecondTap = false
                        if (singlePressEnabled) {
                            onTrace("SINGLE_PRESS fired after double-tap window")
                            onSinglePress()
                        } else {
                            onTrace("Single tap expired (no single-press action bound)")
                        }
                    }
                }
            }
        } else if (singlePressEnabled) {
            onTrace("SINGLE_PRESS fired immediately on UP (held=${heldMs}ms)")
            onSinglePress()
        } else {
            onTrace("UP short ignored (held=${heldMs}ms, hold threshold=${longPressMs}ms)")
        }
    }

    fun onCancel() {
        onTrace("CANCEL (wasDown=$isDown, holdFired=$longPressFired, waiting2nd=$waitingForSecondTap)")
        isDown = false
        longPressFired = false
        waitingForSecondTap = false
        pendingLongPress?.cancel()
        pendingLongPress = null
        pendingSinglePress?.cancel()
        pendingSinglePress = null
    }
}
