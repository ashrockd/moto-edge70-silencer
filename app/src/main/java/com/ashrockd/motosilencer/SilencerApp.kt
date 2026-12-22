package com.ashrockd.motosilencer

import android.app.Application

class SilencerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prefs = AppPrefs(this)
        DebugLog.init(this, prefs.verboseLogging)
        installCrashLogger()
        DebugLog.i(
            "App",
            "Started v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) on Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        )
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                DebugLog.e("CRASH", "Uncaught exception on thread '${thread.name}'", throwable)
            } catch (_: Throwable) {
                // Ignore secondary failures while crashing
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
