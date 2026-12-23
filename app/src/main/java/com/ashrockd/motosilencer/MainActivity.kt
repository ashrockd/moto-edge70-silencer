package com.ashrockd.motosilencer

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.ashrockd.motosilencer.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPrefs
    private val mainHandler = Handler(Looper.getMainLooper())
    private var captureDialog: AlertDialog? = null
    private var suppressModeToggle = false
    private var logRefreshScheduled = false

    // Foreground PTT calibration state while capture dialog is open
    private var pttCaptureDownAtMs: Long = -1L
    private var pttCaptureUpCount: Int = 0
    private var pttCaptureSawInstantUp: Boolean = false
    private var pttFinalizeRunnable: Runnable? = null

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateCurrentModeUi()
        }
    }

    private val uiPttReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            val recvMs = SystemClock.elapsedRealtime()
            DebugLog.i("Capture(UI-PTT)", "Foreground broadcast action=$action recvMs=$recvMs")
            if (captureDialog?.isShowing == true) {
                onPttCaptured(action, recvMs)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
            insets
        }

        prefs = AppPrefs(this)
        binding.tvVersion.text = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) • offline • no root"

        setupModeControls()
        setupChecklistButtons()
        setupKeyBindingCard()
        setupGestureControls()
        setupRedKeyCard()
        setupDebugCard()

        DebugLog.setUpdateListener { scheduleLogRefresh() }
        refreshAllUi()
    }

    override fun onResume() {
        super.onResume()
        val ringerFilter = IntentFilter().apply {
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction("android.app.action.INTERRUPTION_FILTER_CHANGED")
        }
        ContextCompat.registerReceiver(
            this,
            ringerReceiver,
            ringerFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val pttFilter = IntentFilter().apply {
            addAction(RedKeyHelper.ACTION_PTT_DOWN)
            addAction(RedKeyHelper.ACTION_PTT_UP)
            addAction(RedKeyHelper.ACTION_PTT_SINGLE)
            addAction(RedKeyHelper.ACTION_MOTO_PTT_DOWN)
            addAction(RedKeyHelper.ACTION_MOTO_PTT_UP)
        }
        ContextCompat.registerReceiver(
            this,
            uiPttReceiver,
            pttFilter,
            ContextCompat.RECEIVER_EXPORTED
        )

        refreshAllUi()
    }

    override fun onPause() {
        super.onPause()
        runCatching { unregisterReceiver(ringerReceiver) }
        runCatching { unregisterReceiver(uiPttReceiver) }
        stopCaptureMode()
    }

    override fun onDestroy() {
        DebugLog.setUpdateListener(null)
        stopCaptureMode()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (captureDialog?.isShowing == true) {
            val deviceName = event.device?.name ?: "unknown"
            val keyName = KeyEvent.keyCodeToString(event.keyCode)
            DebugLog.i(
                "Capture(UI)",
                "dispatchKeyEvent action=${AiKeyAccessibilityService.keyActionName(event.action)} " +
                    "keyCode=${event.keyCode} ($keyName) scanCode=${event.scanCode} device='$deviceName'"
            )
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                event.keyCode != KeyEvent.KEYCODE_BACK &&
                event.keyCode != KeyEvent.KEYCODE_POWER &&
                event.keyCode != KeyEvent.KEYCODE_HOME
            ) {
                onKeyCaptured(
                    AiKeyAccessibilityService.CapturedKey(
                        keyCode = event.keyCode,
                        scanCode = event.scanCode,
                        keyName = keyName,
                        deviceName = deviceName
                    )
                )
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun setupModeControls() {
        binding.btnCycleNow.setOnClickListener {
            RingerController.executeAction(this, KeyAction.CYCLE, "ui:CycleButton")
            updateCurrentModeUi()
        }

        binding.toggleModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (suppressModeToggle || !isChecked) return@addOnButtonCheckedListener
            val target = when (checkedId) {
                R.id.btnModeRing -> AlertMode.RING
                R.id.btnModeVibrate -> AlertMode.VIBRATE
                R.id.btnModeSilent -> AlertMode.SILENT
                else -> return@addOnButtonCheckedListener
            }
            RingerController.applyMode(this, target, prefs, "ui:Segment")
            updateCurrentModeUi()
        }
    }

    private fun setupChecklistButtons() {
        binding.btnGrantPolicy.setOnClickListener {
            openIntentSafe(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        binding.btnOpenAccessibility.setOnClickListener {
            openIntentSafe(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnOpenAppInfo.setOnClickListener {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            openIntentSafe(intent)
        }
        binding.btnOpenMotoGestures.setOnClickListener {
            openIntentSafe(Intent(Settings.ACTION_SETTINGS))
            toast("Go to Gestures → Physical Key → AI Key")
        }
        binding.btnBatteryOpt.setOnClickListener {
            @SuppressLint("BatteryLife")
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            if (!openIntentSafe(intent)) {
                openIntentSafe(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        binding.btnSetupMotoPtt.setOnClickListener {
            showMotoPttSetupDialog()
        }
    }

    private fun showMotoPttSetupDialog() {
        val pttState = RedKeyHelper.isMotoPttEnabled(this)
        val statusText = when (pttState) {
            true -> "Walkie-Talkie mode is currently ENABLED (ptt_enable=1)!\n\nTap 'Detect AI Key' and hold your button for 0.5s to bind & calibrate."
            false, null -> "Motorola's system_server blocks raw AI Key events from AccessibilityService on Edge 70.\n\n" +
                "To enable Long Press on the AI Key:\n" +
                "• Option 1: Open RedKey / MyKey and select Walkie-Talkie (if present on your build).\n" +
                "• Option 2 (Android 17 if RedKeyActivity was removed): Run this over ADB once:\n" +
                RedKeyHelper.ADB_WALKIE_TALKIE_COMMAND + "\n\n" +
                "• Option 3 (Zero-ADB Android 17 built-in): Toggle 'Expose Silencer Toggle launcher icon' in Card 4, then go to Settings → Gestures → Physical Key → AI Key → Double Press → Launch App → Silencer Toggle."
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Moto Edge 70 AI Key Routing")
            .setMessage(statusText)
            .setPositiveButton("Open RedKey / MyKey") { _, _ -> launchRedKeyWithGuidance() }
            .setNeutralButton("Copy PTT ADB") { _, _ ->
                copyText("Walkie-Talkie ADB Command", RedKeyHelper.ADB_WALKIE_TALKIE_COMMAND)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun setupKeyBindingCard() {
        binding.btnDetectKey.setOnClickListener { startCaptureMode() }
        binding.btnClearKey.setOnClickListener {
            prefs.clearBoundKey()
            updateBoundKeyUi()
            toast("AI Key binding cleared")
        }
    }

    private fun startCaptureMode() {
        pttCaptureDownAtMs = -1L
        pttCaptureUpCount = 0
        pttCaptureSawInstantUp = false
        pttFinalizeRunnable?.let { mainHandler.removeCallbacks(it) }
        pttFinalizeRunnable = null

        val pttEnabled = RedKeyHelper.isMotoPttEnabled(this)
        val hint = buildString {
            append("Listening for Motorola PTT broadcasts AND hardware KeyEvents...\n\n")
            if (pttEnabled == true) {
                append("• Walkie-Talkie (ptt_enable=1): ACTIVE\n")
                append("• Press AND HOLD your AI Key for ~0.5s, then release so I can calibrate Android 17 timing.")
            } else {
                append("• Walkie-Talkie (ptt_enable): ${pttEnabled ?: "unset/off"}\n")
                append("• Press your AI Key now. If nothing detects, Motorola is consuming the key in system_server — tap 'Setup Routing' to enable Walkie-Talkie or Android 17 Double-Press Launch App.")
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Press & Hold AI Key to Bind")
            .setMessage(hint)
            .setNeutralButton("Setup Routing") { _, _ ->
                stopCaptureMode()
                showMotoPttSetupDialog()
            }
            .setNegativeButton("Cancel") { _, _ -> stopCaptureMode() }
            .setOnCancelListener { stopCaptureMode() }
            .show()

        captureDialog = dialog
        AiKeyAccessibilityService.keyCaptureListener = { captured ->
            runOnUiThread { onKeyCaptured(captured) }
        }
        AiKeyAccessibilityService.pttCaptureListener = { action, recvMs ->
            runOnUiThread { onPttCaptured(action, recvMs) }
        }
        DebugLog.i(
            "Capture",
            "Entered key capture mode (serviceRunning=${AiKeyAccessibilityService.isRunning}, pttEnable=$pttEnabled)"
        )
    }

    private fun onPttCaptured(action: String, recvMs: Long) {
        if (captureDialog == null) return

        when (action) {
            RedKeyHelper.ACTION_PTT_DOWN,
            RedKeyHelper.ACTION_MOTO_PTT_DOWN -> {
                pttCaptureDownAtMs = recvMs
                pttCaptureUpCount = 0
                pttCaptureSawInstantUp = false
                pttFinalizeRunnable?.let { mainHandler.removeCallbacks(it) }
                captureDialog?.setMessage(
                    "PTT.down detected!\n\nKeep holding briefly (~0.5s) then release to finish Android 17 calibration..."
                )
                // Safety auto-finalize after 2.5s if release broadcast is never emitted
                val fallback = Runnable { finalizePttCapture() }
                pttFinalizeRunnable = fallback
                mainHandler.postDelayed(fallback, 2500L)
            }

            RedKeyHelper.ACTION_PTT_UP,
            RedKeyHelper.ACTION_MOTO_PTT_UP -> {
                if (pttCaptureDownAtMs < 0L) return
                pttCaptureUpCount++
                val delta = (recvMs - pttCaptureDownAtMs).coerceAtLeast(0L)
                DebugLog.i("Capture(PTT)", "PTT.up #$pttCaptureUpCount delta=${delta}ms")
                if (pttCaptureUpCount == 1 && delta <= PttGestureAdapter.DEFAULT_GHOST_UP_WINDOW_MS) {
                    pttCaptureSawInstantUp = true
                    // Wait briefly for the real physical release PTT.up (or user release)
                    return
                }
                finalizePttCapture()
            }

            RedKeyHelper.ACTION_PTT_SINGLE -> {
                pttCaptureSawInstantUp = false
                finalizePttCapture()
            }
        }
    }

    private fun finalizePttCapture() {
        if (captureDialog == null) return
        val ghostDetected = if (pttCaptureUpCount >= 2 || pttCaptureSawInstantUp) {
            true
        } else if (pttCaptureUpCount == 1) {
            false
        } else {
            null
        }
        stopCaptureMode()
        prefs.saveBoundPtt(ghostDetected)
        updateBoundKeyUi()
        updateChecklistUi()
        if (prefs.hapticsEnabled) {
            RingerController.playModeHaptic(this, AlertMode.VIBRATE)
        }
        val calLabel = when (ghostDetected) {
            true -> "Android 17 instant-UP quirk calibrated ON"
            false -> "clean PTT calibrated"
            null -> "default PTT timing"
        }
        toast("Bound to Moto PTT ($calLabel)")
    }

    private fun onKeyCaptured(captured: AiKeyAccessibilityService.CapturedKey) {
        if (captureDialog == null) return
        stopCaptureMode()
        prefs.saveBoundKey(
            keyCode = captured.keyCode,
            scanCode = captured.scanCode,
            keyName = captured.keyName,
            deviceName = captured.deviceName
        )
        updateBoundKeyUi()
        if (prefs.hapticsEnabled) {
            RingerController.playModeHaptic(this, AlertMode.VIBRATE)
        }
        toast("Bound: ${captured.keyName} (scan ${captured.scanCode})")
    }

    private fun stopCaptureMode() {
        AiKeyAccessibilityService.keyCaptureListener = null
        AiKeyAccessibilityService.pttCaptureListener = null
        pttFinalizeRunnable?.let { mainHandler.removeCallbacks(it) }
        pttFinalizeRunnable = null
        pttCaptureDownAtMs = -1L
        captureDialog?.let {
            if (it.isShowing) it.dismiss()
        }
        captureDialog = null
    }

    private fun setupGestureControls() {
        val actions = KeyAction.entries.toList()
        val actionLabels = actions.map { it.label }

        fun bindActionDropdown(
            view: android.widget.AutoCompleteTextView,
            current: KeyAction,
            onSelected: (KeyAction) -> Unit
        ) {
            val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, actionLabels)
            view.setAdapter(adapter)
            view.setText(current.label, false)
            view.setOnItemClickListener { _, _, position, _ ->
                val picked = actions[position]
                onSelected(picked)
                DebugLog.i("Config", "Updated gesture action to ${picked.prefValue}")
            }
        }

        bindActionDropdown(binding.ddLongPress, prefs.longPressAction) { prefs.longPressAction = it }
        bindActionDropdown(binding.ddDoublePress, prefs.doublePressAction) { prefs.doublePressAction = it }
        bindActionDropdown(binding.ddSinglePress, prefs.singlePressAction) { prefs.singlePressAction = it }

        val quirks = PttQuirkMode.entries.toList()
        val quirkAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, quirks.map { it.label })
        binding.ddPttQuirk.setAdapter(quirkAdapter)
        binding.ddPttQuirk.setText(prefs.pttQuirkMode.label, false)
        binding.ddPttQuirk.setOnItemClickListener { _, _, position, _ ->
            val picked = quirks[position]
            prefs.pttQuirkMode = picked
            DebugLog.i("Config", "pttQuirkMode=${picked.prefValue} (activeFilter=${prefs.shouldFilterPttGhostUp()})")
            updateBoundKeyUi()
        }

        binding.sliderLongPressMs.value = prefs.longPressMs.toFloat().coerceIn(150f, 1000f)
        binding.tvLongPressMs.text = "Long press duration: ${prefs.longPressMs} ms"
        binding.sliderLongPressMs.addOnChangeListener { _, value, fromUser ->
            val ms = value.toInt()
            binding.tvLongPressMs.text = "Long press duration: $ms ms"
            if (fromUser) {
                prefs.longPressMs = ms
            }
        }

        binding.swIncludeDnd.isChecked = prefs.includeDndInCycle
        binding.swIncludeDnd.setOnCheckedChangeListener { _, isChecked ->
            prefs.includeDndInCycle = isChecked
            DebugLog.i("Config", "includeDndInCycle=$isChecked")
        }

        binding.swSyncDndSilent.isChecked = prefs.syncDndWithSilent
        binding.swSyncDndSilent.setOnCheckedChangeListener { _, isChecked ->
            prefs.syncDndWithSilent = isChecked
            DebugLog.i("Config", "syncDndWithSilent=$isChecked")
        }

        binding.swHaptics.isChecked = prefs.hapticsEnabled
        binding.swHaptics.setOnCheckedChangeListener { _, isChecked ->
            prefs.hapticsEnabled = isChecked
            DebugLog.i("Config", "hapticsEnabled=$isChecked")
        }

        binding.btnTestHapticRing.setOnClickListener { RingerController.playModeHaptic(this, AlertMode.RING) }
        binding.btnTestHapticVibrate.setOnClickListener { RingerController.playModeHaptic(this, AlertMode.VIBRATE) }
        binding.btnTestHapticSilent.setOnClickListener { RingerController.playModeHaptic(this, AlertMode.SILENT) }

        binding.swToast.isChecked = prefs.toastEnabled
        binding.swToast.setOnCheckedChangeListener { _, isChecked ->
            prefs.toastEnabled = isChecked
            DebugLog.i("Config", "toastEnabled=$isChecked")
        }

        binding.swScreenOff.isChecked = prefs.allowScreenOff
        binding.swScreenOff.setOnCheckedChangeListener { _, isChecked ->
            prefs.allowScreenOff = isChecked
            DebugLog.i("Config", "allowScreenOff=$isChecked")
        }
    }

    private fun setupRedKeyCard() {
        binding.btnOpenRedKey.setOnClickListener { launchRedKeyWithGuidance() }

        binding.btnCopyAdb.setOnClickListener {
            copyText("Walkie-Talkie ADB Command", RedKeyHelper.ADB_WALKIE_TALKIE_COMMAND)
        }

        binding.swLauncherAlias.isChecked = RedKeyHelper.isLauncherAliasEnabled(this)
        binding.swLauncherAlias.setOnCheckedChangeListener { _, isChecked ->
            RedKeyHelper.setLauncherAliasEnabled(this, isChecked)
            toast(if (isChecked) "'Silencer Toggle' icon enabled" else "'Silencer Toggle' icon hidden")
        }
    }

    private fun launchRedKeyWithGuidance() {
        val result = RedKeyHelper.launchRedKeyActivity(this)
        result.onSuccess { launched ->
            toast("Opened $launched")
        }.onFailure { err ->
            MaterialAlertDialogBuilder(this)
                .setTitle("RedKeyActivity unavailable on this build")
                .setMessage(
                    "Motorola removed or unexported RedKeyActivity on Android 17 (${err.javaClass.simpleName}).\n\n" +
                        "You have two alternatives:\n" +
                        "1) Enable Walkie-Talkie mode over ADB (gives Long Press + Screen-Off):\n${RedKeyHelper.ADB_WALKIE_TALKIE_COMMAND}\n\n" +
                        "2) Or zero-ADB built-in Android 17 option:\n" +
                        "Turn on 'Expose Silencer Toggle launcher icon' below, then set Settings → Gestures → Physical Key → AI Key → Double Press → Launch App → Silencer Toggle.\n\n" +
                        "Please also tap 'Copy Report' in Card 5 — v1.1.0 dumps all activities inside com.motorola.mykey v2.1.0!"
                )
                .setPositiveButton("Copy PTT ADB") { _, _ ->
                    copyText("Walkie-Talkie ADB Command", RedKeyHelper.ADB_WALKIE_TALKIE_COMMAND)
                }
                .setNegativeButton("OK", null)
                .show()
        }
    }

    private fun setupDebugCard() {
        binding.swVerboseLog.isChecked = prefs.verboseLogging
        binding.swVerboseLog.setOnCheckedChangeListener { _, isChecked ->
            prefs.verboseLogging = isChecked
            DebugLog.i("Config", "verboseLogging=$isChecked")
        }

        binding.swLogAllKeys.isChecked = prefs.logAllHardwareKeys
        binding.swLogAllKeys.setOnCheckedChangeListener { _, isChecked ->
            prefs.logAllHardwareKeys = isChecked
            DebugLog.i("Config", "logAllHardwareKeys=$isChecked")
        }

        binding.btnCopyDebugReport.setOnClickListener {
            val report = DebugLog.buildFullReport(this, prefs)
            copyText("Moto AI Silencer Debug Report", report)
        }

        binding.btnShareDebugReport.setOnClickListener {
            shareDebugReport()
        }

        binding.btnRefreshLogs.setOnClickListener {
            updateLogPreview()
        }

        binding.btnClearLogs.setOnClickListener {
            DebugLog.clear()
            updateLogPreview()
            toast("Debug logs cleared")
        }
    }

    private fun shareDebugReport() {
        runCatching {
            val report = DebugLog.buildFullReport(this, prefs)
            val dir = File(cacheDir, "logs").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val file = File(dir, "moto-silencer-debug-$stamp.txt")
            file.writeText(report)

            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Moto AI Silencer Debug Report ($stamp)")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Share debug report"))
        }.onFailure { err ->
            DebugLog.e("DebugLog", "Failed to share debug report", err)
            toast("Share failed: ${err.message}")
        }
    }

    private fun refreshAllUi() {
        updateCurrentModeUi()
        updateChecklistUi()
        updateBoundKeyUi()
        updateLogPreview()
    }

    private fun updateCurrentModeUi() {
        val mode = RingerController.getCurrentMode(this)
        binding.tvCurrentMode.text = mode.label
        val (iconRes, colorRes) = when (mode) {
            AlertMode.RING -> R.drawable.ic_mode_ring to R.color.mode_ring
            AlertMode.VIBRATE -> R.drawable.ic_mode_vibrate to R.color.mode_vibrate
            AlertMode.SILENT -> R.drawable.ic_mode_silent to R.color.mode_silent
            AlertMode.DND -> R.drawable.ic_mode_dnd to R.color.mode_dnd
        }
        binding.ivCurrentMode.setImageResource(iconRes)
        binding.ivCurrentMode.setColorFilter(ContextCompat.getColor(this, colorRes))

        suppressModeToggle = true
        when (mode) {
            AlertMode.RING -> binding.toggleModeGroup.check(R.id.btnModeRing)
            AlertMode.VIBRATE -> binding.toggleModeGroup.check(R.id.btnModeVibrate)
            AlertMode.SILENT -> binding.toggleModeGroup.check(R.id.btnModeSilent)
            AlertMode.DND -> binding.toggleModeGroup.clearChecked()
        }
        suppressModeToggle = false
    }

    private fun updateChecklistUi() {
        val okColor = ContextCompat.getColor(this, R.color.status_ok)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)

        val policyOk = RingerController.hasNotificationPolicyAccess(this)
        binding.tvPolicyStatus.text = if (policyOk) "Granted" else "Not granted — required for Silent / DND"
        binding.tvPolicyStatus.setTextColor(if (policyOk) okColor else warnColor)
        binding.btnGrantPolicy.text = if (policyOk) "OK" else "Grant"

        val a11yLive = AiKeyAccessibilityService.isRunning
        val a11ySetting = DebugLog.isAccessibilitySettingEnabled(this)
        binding.tvAccessibilityStatus.text = when {
            a11yLive -> "Connected & listening for PTT / hardware keys"
            a11ySetting -> "Enabled in Settings, waiting to bind"
            else -> "Disabled — tap Enable to turn on"
        }
        binding.tvAccessibilityStatus.setTextColor(if (a11yLive) okColor else warnColor)
        binding.btnOpenAccessibility.text = if (a11yLive) "OK" else "Enable"

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        binding.tvBatteryStatus.text = if (batteryOk) "Unrestricted" else "Optimized — may delay screen-off hold"
        binding.tvBatteryStatus.setTextColor(if (batteryOk) okColor else warnColor)
        binding.btnBatteryOpt.text = if (batteryOk) "OK" else "Allow"

        val pttOn = RedKeyHelper.isMotoPttEnabled(this)
        binding.tvMotoPttStatus.text = when (pttOn) {
            true -> "Walkie-Talkie active (ptt_enable=1)"
            false -> "Walkie-Talkie OFF — tap Setup for PTT or Double-Press App"
            null -> "Not set (ptt_enable=null) — tap Setup for options"
        }
        binding.tvMotoPttStatus.setTextColor(if (pttOn == true) okColor else warnColor)
        binding.btnSetupMotoPtt.text = if (pttOn == true) "OK" else "Setup"
    }

    private fun updateBoundKeyUi() {
        binding.tvBoundKey.text = when (prefs.triggerSource) {
            TriggerSource.PTT -> {
                val cal = when (prefs.pttGhostUpCalibrated) {
                    1 -> "Android 17 instant-UP detected"
                    0 -> "clean PTT.down/up"
                    else -> if (prefs.shouldFilterPttGhostUp()) "auto Android 17 filter" else "standard"
                }
                "source:  Motorola Walkie-Talkie (PTT.down / PTT.up)\n" +
                    "quirk:   $cal (mode=${prefs.pttQuirkMode.prefValue})"
            }

            TriggerSource.KEY_EVENT -> {
                "source:   Accessibility KeyEvent\n" +
                    "keyCode:  ${prefs.boundKeyCode} (${prefs.boundKeyName})\n" +
                    "scanCode: ${prefs.boundScanCode}\n" +
                    "device:   ${prefs.boundDeviceName}"
            }

            TriggerSource.UNSET -> {
                val pttOn = RedKeyHelper.isMotoPttEnabled(this)
                if (pttOn == true) {
                    "Walkie-Talkie (ptt_enable=1) is active! Tap 'Detect AI Key' and hold once to bind & calibrate."
                } else {
                    "Not bound yet — tap 'Detect AI Key', or complete 'Moto Walkie-Talkie / Key Routing' above."
                }
            }
        }
    }

    private fun scheduleLogRefresh() {
        if (logRefreshScheduled) return
        logRefreshScheduled = true
        mainHandler.postDelayed({
            logRefreshScheduled = false
            if (!isDestroyed) updateLogPreview()
        }, 250L)
    }

    private fun updateLogPreview() {
        binding.tvLogPreview.text = DebugLog.getRecentText(80)
    }

    private fun copyText(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        toast("$label copied to clipboard")
    }

    private fun openIntentSafe(intent: Intent): Boolean {
        return runCatching {
            startActivity(intent)
            true
        }.onFailure { err ->
            DebugLog.e("UI", "Failed to open intent ${intent.action}", err)
            toast("Unable to open settings screen")
        }.getOrDefault(false)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
