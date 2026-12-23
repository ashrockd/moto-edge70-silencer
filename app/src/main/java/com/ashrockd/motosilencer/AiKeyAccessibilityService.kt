package com.ashrockd.motosilencer

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat

/**
 * Primary interceptor for the Motorola Edge 70 AI Key.
 *
 * Supports BOTH:
 * 1. Motorola Walkie-Talkie / Push-To-Talk system broadcasts (`PTT.down` / `PTT.up`),
 *    which Motorola's `MykeyGestureManager` emits when Walkie-Talkie mode is enabled
 *    (required on Edge 70 / Android 16–17 because `system_server` consumes the raw KeyEvent).
 * 2. Direct hardware `KeyEvent` filtering via `onKeyEvent` (for firmware/Shizuku setups
 *    that pass raw `KeyEvent`s to Accessibility services).
 *
 * Privacy: does NOT read screen content (`canRetrieveWindowContent=false`),
 * subscribes to NO accessibility UI events, and has NO INTERNET permission.
 */
class AiKeyAccessibilityService : AccessibilityService() {

    private lateinit var prefs: AppPrefs
    private lateinit var powerManager: PowerManager
    private lateinit var gestureDetector: KeyGestureDetector
    private lateinit var pttAdapter: PttGestureAdapter
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            DebugLog.v("Service", "Screen broadcast: ${intent.action}")
        }
    }

    private val pttReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            val recvMs = SystemClock.elapsedRealtime()
            val isInteractive = powerManager.isInteractive
            val extrasSummary = intent.extras?.keySet()?.joinToString(",") { key ->
                @Suppress("DEPRECATION")
                "$key=${intent.extras?.get(key)}"
            } ?: "none"

            DebugLog.i(
                "PTT",
                "Broadcast action=$action recvMs=$recvMs interactive=$isInteractive extras=[$extrasSummary]"
            )

            // Forward to MainActivity capture dialog when actively calibrating/detecting
            val pttCapture = pttCaptureListener
            if (pttCapture != null) {
                mainHandler.post { pttCapture(action, recvMs) }
                return
            }

            if (!prefs.allowScreenOff && !isInteractive) {
                DebugLog.v("PTT", "Ignored $action because allowScreenOff=false and screen is off")
                return
            }

            val shouldHandlePtt = prefs.triggerSource == TriggerSource.PTT ||
                (prefs.triggerSource == TriggerSource.UNSET && RedKeyHelper.isMotoPttEnabled(this@AiKeyAccessibilityService) == true)

            if (!shouldHandlePtt) {
                DebugLog.v(
                    "PTT",
                    "Received $action but triggerSource=${prefs.triggerSource.prefValue}; tap Detect AI Key to bind PTT"
                )
                return
            }

            when (action) {
                RedKeyHelper.ACTION_PTT_DOWN,
                RedKeyHelper.ACTION_MOTO_PTT_DOWN -> {
                    if (!isInteractive) acquireWakeLock()
                    pttAdapter.onPttDown(recvMs)
                }

                RedKeyHelper.ACTION_PTT_UP,
                RedKeyHelper.ACTION_MOTO_PTT_UP -> {
                    pttAdapter.onPttUp(recvMs)
                    scheduleWakeLockReleaseIfIdle()
                }

                RedKeyHelper.ACTION_PTT_SINGLE -> {
                    // Single-shot PTT fallback if firmware does not emit .down/.up
                    val act = if (prefs.longPressAction != KeyAction.NONE) {
                        prefs.longPressAction
                    } else {
                        prefs.singlePressAction
                    }
                    if (act != KeyAction.NONE) {
                        triggerGesture("PTT_SINGLE", act)
                    }
                }
            }
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        DebugLog.v("Service", "Preference changed: $key")
        syncDetectorConfig()
    }

    private val mainScheduler = object : KeyGestureDetector.TaskScheduler {
        override fun postDelayed(delayMs: Long, task: () -> Unit): KeyGestureDetector.Cancellable {
            val runnable = Runnable { task() }
            mainHandler.postDelayed(runnable, delayMs)
            return object : KeyGestureDetector.Cancellable {
                override fun cancel() {
                    mainHandler.removeCallbacks(runnable)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isRunning = true

        prefs = AppPrefs(this)
        DebugLog.init(this, prefs.verboseLogging)
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "MotoSilencer:KeyGesture"
        ).apply { setReferenceCounted(false) }

        serviceInfo?.let { info ->
            if ((info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
                serviceInfo = info
                DebugLog.w("Service", "Injected FLAG_REQUEST_FILTER_KEY_EVENTS programmatically")
            }
        }

        gestureDetector = KeyGestureDetector(
            scheduler = mainScheduler,
            onSinglePress = { triggerGesture("SINGLE_PRESS", prefs.singlePressAction) },
            onDoublePress = { triggerGesture("DOUBLE_PRESS", prefs.doublePressAction) },
            onLongPress = { triggerGesture("LONG_PRESS", prefs.longPressAction) },
            onTrace = { msg -> DebugLog.v("Gesture", msg) }
        )

        pttAdapter = PttGestureAdapter(
            detector = gestureDetector,
            isGhostUpFilterEnabled = { prefs.shouldFilterPttGhostUp() },
            onTrace = { msg -> DebugLog.v("PTT-Adapter", msg) }
        )

        syncDetectorConfig()
        prefs.registerListener(prefListener)

        runCatching {
            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(
                this,
                screenReceiver,
                screenFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }.onFailure { err ->
            DebugLog.e("Service", "Failed to register screen receiver", err)
        }

        runCatching {
            val pttFilter = IntentFilter().apply {
                addAction(RedKeyHelper.ACTION_PTT_DOWN)
                addAction(RedKeyHelper.ACTION_PTT_UP)
                addAction(RedKeyHelper.ACTION_PTT_SINGLE)
                addAction(RedKeyHelper.ACTION_MOTO_PTT_DOWN)
                addAction(RedKeyHelper.ACTION_MOTO_PTT_UP)
            }
            ContextCompat.registerReceiver(
                this,
                pttReceiver,
                pttFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
            DebugLog.i("Service", "Registered Motorola PTT broadcast receiver")
        }.onFailure { err ->
            DebugLog.e("Service", "Failed to register PTT broadcast receiver", err)
        }

        val info = serviceInfo
        val canFilter = info != null &&
            (info.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS) != 0
        val flagFilter = info != null &&
            (info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0
        val pttSys = RedKeyHelper.isMotoPttEnabled(this)

        DebugLog.i(
            "Service",
            "onServiceConnected | source=${prefs.triggerSource.prefValue} motoPttEnable=$pttSys " +
                "| bound=(keyCode=${prefs.boundKeyCode}, scanCode=${prefs.boundScanCode}, name='${prefs.boundKeyName}') " +
                "| capFilterKeys=$canFilter flagFilterKeys=$flagFilter ghostFilter=${prefs.shouldFilterPttGhostUp()}"
        )
    }

    private fun syncDetectorConfig() {
        if (!::gestureDetector.isInitialized) return
        gestureDetector.longPressMs = prefs.longPressMs.toLong()
        gestureDetector.doublePressWindowMs = prefs.doublePressWindowMs.toLong()
        gestureDetector.doublePressEnabled = prefs.doublePressAction != KeyAction.NONE
        gestureDetector.singlePressEnabled = prefs.singlePressAction != KeyAction.NONE
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val isInteractive = powerManager.isInteractive
        val device = event.device
        val deviceName = device?.name ?: "unknown"
        val keyCodeName = KeyEvent.keyCodeToString(event.keyCode)
        val actionName = keyActionName(event.action)
        val flagsStr = describeFlags(event.flags)
        val matched = isBoundRawKey(event)

        val captureCb = keyCaptureListener
        if (captureCb != null) {
            DebugLog.i(
                "Capture",
                "KeyEvent action=$actionName keyCode=${event.keyCode} ($keyCodeName) scanCode=${event.scanCode} " +
                    "repeat=${event.repeatCount} device='$deviceName' vid=0x${(device?.vendorId ?: 0).toString(16)} " +
                    "pid=0x${(device?.productId ?: 0).toString(16)} source=0x${event.source.toString(16)} " +
                    "flags=0x${event.flags.toString(16)}[$flagsStr] interactive=$isInteractive"
            )
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (isReservedNavigationKey(event.keyCode)) {
                    DebugLog.w("Capture", "Ignored reserved key $keyCodeName (${event.keyCode})")
                    return false
                }
                mainHandler.post {
                    captureCb(
                        CapturedKey(
                            keyCode = event.keyCode,
                            scanCode = event.scanCode,
                            keyName = keyCodeName,
                            deviceName = deviceName
                        )
                    )
                }
                return true
            }
            return matched
        }

        val shouldLogKey = matched ||
            (prefs.logAllHardwareKeys && !isTypingKey(event.keyCode))
        if (shouldLogKey) {
            DebugLog.v(
                "Key",
                "action=$actionName keyCode=${event.keyCode} ($keyCodeName) scanCode=${event.scanCode} " +
                    "repeat=${event.repeatCount} device='$deviceName' vid=0x${(device?.vendorId ?: 0).toString(16)} " +
                    "pid=0x${(device?.productId ?: 0).toString(16)} source=0x${event.source.toString(16)} " +
                    "flags=0x${event.flags.toString(16)}[$flagsStr] downT=${event.downTime} evT=${event.eventTime} " +
                    "interactive=$isInteractive matched=$matched"
            )
        }

        if (!matched) {
            return false
        }

        if (!prefs.allowScreenOff && !isInteractive) {
            DebugLog.v("Key", "Ignored bound AI key because allowScreenOff=false and screen is off")
            return false
        }

        val isCanceled = (event.flags and KeyEvent.FLAG_CANCELED) != 0

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0 && !isInteractive) {
                    acquireWakeLock()
                }
                gestureDetector.onKeyDown(event.eventTime, event.repeatCount)
            }

            KeyEvent.ACTION_UP -> {
                if (isCanceled) {
                    gestureDetector.onCancel()
                    releaseWakeLock()
                } else {
                    gestureDetector.onKeyUp(event.eventTime)
                    scheduleWakeLockReleaseIfIdle()
                }
            }

            else -> {
                gestureDetector.onCancel()
                releaseWakeLock()
            }
        }

        return true
    }

    private fun triggerGesture(gestureName: String, action: KeyAction) {
        DebugLog.i("Gesture", "Dispatching $gestureName -> ${action.prefValue}")
        if (action == KeyAction.NONE) return
        if (!powerManager.isInteractive) {
            acquireWakeLock()
        }
        RingerController.executeAction(this, action, "accessibility:$gestureName")
        mainHandler.postDelayed({ releaseWakeLock() }, 250L)
    }

    private fun isBoundRawKey(event: KeyEvent): Boolean {
        if (prefs.triggerSource != TriggerSource.KEY_EVENT || !prefs.hasBoundRawKeyEvent) return false
        val savedCode = prefs.boundKeyCode
        val savedScan = prefs.boundScanCode

        return when {
            savedScan > 0 && savedCode > 0 ->
                event.scanCode == savedScan && event.keyCode == savedCode
            savedScan > 0 ->
                event.scanCode == savedScan
            savedCode > 0 ->
                event.keyCode == savedCode
            else -> false
        }
    }

    private fun acquireWakeLock() {
        runCatching {
            wakeLock?.let {
                if (!it.isHeld) {
                    it.acquire(3000L)
                    DebugLog.v("WakeLock", "Acquired brief PARTIAL_WAKE_LOCK (3000ms)")
                }
            }
        }
    }

    private fun scheduleWakeLockReleaseIfIdle() {
        if (prefs.doublePressAction == KeyAction.NONE) {
            releaseWakeLock()
        } else {
            mainHandler.postDelayed({ releaseWakeLock() }, prefs.doublePressWindowMs + 150L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let {
                if (it.isHeld) {
                    it.release()
                    DebugLog.v("WakeLock", "Released PARTIAL_WAKE_LOCK")
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused: we do not inspect any screen events.
    }

    override fun onInterrupt() {
        DebugLog.w("Service", "onInterrupt")
        if (::pttAdapter.isInitialized) {
            pttAdapter.reset()
        } else if (::gestureDetector.isInitialized) {
            gestureDetector.onCancel()
        }
        releaseWakeLock()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        DebugLog.w("Service", "onUnbind")
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        DebugLog.i("Service", "onDestroy")
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        isRunning = false
        if (instance === this) instance = null
        if (::prefs.isInitialized) {
            runCatching { prefs.unregisterListener(prefListener) }
        }
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(pttReceiver) }
        if (::pttAdapter.isInitialized) {
            pttAdapter.reset()
        } else if (::gestureDetector.isInitialized) {
            gestureDetector.onCancel()
        }
        releaseWakeLock()
    }

    data class CapturedKey(
        val keyCode: Int,
        val scanCode: Int,
        val keyName: String,
        val deviceName: String
    )

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var instance: AiKeyAccessibilityService? = null

        @Volatile
        var keyCaptureListener: ((CapturedKey) -> Unit)? = null

        @Volatile
        var pttCaptureListener: ((action: String, recvMs: Long) -> Unit)? = null

        fun serviceCapabilitiesSummary(): String {
            val svc = instance ?: return "not_connected"
            val info = svc.serviceInfo ?: return "connected(serviceInfo=null)"
            val canFilter = (info.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS) != 0
            val flagFilter = (info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0
            return "connected(capFilterKeys=$canFilter, flagFilterKeys=$flagFilter, flags=0x${info.flags.toString(16)})"
        }

        fun keyActionName(action: Int): String = when (action) {
            KeyEvent.ACTION_DOWN -> "DOWN"
            KeyEvent.ACTION_UP -> "UP"
            else -> "ACTION($action)"
        }

        private fun describeFlags(flags: Int): String {
            val list = mutableListOf<String>()
            if ((flags and KeyEvent.FLAG_CANCELED) != 0) list.add("CANCELED")
            if ((flags and KeyEvent.FLAG_LONG_PRESS) != 0) list.add("LONG_PRESS")
            if ((flags and KeyEvent.FLAG_TRACKING) != 0) list.add("TRACKING")
            if ((flags and KeyEvent.FLAG_FALLBACK) != 0) list.add("FALLBACK")
            if ((flags and KeyEvent.FLAG_FROM_SYSTEM) != 0) list.add("FROM_SYSTEM")
            return if (list.isEmpty()) "none" else list.joinToString("|")
        }

        private fun isReservedNavigationKey(keyCode: Int): Boolean = when (keyCode) {
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_APP_SWITCH -> true
            else -> false
        }

        private fun isTypingKey(keyCode: Int): Boolean =
            (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) ||
                (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) ||
                keyCode == KeyEvent.KEYCODE_SPACE ||
                keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_DEL
    }
}
