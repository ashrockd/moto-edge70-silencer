package com.ashrockd.motosilencer

import android.app.Activity
import android.os.Build
import android.os.Bundle

/**
 * Transparent, zero-UI activity used by Motorola's Android 17 native
 * "Launch App" / RedKeyActivity / tap_app_quick_* / app shortcuts.
 * Immediately cycles the ringer mode, plays haptic feedback, and finishes.
 */
class ToggleTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        }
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        finish()
    }
}
