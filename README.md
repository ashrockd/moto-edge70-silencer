# Moto Edge 70 Silencer

Turn the Motorola Edge 70's dedicated **AI Key** into a **OnePlus-style Ring → Vibrate → Silent** hardware switch — **no root required**, **100% offline** (no `INTERNET` permission), built for **Android 16 / 17**.

[![Build & Release APK](https://github.com/ashrockd/moto-edge70-silencer/actions/workflows/build-apk.yml/badge.svg)](https://github.com/ashrockd/moto-edge70-silencer/actions/workflows/build-apk.yml)

## Download APK

Grab the latest prebuilt APK from [**GitHub Releases (Latest)**](https://github.com/ashrockd/moto-edge70-silencer/releases/latest) (`moto-edge70-silencer-latest.apk`).

> **Upgrading from v1.0.2 to v1.1+:** Uninstall `v1.0.2` once before installing `v1.1+` (v1.1 introduces a deterministic CI signing keystore so all future updates install cleanly in place).

## Why Motorola Edge 70 / Android 17 Needs Special Handling

On Moto Edge 70 (`Android 17`, `com.motorola.mykey v2.1+`), Motorola's `system_server` (`MykeyGestureManager`) consumes raw `gpio-keys` events before `AccessibilityService.onKeyEvent()` can see them, and `RedKeyActivity` may no longer be present.

**Moto AI Silencer v1.1+** handles this in two ways:
1. **Walkie-Talkie / PTT Broadcast Interception (Long Press + Screen Off):**
   - Listens for Motorola's `android.intent.action.PTT.down` and `android.intent.action.PTT.up` broadcasts inside the Accessibility Service.
   - Includes a calibrated **Android 17 instant `PTT.up` quirk filter** (works around Motorola's Android 17 regression that emits an instant ghost `PTT.up` alongside `PTT.down`).
2. **Android 17 Built-In `Double Press → Launch App` (Zero ADB):**
   - Toggle **"Expose 'Silencer Toggle' launcher icon"** in Card 4, then go to **Settings → Gestures → Physical Key → AI Key → Double Press → Launch App → Silencer Toggle**.
   - Launches `ToggleTrampolineActivity` transparently with zero UI flash and cycles **Ring → Vibrate → Silent** with distinct haptics.

## Installing Safely (Play Protect Enhanced Fraud Protection)

In India and 185+ markets, Google Play Protect's Enhanced Fraud Protection blocks browser/file-manager installs of *any* sideloaded APK declaring `BIND_ACCESSIBILITY_SERVICE`.

- **Recommended (keeps Play Protect ON):** install via ADB:
  ```bash
  adb install moto-edge70-silencer-latest.apk
  ```
- **Alternative (on-phone):** pause *Play Protect → ⚙ → Scan apps with Play Protect*, install from Files, then turn Play Protect right back ON.

## Setup (Moto Edge 70 — Android 17, No Root)

1. Open **Moto AI Silencer** and complete **1. Setup Checklist**:
   - Grant **Notification Policy Access** (required for Silent / DND).
   - Enable **Accessibility Service** (if greyed out as *"Restricted setting"*, tap **Open App Info → ⋮ → Allow restricted settings** first).
   - Allow **Unrestricted** battery optimization.
   - Enable **Walkie-Talkie** routing (either via **Open RedKey / MyKey**, or via ADB:
     ```bash
     adb shell settings put system ptt_enable 1 && adb shell settings put system tap_app_quick_press_hold android.intent.action.PTT
     ```
     OR use **Double Press → Launch App → Silencer Toggle** under **Settings → Gestures → Physical Key → AI Key**).
2. Tap **Detect AI Key**, press & hold your AI Key for ~0.5s, and release so Android 17 PTT timing auto-calibrates.
3. **Long-press** your AI Key to cycle **Ring → Vibrate → Silent** with distinct haptic pulses!

## Sending Verbose Debug Logs

Open the app → **5. Verbose Debug Logs** → tap **Copy Report** or **Share `.txt`**.
Includes: Android build fingerprint, `com.motorola.mykey` activities/receivers/services, Motorola key system settings, `InputDevice` list, PTT broadcasts & millisecond deltas, and uncaught crashes — 100% offline.

## Building Locally

```bash
./gradlew testDebugUnitTest assembleDebug
```

## License

[MIT](LICENSE)
