package com.ashrockd.motosilencer

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Helper for Motorola's com.motorola.mykey system app, hidden RedKeyActivity,
 * Walkie-Talkie (PTT) mode status, and Motorola MyKey Settings inspection.
 */
object RedKeyHelper {
    const val MOTO_MYKEY_PACKAGE = "com.motorola.mykey"
    const val MOTO_REDKEY_ACTIVITY = "com.motorola.mykey.activity.RedKeyActivity"
    const val ADB_COMMAND = "adb shell am start -n $MOTO_MYKEY_PACKAGE/.activity.RedKeyActivity"
    const val ADB_WALKIE_TALKIE_COMMAND =
        "adb shell settings put system ptt_enable 1 && adb shell settings put system tap_app_quick_press_hold android.intent.action.PTT"

    const val ACTION_PTT_DOWN = "android.intent.action.PTT.down"
    const val ACTION_PTT_UP = "android.intent.action.PTT.up"
    const val ACTION_PTT_SINGLE = "android.intent.action.PTT"
    const val ACTION_MOTO_PTT_DOWN = "com.motorola.mykey.action.PTT_DOWN"
    const val ACTION_MOTO_PTT_UP = "com.motorola.mykey.action.PTT_UP"

    private val KNOWN_SETTINGS_KEYS = listOf(
        "ptt_enable",
        "tap_app_quick_single",
        "tap_app_quick_double",
        "tap_app_quick_press_hold",
        "tap_app_quick_press",
        "red_key_action",
        "ai_key_action"
    )

