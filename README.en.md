<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo/desket-pocket-b1-framed-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/assets/logo/desket-pocket-b1-framed-light.png">
  <img src="docs/assets/logo/desket-pocket-b1-framed-light.png" height="72" alt="Desket Pocket">
</picture>

### for Android

[简体中文](README.md) · English

Native Android client for Desket Pocket (Kotlin + Jetpack Compose + AndroidX JavaScriptEngine). Supports importing v4 character packages (`.petpkg`), in-app and floating overlay companionship, wardrobe switching, offline and online chat, home widgets, Live Activities, and multi-device sync.

[Quick Start](#quick-start) · [Platform Features](#platform-features) · [Development](#development) · [Related Repositories](#related-repositories)

</div>

## Quick Start

Requires Android 9 (API 28) or higher with an up-to-date Android System WebView. Save a v4 character package (`.petpkg`) on your device before importing, or build the APK from source following [Development](#development).

1. **Import a package**. On the home screen, choose a `.petpkg` file from device storage, check the name, version, and source in the preview, and confirm installation.
2. **Launch a character**. Open the character library and launch an installed character. Tap the artwork to interact, or open the top-right companion menu to try and apply wardrobe outfits.
3. **Configure online chat (optional)**. Local interactions and wardrobe work offline. For free-form chat, open **Manage → Connections & Models**, save an API endpoint and key, enable and select a text chat model under model purposes, test the connection, then send a message from the bottom input bar on the companion screen. Drag the chat sheet upward to view history.

## Platform Features

- **Floating overlay**: Enable overlay companionship in companion settings and grant the "Display over other apps" permission. While using other apps, drag with one finger, pinch to resize, and long-press for quick actions (feed, rest, chat); restore hidden overlays from the persistent notification.
- **Home widgets & Live Activities**: Enable companion state sharing to add a Home Screen widget, or start a timed companion countdown notification once a character is running.
- **Power & motion profiles**: Switch between performance, balanced, and power-saving schedules in companion settings to control animation frame rates, deep-idle thresholds, and background sync intervals.

See the [User Guide](docs/user-guide/introduction.md), [Companion & Wardrobe](docs/user-guide/introduction.md#陪伴与衣柜), [Power Settings](docs/user-guide/introduction.md#省电与动作表现设置), and [Device Sync](docs/user-guide/introduction.md#设备同步) (Chinese) for details.

> **Migrating from older builds**: Changing the application package name separates data storage from older builds. Keep the old app installed, sync needed data to a trusted device first, install the new build and re-pair into the device group, then verify characters, chats, model settings, and keys before removing the old device and app. Local-only data in the old app is not migrated automatically.

## Development

Prerequisites: JDK 17 or 21, Android SDK 36 (`compileSdk = 36`, `minSdk = 28`), and Build Tools 35.0.0. The repository includes the Gradle Wrapper and prebuilt core assets. Open the project in Android Studio and run `app` to debug.

To build the debug APK and run unit tests from the command line:

```sh
git clone https://github.com/Time-Inside-Studio/desket-pocket-android.git
cd desket-pocket-android
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

On Windows PowerShell, use `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

See the [Contributing Guide](docs/contributing/README.md) (Chinese) for project structure, overlay lifecycle, core asset updates, cross-device sync tests, and release signing.

## Related Repositories

| Repository | Description |
| --- | --- |
| [desket](https://github.com/Time-Inside-Studio/desket) | Desktop client for Windows and macOS (includes package authoring tools) |
| [desket-core](https://github.com/Time-Inside-Studio/desket-core) | Shared TypeScript core library |
| [desket-pocket-apple](https://github.com/Time-Inside-Studio/desket-pocket-apple) | Apple client (iPhone / iPad) |
