# Moto Edge 70 Silencer

Turn the Motorola Edge 70's dedicated **AI Key** into a **OnePlus-style Ring → Vibrate → Silent** hardware switch — **no root required**, **100% offline** (no `INTERNET` permission), built for **Android 16 / 17**.

[![Build & Release APK](https://github.com/ashrockd/moto-edge70-silencer/actions/workflows/build-apk.yml/badge.svg)](https://github.com/ashrockd/moto-edge70-silencer/actions/workflows/build-apk.yml)

## Download APK

Grab the latest prebuilt APK from [**GitHub Releases (Latest)**](https://github.com/ashrockd/moto-edge70-silencer/releases/latest) (`moto-edge70-silencer-latest.apk`).

## Features

- **OnePlus-style 3-way cycle**: `Ring → Vibrate → Silent → Ring` (optional 4-way mode including **Do Not Disturb**).
- **Long Press primary gesture**: defaults to **450 ms** hold (adjustable 250–1000 ms) so pocket presses won't flip your ringer. Single press and double press are also configurable.
- **Distinct silent-safe haptics**: unique tactile pulse per mode using `VibrationAttributes.USAGE_HARDWARE_FEEDBACK` (API 33+) / `USAGE_ACCESSIBILITY` (API 29–32) so you still feel the buzz even when switching into or out of Silent mode.
- **Primary trigger — Accessibility Service**: dynamically binds your AI Key's exact `keyCode` & `scanCode` (works even if Motorola uses `KEYCODE_UNKNOWN` with a vendor scanCode). Zero screen-content reading (`canRetrieveWindowContent="false"`).
- **Screen-off support**: brief partial wake lock ensures the long-press timer completes while the screen is off in your pocket.
- **Optional `RedKeyActivity` Helper**: one-tap launcher for Motorola's hidden `com.motorola.mykey/.activity.RedKeyActivity`, copyable ADB command, transparent no-UI `ToggleTrampolineActivity`, and an optional launcher icon alias toggle.
- **Bonus Quick Settings Tile**: see and cycle your mode right from the Quick Settings shade.
- **Built-in Verbose Debug Logs**: persistent offline ring-buffer log + crash capture + **Copy Report** / **Share `.txt`** export (includes device info, Android 17 build fingerprint, permissions, `com.motorola.mykey` status, key events, gesture timing, and ringer/haptic results).

## Setup (Moto Edge 70 — Android 17, No Root)

1. **Install** `moto-edge70-silencer-latest.apk`.
2. Open **Moto AI Silencer** and complete the checklist:
   - Grant **Notification Policy Access** (required by Android to toggle Silent / DND).
   - **Android 13–17 sideload step**: if Accessibility is greyed out as *"Restricted setting"*, tap **Open App Info → ⋮ (top right) → Allow restricted settings**.
   - Tap **Enable** and turn on **Moto AI Silencer** in **Settings → Accessibility**.
   - Set **Settings → Gestures → AI Key** actions to **No action** so Moto AI doesn't conflict.
   - Optionally allow **Unrestricted** battery optimization for snappy screen-off holds.
3. Tap **Detect AI Key**, press your AI Key once, and it binds automatically.
4. **Long-press** your AI Key to cycle `Ring → Vibrate → Silent` with distinct haptic pulses!

### Optional: `RedKeyActivity` Helper

If Motorola's firmware ever restricts Accessibility key filtering, you can also use the **Optional RedKeyActivity Helper** card inside the app:
- Tap **Open RedKeyActivity**, or run over ADB:
  ```bash
  adb shell am start -n com.motorola.mykey/.activity.RedKeyActivity
  ```
- If `RedKeyActivity` only shows launcher apps, toggle **"Expose 'Silencer Toggle' launcher icon"** inside the app and select **Silencer Toggle**.

## Sending Debug Logs

Verbose logging is enabled by default in v1.0 builds:
- Open the app → scroll to **5. Verbose Debug Logs**.
- Press/hold your AI Key a few times so the exact `keyCode` / `scanCode`, gesture timings, and ringer results are captured.
- Tap **Copy Report** (paste directly in an issue/chat) or **Share `.txt`**.
- Hardware typing keys (`A–Z`, `0–9`, `Space`, `Enter`, `Backspace`) are skipped automatically for privacy, and the app has **no internet permission**.

## Building Locally

```bash
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## License

[MIT](LICENSE)
