package com.ashrockd.motosilencer

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

enum class TriggerSource(val prefValue: String, val label: String) {
    UNSET("unset", "Not bound"),
    PTT("ptt", "Motorola Walkie-Talkie (PTT Broadcast)"),
    KEY_EVENT("key_event", "Hardware KeyEvent (Accessibility)");

    companion object {
        fun fromPref(value: String?): TriggerSource =
            entries.firstOrNull { it.prefValue == value } ?: UNSET
    }
}

enum class PttQuirkMode(val prefValue: String, val label: String) {
    AUTO("auto", "Auto (detect Android 17 double PTT.up)"),
    ALWAYS_ON("on", "Always On (ignore instant PTT.up)"),
    OFF("off", "Off (every PTT.up ends press)");

    companion object {
        fun fromPref(value: String?): PttQuirkMode =
            entries.firstOrNull { it.prefValue == value } ?: AUTO
    }
}

class AppPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var triggerSource: TriggerSource
        get() {
            val raw = prefs.getString(KEY_TRIGGER_SOURCE, null)
            if (raw != null) return TriggerSource.fromPref(raw)
            // Backwards compatibility with v1.0.x key binding
            return if (boundKeyCode > 0 || boundScanCode > 0) TriggerSource.KEY_EVENT else TriggerSource.UNSET
        }
        set(value) = prefs.edit().putString(KEY_TRIGGER_SOURCE, value.prefValue).apply()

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
        get() = triggerSource == TriggerSource.PTT ||
            (triggerSource == TriggerSource.KEY_EVENT && (boundKeyCode > 0 || boundScanCode > 0))

    val hasBoundRawKeyEvent: Boolean
        get() = boundKeyCode > 0 || boundScanCode > 0

    var pttQuirkMode: PttQuirkMode
        get() = PttQuirkMode.fromPref(prefs.getString(KEY_PTT_QUIRK_MODE, PttQuirkMode.AUTO.prefValue))
        set(value) = prefs.edit().putString(KEY_PTT_QUIRK_MODE, value.prefValue).apply()

    /**
     * -1 = not calibrated yet, 0 = calibrated clean (no ghost UP), 1 = calibrated Android 17 ghost UP detected
     */
    var pttGhostUpCalibrated: Int
        get() = prefs.getInt(KEY_PTT_GHOST_CALIBRATED, -1)
        set(value) = prefs.edit().putInt(KEY_PTT_GHOST_CALIBRATED, value).apply()

    fun shouldFilterPttGhostUp(): Boolean {
        return when (pttQuirkMode) {
            PttQuirkMode.ALWAYS_ON -> true
            PttQuirkMode.OFF -> false
            PttQuirkMode.AUTO -> when (pttGhostUpCalibrated) {
                1 -> true
                0 -> false
                else -> isAndroid17OrNewer()
            }
        }
    }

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
        get() = prefs.getInt(KEY_LONG_MS, 350)
        set(value) = prefs.edit().putInt(KEY_LONG_MS, value.coerceIn(150, 1000)).apply()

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
            .putString(KEY_TRIGGER_SOURCE, TriggerSource.KEY_EVENT.prefValue)
            .putInt(KEY_BOUND_CODE, keyCode)
            .putInt(KEY_BOUND_SCAN_CODE, scanCode)
            .putString(KEY_BOUND_NAME, keyName)
            .putString(KEY_BOUND_DEVICE, deviceName)
            .apply()
        DebugLog.i(
            "Config",
            "Saved AI Key KeyEvent binding: keyCode=$keyCode ($keyName), scanCode=$scanCode, device='$deviceName'"
        )
    }

    fun saveBoundPtt(ghostUpDetected: Boolean?) {
        val editor = prefs.edit()
            .putString(KEY_TRIGGER_SOURCE, TriggerSource.PTT.prefValue)
        if (ghostUpDetected != null) {
            editor.putInt(KEY_PTT_GHOST_CALIBRATED, if (ghostUpDetected) 1 else 0)
        }
        editor.apply()
        DebugLog.i(
            "Config",
            "Saved AI Key PTT binding: source=PTT, ghostUpCalibrated=${ghostUpDetected ?: "unchanged"}, " +
                "filterActive=${shouldFilterPttGhostUp()}"
        )
    }

    fun clearBoundKey() {
        prefs.edit()
            .remove(KEY_TRIGGER_SOURCE)
            .remove(KEY_BOUND_CODE)
            .remove(KEY_BOUND_SCAN_CODE)
            .remove(KEY_BOUND_NAME)
            .remove(KEY_BOUND_DEVICE)
            .remove(KEY_PTT_GHOST_CALIBRATED)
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
        private const val KEY_TRIGGER_SOURCE = "trigger_source"
        private const val KEY_BOUND_CODE = "bound_key_code"
        private const val KEY_BOUND_SCAN_CODE = "bound_scan_code"
        private const val KEY_BOUND_NAME = "bound_key_name"
        private const val KEY_BOUND_DEVICE = "bound_device_name"
        private const val KEY_PTT_QUIRK_MODE = "ptt_quirk_mode"
        private const val KEY_PTT_GHOST_CALIBRATED = "ptt_ghost_calibrated"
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

        fun isAndroid17OrNewer(): Boolean =
            Build.VERSION.SDK_INT >= 37 || Build.VERSION.RELEASE.startsWith("17")
    }
}
