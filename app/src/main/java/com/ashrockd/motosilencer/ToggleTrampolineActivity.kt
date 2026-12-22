package com.ashrockd.motosilencer

import android.app.Activity
import android.os.Bundle

/**
 * Transparent, zero-UI activity used by the optional Motorola RedKeyActivity helper
 * and app shortcuts. Immediately cycles the ringer mode, plays haptic feedback, and finishes.
 */
class ToggleTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = AppPrefs(this)
        val action = if (prefs.longPressAction != KeyAction.NONE) {
            prefs.longPressAction
        } else {
            KeyAction.CYCLE
        }

        DebugLog.i(
            "Trampoline",
            "Invoked action=${intent?.action} callingPkg=$callingPackage referrer=$referrer -> running ${action.prefValue}"
        )

        RingerController.executeAction(this, action, "RedKeyTrampoline")
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        finish()
    }
}
