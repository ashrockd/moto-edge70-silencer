package com.ashrockd.motosilencer

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Helper for Motorola's hidden com.motorola.mykey/.activity.RedKeyActivity
 * which allows selecting a custom app/activity for the AI key on supported firmware.
 */
object RedKeyHelper {
    const val MOTO_MYKEY_PACKAGE = "com.motorola.mykey"
    const val MOTO_REDKEY_ACTIVITY = "com.motorola.mykey.activity.RedKeyActivity"
    const val ADB_COMMAND = "adb shell am start -n $MOTO_MYKEY_PACKAGE/.activity.RedKeyActivity"

    fun redKeyIntent(): Intent = Intent().apply {
        component = ComponentName(MOTO_MYKEY_PACKAGE, MOTO_REDKEY_ACTIVITY)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun launchRedKeyActivity(context: Context): Result<Unit> {
        val intent = redKeyIntent()
        val pm = context.packageManager
        val resolved = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(intent, 0)
            }
        } catch (e: Throwable) {
            DebugLog.w("RedKey", "resolveActivity threw ${e.javaClass.simpleName}: ${e.message}")
            null
        }

        DebugLog.i(
            "RedKey",
            "Attempting launch of $MOTO_REDKEY_ACTIVITY (resolved=${resolved != null}, exported=${resolved?.activityInfo?.exported})"
        )

        return try {
            context.startActivity(intent)
            DebugLog.i("RedKey", "RedKeyActivity launched successfully")
            Result.success(Unit)
        } catch (e: SecurityException) {
            DebugLog.e("RedKey", "SecurityException launching RedKeyActivity (likely unexported/restricted on this firmware)", e)
            Result.failure(e)
        } catch (e: ActivityNotFoundException) {
            DebugLog.e("RedKey", "ActivityNotFoundException launching RedKeyActivity", e)
            Result.failure(e)
        } catch (e: Throwable) {
            DebugLog.e("RedKey", "Error launching RedKeyActivity", e)
            Result.failure(e)
        }
    }

    fun isLauncherAliasEnabled(context: Context): Boolean {
        val component = ComponentName(context, "${context.packageName}.ToggleLauncherAlias")
        val state = context.packageManager.getComponentEnabledSetting(component)
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }

    fun setLauncherAliasEnabled(context: Context, enabled: Boolean) {
        val component = ComponentName(context, "${context.packageName}.ToggleLauncherAlias")
        val newState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        context.packageManager.setComponentEnabledSetting(
            component,
            newState,
            PackageManager.DONT_KILL_APP
        )
        DebugLog.i("RedKey", "ToggleLauncherAlias enabled=$enabled")
    }
}