    fun redKeyIntent(): Intent = Intent().apply {
        component = ComponentName(MOTO_MYKEY_PACKAGE, MOTO_REDKEY_ACTIVITY)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun isMotoPttEnabled(context: Context): Boolean? {
        return runCatching {
            val v = Settings.System.getString(context.contentResolver, "ptt_enable")
            when (v) {
                "1", "true" -> true
                "0", "false", "" -> false
                null -> null
                else -> v.toIntOrNull()?.let { it != 0 }
            }
        }.getOrNull()
    }

    fun launchRedKeyActivity(context: Context): Result<String> {
        val intent = redKeyIntent()
        val pm = context.packageManager
        val resolved = resolveSafe(pm, intent)

        DebugLog.i(
            "RedKey",
            "Attempting launch of $MOTO_REDKEY_ACTIVITY (resolved=${resolved != null}, exported=${resolved?.activityInfo?.exported})"
        )

        val direct = tryStart(context, intent, MOTO_REDKEY_ACTIVITY)
        if (direct.isSuccess) return direct

        // Fallback: check other exported activities in com.motorola.mykey (e.g. if renamed on Android 17)
        val candidates = findExportedMyKeyActivities(context)
        for (cls in candidates) {
            if (cls == MOTO_REDKEY_ACTIVITY) continue
            val altIntent = Intent().apply {
                component = ComponentName(MOTO_MYKEY_PACKAGE, cls)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val altResult = tryStart(context, altIntent, cls)
            if (altResult.isSuccess) return altResult
        }

        return direct
    }

    private fun tryStart(context: Context, intent: Intent, name: String): Result<String> {
        return try {
            context.startActivity(intent)
            DebugLog.i("RedKey", "Launched $name successfully")
            Result.success(name)
        } catch (e: SecurityException) {
            DebugLog.e("RedKey", "SecurityException launching $name", e)
            Result.failure(e)
        } catch (e: ActivityNotFoundException) {
            DebugLog.e("RedKey", "ActivityNotFoundException launching $name", e)
            Result.failure(e)
        } catch (e: Throwable) {
            DebugLog.e("RedKey", "Error launching $name", e)
            Result.failure(e)
        }
    }

    private fun findExportedMyKeyActivities(context: Context): List<String> {
        return runCatching {
            val info = getMyKeyPackageInfo(context.packageManager, PackageManager.GET_ACTIVITIES)
            info?.activities
                ?.filter { it.exported }
                ?.map { it.name }
                ?.sortedBy { if (it.contains("RedKey", ignoreCase = true) || it.contains("Key", ignoreCase = true)) 0 else 1 }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun dumpMotoKeyPackageDetails(context: Context): String {
        val pm = context.packageManager
        val sb = StringBuilder()
        try {
            val flags = PackageManager.GET_ACTIVITIES or
                PackageManager.GET_RECEIVERS or
                PackageManager.GET_SERVICES
            val info = getMyKeyPackageInfo(pm, flags)
            if (info == null) {
                sb.appendLine("Not installed or hidden by package visibility: $MOTO_MYKEY_PACKAGE")
                return sb.toString().trimEnd()
            }
            val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            sb.appendLine("Installed: $MOTO_MYKEY_PACKAGE v${info.versionName} ($verCode)")

            val resolvedRed = resolveSafe(pm, redKeyIntent())
            sb.appendLine("RedKeyActivity resolved=${resolvedRed != null}, exported=${resolvedRed?.activityInfo?.exported}")

            info.activities?.let { acts ->
                sb.appendLine("Activities (${acts.size}):")
                acts.forEach { a ->
                    sb.appendLine("  - ${a.name} (exported=${a.exported}, enabled=${a.enabled}, perm=${a.permission})")
                }
            }
            info.receivers?.let { recs ->
                sb.appendLine("Receivers (${recs.size}):")
                recs.forEach { r ->
                    sb.appendLine("  - ${r.name} (exported=${r.exported}, perm=${r.permission})")
                }
            }
            info.services?.let { svcs ->
                sb.appendLine("Services (${svcs.size}):")
                svcs.forEach { s ->
                    sb.appendLine("  - ${s.name} (exported=${s.exported}, perm=${s.permission})")
                }
            }
        } catch (e: PackageManager.NameNotFoundException) {
            sb.appendLine("Not installed or hidden by package visibility: $MOTO_MYKEY_PACKAGE")
        } catch (e: Throwable) {
            sb.appendLine("Probe failed: ${e.javaClass.simpleName}: ${e.message}")
        }
        return sb.toString().trimEnd()
    }

    fun readMotoKeySettingsSnapshot(context: Context): String {
        val sb = StringBuilder()
        val cr = context.contentResolver

        sb.appendLine("Known keys (Settings.System):")
        for (k in KNOWN_SETTINGS_KEYS) {
            val v = runCatching { Settings.System.getString(cr, k) }.getOrElse { "ERR(${it.javaClass.simpleName})" }
            sb.appendLine("  $k = ${v ?: "<null>"}")
        }

        // Query matching Motorola/key/PTT settings across System, Global, Secure (read-only, zero PII)
        val tables = listOf(
            "System" to Settings.System.CONTENT_URI,
            "Global" to Settings.Global.CONTENT_URI,
            "Secure" to Settings.Secure.CONTENT_URI
        )
        val regex = Regex("(ptt|tap_app|mykey|redkey|red_key|ai_key|moto_key|action_key|quick_key)", RegexOption.IGNORE_CASE)

        for ((tableName, uri) in tables) {
            val matches = queryMatchingSettings(context, uri, regex)
            if (matches.isNotEmpty()) {
                sb.appendLine("Matched in Settings.$tableName:")
                matches.forEach { (k, v) ->
                    sb.appendLine("  $k = $v")
                }
            }
        }

        return sb.toString().trimEnd()
    }

    private fun queryMatchingSettings(
        context: Context,
        uri: Uri,
        regex: Regex
    ): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        runCatching {
            context.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndex("name")
                val valIdx = c.getColumnIndex("value")
                if (nameIdx < 0 || valIdx < 0) return@use
                while (c.moveToNext()) {
                    val name = c.getString(nameIdx) ?: continue
                    if (regex.containsMatchIn(name)) {
                        val value = c.getString(valIdx) ?: "<null>"
                        out.add(name to value)
                    }
                }
            }
        }
        return out.sortedBy { it.first }
    }

    private fun getMyKeyPackageInfo(pm: PackageManager, flags: Int): PackageInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(MOTO_MYKEY_PACKAGE, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(MOTO_MYKEY_PACKAGE, flags)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    private fun resolveSafe(pm: PackageManager, intent: Intent) = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, 0)
        }
    } catch (_: Throwable) {
        null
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
