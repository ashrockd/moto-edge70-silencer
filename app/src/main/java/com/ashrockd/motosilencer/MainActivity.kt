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

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateCurrentModeUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Edge-to-edge safe inset padding for Android 15/16/17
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
        val filter = IntentFilter().apply {
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction("android.app.action.INTERRUPTION_FILTER_CHANGED")
        }
        ContextCompat.registerReceiver(
            this,
            ringerReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        refreshAllUi()
    }

    override fun onPause() {
        super.onPause()
        runCatching { unregisterReceiver(ringerReceiver) }
        stopCaptureMode()
    }

    override fun onDestroy() {
        DebugLog.setUpdateListener(null)
        stopCaptureMode()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Fallback capture if the user presses a key while the Detect dialog is open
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
            // Try general settings; Motorola exposes AI Key under Settings -> Gestures -> AI Key
            openIntentSafe(Intent(Settings.ACTION_SETTINGS))
            toast("Go to Gestures → AI Key → set actions to 'No action'")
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
        val hint = if (AiKeyAccessibilityService.isRunning) {
            "Accessibility service is active.\n\nPress your Motorola AI Key once now.\n(Tip: Volume/Back are ignored if you tap Back to cancel.)"
        } else {
            "Accessibility service is NOT connected yet — I can still listen while this dialog is open, " +
                "but for best results enable Accessibility first.\n\nPress your AI Key now."
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Press AI Key to Bind")
            .setMessage(hint)
            .setNegativeButton("Cancel") { _, _ -> stopCaptureMode() }
            .setOnCancelListener { stopCaptureMode() }
            .show()

        captureDialog = dialog
        AiKeyAccessibilityService.captureListener = { captured ->
            runOnUiThread { onKeyCaptured(captured) }
        }
        DebugLog.i("Capture", "Entered key capture mode (serviceRunning=${AiKeyAccessibilityService.isRunning})")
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
        AiKeyAccessibilityService.captureListener = null
        captureDialog?.let {
            if (it.isShowing) it.dismiss()
        }
        captureDialog = null
    }

    private fun setupGestureControls() {
        val actions = KeyAction.entries.toList()
        val labels = actions.map { it.label }

        fun bindDropdown(
            view: android.widget.AutoCompleteTextView,
            current: KeyAction,
            onSelected: (KeyAction) -> Unit
        ) {
            val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
            view.setAdapter(adapter)
            view.setText(current.label, false)
            view.setOnItemClickListener { _, _, position, _ ->
                val picked = actions[position]
                onSelected(picked)
                DebugLog.i("Config", "Updated dropdown to ${picked.prefValue}")
            }
        }

        bindDropdown(binding.ddLongPress, prefs.longPressAction) { prefs.longPressAction = it }
        bindDropdown(binding.ddDoublePress, prefs.doublePressAction) { prefs.doublePressAction = it }
        bindDropdown(binding.ddSinglePress, prefs.singlePressAction) { prefs.singlePressAction = it }

        binding.sliderLongPressMs.value = prefs.longPressMs.toFloat().coerceIn(250f, 1000f)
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
        binding.btnOpenRedKey.setOnClickListener {
            val result = RedKeyHelper.launchRedKeyActivity(this)
            result.onFailure { err ->
                MaterialAlertDialogBuilder(this)
                    .setTitle("Could not open RedKeyActivity")
                    .setMessage(
                        "Motorola may restrict launching it directly on your firmware (${err.javaClass.simpleName}).\n\n" +
                            "Try running this command over ADB instead:\n${RedKeyHelper.ADB_COMMAND}\n\n" +
                            "The failure details were also added to your Debug Log."
                    )
                    .setPositiveButton("Copy ADB") { _, _ ->
                        copyText("ADB Command", RedKeyHelper.ADB_COMMAND)
                    }
                    .setNegativeButton("OK", null)
                    .show()
            }
        }

        binding.btnCopyAdb.setOnClickListener {
            copyText("ADB Command", RedKeyHelper.ADB_COMMAND)
        }

        binding.swLauncherAlias.isChecked = RedKeyHelper.isLauncherAliasEnabled(this)
        binding.swLauncherAlias.setOnCheckedChangeListener { _, isChecked ->
            RedKeyHelper.setLauncherAliasEnabled(this, isChecked)
            toast(if (isChecked) "'Silencer Toggle' icon enabled" else "'Silencer Toggle' icon hidden")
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
            a11yLive -> "Connected & filtering hardware keys"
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
    }

    private fun updateBoundKeyUi() {
        binding.tvBoundKey.text = if (prefs.hasBoundKey) {
            "keyCode:  ${prefs.boundKeyCode} (${prefs.boundKeyName})\n" +
                "scanCode: ${prefs.boundScanCode}\n" +
                "device:   ${prefs.boundDeviceName}"
        } else {
            "Not bound yet — tap 'Detect AI Key' and press your Moto Edge 70 AI button."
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
