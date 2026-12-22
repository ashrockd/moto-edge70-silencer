package com.ashrockd.motosilencer

/**
 * Represents the user's alert slider ringer state.
 */
enum class AlertMode(val label: String) {
    RING("Ring"),
    VIBRATE("Vibrate"),
    SILENT("Silent"),
    DND("Do Not Disturb")
}

/**
 * Configurable action bound to a hardware key gesture.
 */
enum class KeyAction(val prefValue: String, val label: String) {
    NONE("none", "Do nothing"),
    CYCLE("cycle", "Cycle Ring → Vibrate → Silent"),
    TOGGLE_RING_SILENT("toggle_ring_silent", "Toggle Ring ↔ Silent"),
    TOGGLE_RING_VIBRATE("toggle_ring_vibrate", "Toggle Ring ↔ Vibrate"),
    TOGGLE_DND("toggle_dnd", "Toggle Do Not Disturb");

    companion object {
        fun fromPref(value: String?): KeyAction =
            entries.firstOrNull { it.prefValue == value } ?: NONE
    }
}

/**
 * Pure Kotlin state-transition logic for OnePlus-style alert slider cycling.
 */
object CycleLogic {

    /**
     * Computes the next [AlertMode] when cycling from [current].
     *
     * Default (OnePlus 3-way): RING -> VIBRATE -> SILENT -> RING.
     * With [includeDnd] = true: RING -> VIBRATE -> SILENT -> DND -> RING.
     */
    fun nextCycleMode(current: AlertMode, includeDnd: Boolean): AlertMode {
        return when (current) {
            AlertMode.RING -> AlertMode.VIBRATE
            AlertMode.VIBRATE -> AlertMode.SILENT
            AlertMode.SILENT -> if (includeDnd) AlertMode.DND else AlertMode.RING
            AlertMode.DND -> AlertMode.RING
        }
    }

    /**
     * Computes the target [AlertMode] for a configured [action] given the [current] mode.
     * Returns null when [action] is [KeyAction.NONE].
     */
    fun resolveTargetMode(
        action: KeyAction,
        current: AlertMode,
        includeDndInCycle: Boolean,
        previousNonDndMode: AlertMode = AlertMode.RING
    ): AlertMode? {
        return when (action) {
            KeyAction.NONE -> null
            KeyAction.CYCLE -> nextCycleMode(current, includeDndInCycle)
            KeyAction.TOGGLE_RING_SILENT ->
                if (current == AlertMode.SILENT || current == AlertMode.DND) AlertMode.RING else AlertMode.SILENT
            KeyAction.TOGGLE_RING_VIBRATE ->
                if (current == AlertMode.VIBRATE) AlertMode.RING else AlertMode.VIBRATE
            KeyAction.TOGGLE_DND ->
                if (current == AlertMode.DND) {
                    if (previousNonDndMode == AlertMode.DND) AlertMode.RING else previousNonDndMode
                } else {
                    AlertMode.DND
                }
        }
    }
}
