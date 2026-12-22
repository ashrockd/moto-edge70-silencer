package com.ashrockd.motosilencer

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.widget.Toast

/**
 * Applies Ring / Vibrate / Silent / DND changes and plays distinct tactile haptics
 * that remain audible/felt even when transitioning into or out of Silent/DND modes.
 */
object RingerController {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getCurrentMode(context: Context): AlertMode {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val filter = nm.currentInterruptionFilter
        if (filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY ||
            filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
            filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
        ) {
            return AlertMode.DND
        }
        return when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> AlertMode.SILENT
            AudioManager.RINGER_MODE_VIBRATE -> AlertMode.VIBRATE
            else -> AlertMode.RING
        }
    }

    fun hasNotificationPolicyAccess(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.isNotificationPolicyAccessGranted
    }

    fun executeAction(context: Context, action: KeyAction, source: String): AlertMode? {
        val prefs = AppPrefs(context)
        val current = getCurrentMode(context)
        val target = CycleLogic.resolveTargetMode(
            action = action,
            current = current,
            includeDndInCycle = prefs.includeDndInCycle,
            previousNonDndMode = prefs.lastNonDndMode
        ) ?: run {
            DebugLog.v("Ringer", "executeAction($source): action=NONE, current=$current -> skipped")
            return null
        }

        if (current != AlertMode.DND) {
            prefs.lastNonDndMode = current
        }

        DebugLog.i(
            "Ringer",
            "executeAction($source): action=${action.prefValue} current=$current -> target=$target " +
                "(includeDnd=${prefs.includeDndInCycle}, syncDnd=${prefs.syncDndWithSilent})"
        )
        return if (applyMode(context, target, prefs, source)) target else null
    }

    fun applyMode(
        context: Context,
        target: AlertMode,
        prefs: AppPrefs = AppPrefs(context),
        source: String = "manual"
    ): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val beforeRinger = am.ringerMode
        val beforeFilter = nm.currentInterruptionFilter
        val beforeRingVol = am.getStreamVolume(AudioManager.STREAM_RING)
        val policyGranted = nm.isNotificationPolicyAccessGranted

        DebugLog.v(
            "Ringer",
            "applyMode($source) BEFORE: target=$target, ringer=${DebugLog.ringerModeName(beforeRinger)}($beforeRinger), " +
                "filter=${DebugLog.filterName(beforeFilter)}($beforeFilter), ringVol=$beforeRingVol, policyGranted=$policyGranted"
        )

        val needsPolicy = target == AlertMode.SILENT ||
            target == AlertMode.DND ||
            beforeRinger == AudioManager.RINGER_MODE_SILENT ||
            beforeFilter != NotificationManager.INTERRUPTION_FILTER_ALL

        if (needsPolicy && !policyGranted) {
            DebugLog.w("Ringer", "Missing Notification Policy Access! Cannot change to $target")
            if (prefs.hapticsEnabled) {
                playErrorHaptic(context)
            }
            showToast(context, "Grant Notification Policy Access in Moto AI Silencer")
            return false
        }

        return try {
            when (target) {
                AlertMode.RING -> {
                    if (beforeFilter != NotificationManager.INTERRUPTION_FILTER_ALL && policyGranted) {
                        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                        DebugLog.v("Ringer", "Set interruptionFilter -> ALL")
                    }
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    // Ensure ring volume isn't left at 0 when switching back to Ring
                    if (am.getStreamVolume(AudioManager.STREAM_RING) == 0) {
                        val fallbackVol = (am.getStreamMaxVolume(AudioManager.STREAM_RING) * 0.5).toInt().coerceAtLeast(1)
                        am.setStreamVolume(AudioManager.STREAM_RING, fallbackVol, 0)
                        DebugLog.v("Ringer", "Ring vol was 0; bumped to $fallbackVol")
                    }
                }

                AlertMode.VIBRATE -> {
                    if (beforeFilter != NotificationManager.INTERRUPTION_FILTER_ALL && policyGranted) {
                        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                        DebugLog.v("Ringer", "Set interruptionFilter -> ALL")
                    }
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                }

                AlertMode.SILENT -> {
                    if (prefs.syncDndWithSilent) {
                        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
                        DebugLog.v("Ringer", "syncDndWithSilent -> set interruptionFilter ALARMS")
                    } else if (beforeFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                        DebugLog.v("Ringer", "Cleared previous DND filter -> ALL before SILENT")
                    }
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT
                }

                AlertMode.DND -> {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    DebugLog.v("Ringer", "Set interruptionFilter -> PRIORITY (DND)")
                }
            }

            val afterRinger = am.ringerMode
            val afterFilter = nm.currentInterruptionFilter
            val afterRingVol = am.getStreamVolume(AudioManager.STREAM_RING)
            DebugLog.i(
                "Ringer",
                "applyMode($source) AFTER: ringer=${DebugLog.ringerModeName(afterRinger)}($afterRinger), " +
                    "filter=${DebugLog.filterName(afterFilter)}($afterFilter), ringVol=$afterRingVol"
            )

            if (prefs.hapticsEnabled) {
                playModeHaptic(context, target)
            }
            if (prefs.toastEnabled) {
                showToast(context, target.label)
            }

            SilencerTileService.requestRefresh(context)
            true
        } catch (e: SecurityException) {
            DebugLog.e("Ringer", "SecurityException applying $target", e)
            if (prefs.hapticsEnabled) {
                playErrorHaptic(context)
            }
            showToast(context, "Permission denied switching to ${target.label}")
            false
        } catch (e: Throwable) {
            DebugLog.e("Ringer", "Unexpected error applying $target", e)
            false
        }
    }

    /**
     * Distinct OnePlus-inspired tactile signatures per mode.
     * Uses USAGE_HARDWARE_FEEDBACK (API 33+) / USAGE_ACCESSIBILITY (API 29-32) so
     * haptics are NEVER suppressed by Silent or Do Not Disturb mode.
     */
    fun playModeHaptic(context: Context, mode: AlertMode) {
        val vibrator = getVibrator(context)
        if (vibrator == null || !vibrator.hasVibrator()) {
            DebugLog.w("Haptic", "No vibrator available on device")
            return
        }

        val hasAmp = vibrator.hasAmplitudeControl()
        val effect: VibrationEffect = when (mode) {
            // Ring: crisp ascending double-tap (light -> strong)
            AlertMode.RING -> if (hasAmp) {
                VibrationEffect.createWaveform(
                    longArrayOf(0, 40, 60, 85),
                    intArrayOf(0, 140, 0, 255),
                    -1
                )
            } else {
                VibrationEffect.createWaveform(longArrayOf(0, 45, 65, 90), -1)
            }

            // Vibrate: classic balanced double-buzz
            AlertMode.VIBRATE -> if (hasAmp) {
                VibrationEffect.createWaveform(
                    longArrayOf(0, 55, 70, 55),
                    intArrayOf(0, 210, 0, 210),
                    -1
                )
            } else {
                VibrationEffect.createWaveform(longArrayOf(0, 55, 70, 55), -1)
            }

            // Silent: single firm unmistakable pulse
            AlertMode.SILENT -> if (hasAmp) {
                VibrationEffect.createOneShot(120, 255)
            } else {
                VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE)
            }

            // DND: three gentle rapid ticks
            AlertMode.DND -> if (hasAmp) {
                VibrationEffect.createWaveform(
                    longArrayOf(0, 30, 50, 30, 50, 30),
                    intArrayOf(0, 180, 0, 180, 0, 180),
                    -1
                )
            } else {
                VibrationEffect.createWaveform(longArrayOf(0, 30, 50, 30, 50, 30), -1)
            }
        }

        dispatchVibration(vibrator, effect, mode.name, hasAmp)
    }

    private fun playErrorHaptic(context: Context) {
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 35, 45, 35, 45, 35), -1)
        dispatchVibration(vibrator, effect, "ERROR", vibrator.hasAmplitudeControl())
    }

    private fun dispatchVibration(
        vibrator: Vibrator,
        effect: VibrationEffect,
        label: String,
        hasAmp: Boolean
    ) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK)
                    .build()
                vibrator.vibrate(effect, attrs)
                DebugLog.v("Haptic", "Played $label (API33+ USAGE_HARDWARE_FEEDBACK, hasAmp=$hasAmp)")
            } else {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, attrs)
                DebugLog.v("Haptic", "Played $label (legacy USAGE_ASSISTANCE_ACCESSIBILITY, hasAmp=$hasAmp)")
            }
        }.onFailure { err ->
            DebugLog.e("Haptic", "Failed to vibrate for $label", err)
        }
    }

    private fun getVibrator(context: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun showToast(context: Context, message: String) {
        mainHandler.post {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}
