# ESP32 Notifier - Android App

![Platform](https://img.shields.io/badge/platform-Android-green)
![Language](https://img.shields.io/badge/language-Kotlin-purple)
![License](https://img.shields.io/badge/license-MIT-green)

Android companion app for a small DIY gadget that mirrors your phone's
notifications onto an ESP32 + OLED display. This app captures notifications
using `NotificationListenerService` and forwards them to the ESP32 over
Bluetooth Low Energy (BLE).

> **This is one half of a two-part project.** This app needs an ESP32
> running the matching firmware to actually display anything:
> [Esp-32-Notifier-Arduino.ino](https://github.com/saisashank2809/Esp-32-Notifier-Arduino.ino)

## Features

- Captures notifications system-wide via `NotificationListenerService`
- Filters out empty and ongoing/persistent notifications (e.g. music
  controls)
- Forwards app name, title, and message as JSON over BLE
- Scans for and connects to a device named `ESP32-Notifier`, with automatic
  reconnection attempts
- Simple status screen: notification access, Bluetooth permission, and ESP32
  connection status, each with a button to fix it

## Requirements

- Android 8.0 (API 26) or higher
- A phone with Bluetooth Low Energy support
- The ESP32 running the companion firmware (see link above), powered on and
  advertising as `ESP32-Notifier`

## Setup in Android Studio

1. Clone this repo and open it in Android Studio, **or** create a new
   **Empty Views Activity** project with package name
   `com.example.esp32notifier` and copy these files in.
2. Make sure `minSdk` is 26 or higher (see `app/build.gradle.kts`).
3. Build and run on a physical device (BLE doesn't work in the emulator).

### Required permissions

The app requests these at runtime / via Settings:

- **Notification access** - a special permission granted via system
  Settings (the app's main screen has a button that opens the right settings
  page directly). Find "ESP32 Notifier" in the list and enable it.
- **Bluetooth permission** - `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT` on
  Android 12+, requested via a button on the main screen.

The main screen shows the live status of both, plus whether the ESP32 is
currently connected.

## How it works

When a notification is posted, the app builds a small JSON payload:

```json
{"a": "com.whatsapp", "t": "John Doe", "m": "Hey, are you free tonight?"}
```

- `a` - source app's package name
- `t` - notification title (usually the sender's name)
- `m` - notification text/body (truncated to 120 characters)

This is written to a BLE characteristic on the ESP32, which parses it and
displays the result.

### BLE identifiers

These must match the values in the firmware's `.ino` file:

| Identifier             | Value                                  |
|------------------------|------------------------------------------|
| Device name (scanned)  | `ESP32-Notifier`                          |
| Service UUID           | `12345678-1234-1234-1234-123456789abc`    |
| Characteristic UUID    | `abcd1234-ab12-cd34-ef56-abcdef123456`    |

If you change one of these, change it in both repos.

## Project structure

```
app/src/main/
├── AndroidManifest.xml
├── java/com/example/esp32notifier/
│   ├── MainActivity.kt          - status screen, permission requests
│   ├── NotificationListener.kt  - captures notifications, builds JSON
│   └── BleManager.kt            - BLE scan/connect/write logic
└── res/layout/activity_main.xml
```

## Customizing

- **Which notifications get sent**: currently all notifications with a
  title or text are forwarded (except ongoing/persistent ones and the app's
  own). Add filtering logic in `NotificationListener.onNotificationPosted()`
  if you only want specific apps.
- **Message length**: adjust `MAX_FIELD_LENGTH` in `NotificationListener.kt`.

## Troubleshooting

**Status shows "Bluetooth permission: NOT granted" on Android 12+**
Tap the Bluetooth permission button and accept both prompts. If you
previously denied it, you may need to enable it manually in
Settings → Apps → ESP32 Notifier → Permissions.

**ESP32 connection never shows "connected"**
- Make sure the ESP32 is powered on and not already connected to another app
  (e.g. a BLE scanner tool) - it can typically only hold one connection at a
  time.
- Confirm the Service/Characteristic UUIDs match the firmware exactly.

**Notifications aren't forwarded even though everything shows "granted"**
Some manufacturers (e.g. Xiaomi, Samsung) have additional battery
optimization settings that can kill background listener services - check
your phone's battery optimization settings for this app and exclude it if
needed.

## License

MIT

## Full-fixed build notes

This copy was adjusted for ESP32 use:

- Finds `ESP32-Notifier` by device name **or** advertised service UUID.
- Automatically retries BLE connection after disconnect/scan timeout.
- Keeps up to 10 notifications while disconnected and sends them after reconnect.
- Connection no longer depends on MTU negotiation succeeding.
- Uses `EXTRA_BIG_TEXT` when available for longer notification bodies.
- Sends `"s":7` with every notification so compatible ESP32 firmware can play `/7.mp3`.
- Includes a **SEND TEST TO ESP32** button in the Android UI.

Notification JSON remains backward compatible:
`{"a":"package","t":"title","m":"message","s":7}`

## Build APK on GitHub Actions

This project includes `.github/workflows/build-apk.yml`.

1. Upload the extracted project to a GitHub repository.
2. Open **Actions** → **Build Android APK** → **Run workflow**.
3. After the job succeeds, download the **ESP32-Notifier-debug-APK** artifact.
4. Extract the artifact ZIP to get the `.apk` file.

The workflow uses JDK 17 and Gradle 9.3.1 and builds `:app:assembleDebug`.
