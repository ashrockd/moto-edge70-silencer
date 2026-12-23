package com.ashrockd.motosilencer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Optional exported broadcast receiver for zero-UI toggling via ADB/Tasker/Shortcuts.
 * Action: com.ashrockd.motosilencer.ACTION_TOGGLE_BROADCAST
 */
class SilencerBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        DebugLog.i("Broadcast", "SilencerBroadcastReceiver received action=${intent.action}")
        val prefs = AppPrefs(context)
        val action = if (prefs.longPressAction != KeyAction.NONE) {
            prefs.longPressAction
        } else {
            KeyAction.CYCLE
        }
        RingerController.executeAction(context, action, "BroadcastReceiver")
    }
}
