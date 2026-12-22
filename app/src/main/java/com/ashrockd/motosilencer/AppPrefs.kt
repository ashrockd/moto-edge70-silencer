package com.ashrockd.motosilencer

import android.content.Context
import android.content.SharedPreferences

class AppPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var boundKeyCode: Int
        get() = prefs.getInt(KEY_BOUND_CODE, UNSET)
        set(value) = prefs.edit().putInt(KEY_BOUND_CODE, value).apply()

    var boundScanCode: Int
        get() = prefs.getInt(KEY_BOUND_SCAN_CODE, UNSET)
        set(value) = prefs.edit().putInt(KEY_BOUND_SCAN_CODE, value).apply()

    var boundKeyName: String
        get() = prefs.getString(KEY_BOUND_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_BOUND_NAME, value).apply()

    var boundDeviceName: String
        get() = prefs.getString(KEY_BOUND_DEVICE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_BOUND_DEVICE, value).apply()

    val hasBoundKey: Boolean
        get() = boundKeyCode > 0 || boundScanCode > 0

    var longPressAction: KeyAction
        get() = KeyAction.fromPref(prefs.getString(KEY_LONG_ACTION, KeyAction.CYCLE.prefValue))
        set(value) = prefs.edit().putString(KEY_LONG_ACTION, value.prefValue).apply()

    var doublePressAction: KeyAction
        get() = KeyAction.fromPref(prefs.getString(KEY_DOUBLE_ACTION, KeyAction.NONE.prefValue))
        set(value) = prefs.edit().putString(KEY_DOUBLE_ACTION, value.prefValue).apply()

    var singlePressAction: KeyAction
        get() = KeyAction.fromPref(prefs.getString(KEY_SINGLE_ACTION, KeyAction.NONE.prefValue))
        set(value) = prefs.edit().putString(KEY_SINGLE_ACTION, value.prefValue).apply()

    var longPressMs: Int
        get() = prefs.getInt(KEY_LONG_MS, 450)
        set(value) = prefs.edit().putInt(KEY_LONG_MS, value.coerceIn(250, 1000)).apply()

    var doublePressWindowMs: Int
        get() = prefs.getInt(KEY_DOUBLE_MS, 320)
        set(value) = prefs.edit().putInt(KEY_DOUBLE_MS, value.coerceIn(200, 600)).apply()

    var includeDndInCycle: Boolean
        get() = prefs.getBoolean(KEY_INCLUDE_DND, false)
        set(value) = prefs.edit().putBoolean(KEY_INCLUDE_DND, value).apply()

    var syncDndWithSilent: Boolean
        get() = prefs.getBoolean(KEY_SYNC_DND_SILENT, false)
        set(value) = prefs.edit().putBoolean(KEY_SYNC_DND_SILENT, value).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS, true)
        set(value) = prefs.edit().putBoolean(KEY_HAPTICS, value).apply()

    var toastEnabled: Boolean
        get() = prefs.getBoolean(KEY_TOAST, false)
        set(value) = prefs.edit().putBoolean(KEY_TOAST, value).apply()

    var allowScreenOff: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_SCREEN_OFF, true)
        set(value) = prefs.edit().putBoolean(KEY_ALLOW_SCREEN_OFF, value).apply()

    // Default ON so first-time Moto Edge 70 / Android 17 users immediately get rich logs
    var verboseLogging: Boolean
        get() = prefs.getBoolean(KEY_VERBOSE_LOG, true)
        set(value) {
            prefs.edit().putBoolean(KEY_VERBOSE_LOG, value).apply()
            DebugLog.verboseEnabled = value
        }

    var logAllHardwareKeys: Boolean
        get() = prefs.getBoolean(KEY_LOG_ALL_KEYS, true)
        set(value) = prefs.edit().putBoolean(KEY_LOG_ALL_KEYS, value).apply()

    var lastNonDndMode: AlertMode
        get() {
            val raw = prefs.getString(KEY_LAST_NON_DND, AlertMode.RING.name)
            return runCatching { AlertMode.valueOf(raw ?: "RING") }.getOrDefault(AlertMode.RING)
        }
        set(value) {
            if (value != AlertMode.DND) {
                prefs.edit().putString(KEY_LAST_NON_DND, value.name).apply()
            }
        }

    fun saveBoundKey(keyCode: Int, scanCode: Int, keyName: String, deviceName: String) {
        prefs.edit()
            .putInt(KEY_BOUND_CODE, keyCode)
            .putInt(KEY_BOUND_SCAN_CODE, scanCode)
            .putString(KEY_BOUND_NAME, keyName)
            .putString(KEY_BOUND_DEVICE, deviceName)
            .apply()
        DebugLog.i(
            "Config",
            "Saved AI Key binding: keyCode=$keyCode ($keyName), scanCode=$scanCode, device='$deviceName'"
        )
    }

    fun clearBoundKey() {
        prefs.edit()
            .remove(KEY_BOUND_CODE)
            .remove(KEY_BOUND_SCAN_CODE)
            .remove(KEY_BOUND_NAME)
            .remove(KEY_BOUND_DEVICE)
            .apply()
        DebugLog.i("Config", "Cleared AI Key binding")
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        const val UNSET = -1
        private const val PREFS_NAME = "moto_silencer_prefs"
        private const val KEY_BOUND_CODE = "bound_key_code"
        private const val KEY_BOUND_SCAN_CODE = "bound_scan_code"
        private const val KEY_BOUND_NAME = "bound_key_name"
        private const val KEY_BOUND_DEVICE = "bound_device_name"
        private const val KEY_LONG_ACTION = "long_press_action"
        private const val KEY_DOUBLE_ACTION = "double_press_action"
        private const val KEY_SINGLE_ACTION = "single_press_action"
        private const val KEY_LONG_MS = "long_press_ms"
        private const val KEY_DOUBLE_MS = "double_press_ms"
        private const val KEY_INCLUDE_DND = "include_dnd_in_cycle"
        private const val KEY_SYNC_DND_SILENT = "sync_dnd_with_silent"
        private const val KEY_HAPTICS = "haptics_enabled"
        private const val KEY_TOAST = "toast_enabled"
        private const val KEY_ALLOW_SCREEN_OFF = "allow_screen_off"
        private const val KEY_VERBOSE_LOG = "verbose_logging"
        private const val KEY_LOG_ALL_KEYS = "log_all_hardware_keys"
        private const val KEY_LAST_NON_DND = "last_non_dnd_mode"
    }
}
