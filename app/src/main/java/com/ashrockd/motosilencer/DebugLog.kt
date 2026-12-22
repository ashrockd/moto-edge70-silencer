package com.ashrockd.motosilencer

import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Offline persistent ring-buffer logger designed so users can easily copy or share
 * verbose diagnostic reports when debugging Motorola AI Key behavior on Android 16/17.
 */
object DebugLog {
    private const val TAG_PREFIX = "MotoSilencer"
    private const val MAX_LINES = 600
    private const val MAX_FILE_BYTES = 262_144L // 256 KB
    private const val LOG_FILE_NAME = "debug.log"

    private val lock = Any()
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var verboseEnabled: Boolean = true

    @Volatile
    private var onUpdateListener: (() -> Unit)? = null

    fun init(context: Context, verbose: Boolean) {
        val ctx = context.applicationContext
        appContext = ctx
        verboseEnabled = verbose
        val file = File(ctx.filesDir, LOG_FILE_NAME)
        logFile = file

        synchronized(lock) {
            if (lines.isEmpty() && file.exists()) {
                runCatching {
                    file.readLines().takeLast(MAX_LINES).forEach { lines.addLast(it) }
                }
            }
        }
    }

    fun setUpdateListener(listener: (() -> Unit)?) {
        onUpdateListener = listener
    }

    fun v(tag: String, message: String) {
        if (!verboseEnabled) return
        append("V", tag, message)
        Log.v("$TAG_PREFIX/$tag", message)
    }

    fun d(tag: String, message: String) {
        append("D", tag, message)
        Log.d("$TAG_PREFIX/$tag", message)
    }

    fun i(tag: String, message: String) {
        append("I", tag, message)
        Log.i("$TAG_PREFIX/$tag", message)
    }

    fun w(tag: String, message: String) {
        append("W", tag, message)
        Log.w("$TAG_PREFIX/$tag", message)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val full = if (throwable != null) {
            "$message\n${Log.getStackTraceString(throwable)}"
        } else {
            message
        }
        append("E", tag, full)
        Log.e("$TAG_PREFIX/$tag", message, throwable)
    }

    private fun append(level: String, tag: String, message: String) {
        val ts = synchronized(timeFormat) { timeFormat.format(Date()) }
        val entry = "$ts $level/$tag: $message"
        val file: File?
        synchronized(lock) {
            while (lines.size >= MAX_LINES) {
                lines.removeFirst()
            }
            lines.addLast(entry)
            file = logFile
        }
        if (file != null) {
            runCatching {
                if (file.exists() && file.length() > MAX_FILE_BYTES) {
                    val tail = synchronized(lock) { lines.joinToString("\n") + "\n" }
                    file.writeText(tail)
                } else {
                    file.appendText(entry + "\n")
                }
            }
        }
        onUpdateListener?.invoke()
    }

    fun getLines(): List<String> = synchronized(lock) { lines.toList() }

    fun getRecentText(maxLines: Int = 150): String = synchronized(lock) {
        if (lines.isEmpty()) "(no logs yet)" else lines.takeLast(maxLines).joinToString("\n")
    }

    fun clear() {
        synchronized(lock) {
            lines.clear()
            logFile?.let { runCatching { it.writeText("") } }
        }
        i("DebugLog", "Logs cleared by user")
    }

    /**
     * Builds a comprehensive, privacy-safe report (no screen text, no personal data)
     * ready to copy or share for troubleshooting.
     */
    fun buildFullReport(context: Context, prefs: AppPrefs): String {
        val sb = StringBuilder()
        val now = synchronized(timeFormat) { timeFormat.format(Date()) }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

        sb.appendLine("=== Moto AI Silencer Debug Report ===")
        sb.appendLine("Generated: $now")
        sb.appendLine("App: ${BuildConfig.APPLICATION_ID} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine()
        sb.appendLine("--- Device & OS ---")
        sb.appendLine("Manufacturer: ${Build.MANUFACTURER}")
        sb.appendLine("Brand: ${Build.BRAND}")
        sb.appendLine("Model: ${Build.MODEL}")
        sb.appendLine("Device: ${Build.DEVICE}")
        sb.appendLine("Product: ${Build.PRODUCT}")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("Security Patch: ${Build.VERSION.SECURITY_PATCH}")
        sb.appendLine("Build ID: ${Build.DISPLAY}")
        sb.appendLine("Fingerprint: ${Build.FINGERPRINT}")
        sb.appendLine()
        sb.appendLine("--- Permissions & Services ---")
        sb.appendLine("Accessibility Service Enabled (Settings): ${isAccessibilitySettingEnabled(context)}")
        sb.appendLine("Accessibility Service Connected (Live): ${AiKeyAccessibilityService.isRunning}")
        sb.appendLine("Accessibility Service Info: ${AiKeyAccessibilityService.serviceCapabilitiesSummary()}")
        sb.appendLine("Notification Policy Access: ${nm.isNotificationPolicyAccessGranted}")
        sb.appendLine("Battery Optimization Ignored: ${pm.isIgnoringBatteryOptimizations(context.packageName)}")
        sb.appendLine("Screen Interactive: ${pm.isInteractive}")
        sb.appendLine("Vibrator Present: ${vibrator?.hasVibrator() ?: false}")
        sb.appendLine("Vibrator Amplitude Control: ${vibrator?.hasAmplitudeControl() ?: false}")
        sb.appendLine()
        sb.appendLine("--- Audio & DND State ---")
        sb.appendLine("Ringer Mode: ${ringerModeName(am.ringerMode)} (${am.ringerMode})")
        sb.appendLine("Interruption Filter: ${filterName(nm.currentInterruptionFilter)} (${nm.currentInterruptionFilter})")
        sb.appendLine("Ring Vol: ${am.getStreamVolume(AudioManager.STREAM_RING)}/${am.getStreamMaxVolume(AudioManager.STREAM_RING)}")
        sb.appendLine("Notif Vol: ${am.getStreamVolume(AudioManager.STREAM_NOTIFICATION)}/${am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION)}")
        sb.appendLine("Alarm Vol: ${am.getStreamVolume(AudioManager.STREAM_ALARM)}/${am.getStreamMaxVolume(AudioManager.STREAM_ALARM)}")
        sb.appendLine()
        sb.appendLine("--- Motorola AI Key Package ---")
        sb.appendLine(describeMotoMyKey(context))
        sb.appendLine()
        sb.appendLine("--- Input Devices (Keyboard/Key Sources) ---")
        sb.appendLine(describeInputDevices())
        sb.appendLine()
        sb.appendLine("--- App Config ---")
        sb.appendLine("Bound Key: keyCode=${prefs.boundKeyCode} scanCode=${prefs.boundScanCode} name='${prefs.boundKeyName}' device='${prefs.boundDeviceName}'")
        sb.appendLine("Long Press Action: ${prefs.longPressAction.prefValue} (${prefs.longPressMs}ms)")
        sb.appendLine("Double Press Action: ${prefs.doublePressAction.prefValue} (${prefs.doublePressWindowMs}ms)")
        sb.appendLine("Single Press Action: ${prefs.singlePressAction.prefValue}")
        sb.appendLine("Include DND in Cycle: ${prefs.includeDndInCycle}")
        sb.appendLine("Sync DND with Silent: ${prefs.syncDndWithSilent}")
        sb.appendLine("Haptics Enabled: ${prefs.hapticsEnabled}")
        sb.appendLine("Toast Enabled: ${prefs.toastEnabled}")
        sb.appendLine("Allow Screen Off: ${prefs.allowScreenOff}")
        sb.appendLine("Verbose Logging: ${prefs.verboseLogging}")
        sb.appendLine("Log ALL Hardware Keys: ${prefs.logAllHardwareKeys}")
        sb.appendLine("Launcher Alias Enabled: ${RedKeyHelper.isLauncherAliasEnabled(context)}")
        sb.appendLine()
        sb.appendLine("--- Event Log (${getLines().size} lines) ---")
        sb.appendLine(getRecentText(MAX_LINES))
        return sb.toString()
    }

    fun isAccessibilitySettingEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = "${context.packageName}/${AiKeyAccessibilityService::class.java.name}"
        return enabled.split(':').any {
            it.equals(expected, ignoreCase = true) ||
                it.equals("${context.packageName}/.AiKeyAccessibilityService", ignoreCase = true)
        }
    }

    private fun describeInputDevices(): String {
        return runCatching {
            val ids = InputDevice.getDeviceIds()
            val lines = ids.toList().mapNotNull { id ->
                val dev = InputDevice.getDevice(id) ?: return@mapNotNull null
                val hasKeys = (dev.sources and InputDevice.SOURCE_KEYBOARD) != 0 ||
                    (dev.sources and InputDevice.SOURCE_DPAD) != 0
                if (!hasKeys) return@mapNotNull null
                "id=$id name='${dev.name}' vid=0x${dev.vendorId.toString(16)} pid=0x${dev.productId.toString(16)} " +
                    "ext=${dev.isExternal} sources=0x${dev.sources.toString(16)} kbdType=${dev.keyboardType}"
            }
            if (lines.isEmpty()) "(no keyboard/button input devices found)" else lines.joinToString("\n")
        }.getOrElse { "InputDevice probe failed: ${it.message}" }
    }

    private fun describeMotoMyKey(context: Context): String {
        val pm = context.packageManager
        val pkg = "com.motorola.mykey"
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0)
            }
            val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            val intent = RedKeyHelper.redKeyIntent()
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(intent, 0)
            }
            val exported = resolved?.activityInfo?.exported
            "Installed: $pkg v${info.versionName} ($verCode) | RedKeyActivity resolved=${resolved != null}, exported=$exported"
        } catch (e: PackageManager.NameNotFoundException) {
            "Not installed or hidden by package visibility: $pkg"
        } catch (e: Throwable) {
            "Probe failed: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    fun ringerModeName(mode: Int): String = when (mode) {
        AudioManager.RINGER_MODE_NORMAL -> "RING"
        AudioManager.RINGER_MODE_VIBRATE -> "VIBRATE"
        AudioManager.RINGER_MODE_SILENT -> "SILENT"
        else -> "UNKNOWN($mode)"
    }

    fun filterName(filter: Int): String = when (filter) {
        NotificationManager.INTERRUPTION_FILTER_ALL -> "ALL"
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "PRIORITY"
        NotificationManager.INTERRUPTION_FILTER_NONE -> "NONE"
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "ALARMS"
        else -> "UNKNOWN($filter)"
    }
}
