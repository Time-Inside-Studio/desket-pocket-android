<div align="center">

<img src="docs/assets/logo/desket-pocket-b1-framed-bg-light.png" height="80" alt="Desket Pocket">

### for Android

Native Android client for Desket Pocket — bring your desktop companions to your phone and floating overlay

[简体中文](README.md) · **English**

[![Platform](https://img.shields.io/badge/platform-Android%209%2B-1D1815?style=flat-square)](#download)
[![Stack](https://img.shields.io/badge/stack-Kotlin%20%C2%B7%20Compose-4A423C?style=flat-square)](#build-from-source)
[![Engine](https://img.shields.io/badge/engine-AndroidX%20JS%20Engine-766D66?style=flat-square)](#build-from-source)
[![License](https://img.shields.io/badge/license-MITNC--1.0-1D1815?style=flat-square)](LICENSE)

[Features](#features) · [Download](#download) · [Quick Start](#quick-start) · [Build from Source](#build-from-source)

</div>

## Features

- **In-app & floating overlay companionship**: Interact on the dedicated companion screen or enable the floating overlay to keep your character on top of other apps with one-finger drag, pinch-to-resize, long-press quick actions, and restore from the persistent notification.
- **Visual wardrobe & edge interactions**: Preview outfits, accessories, poses, and expressions in a grid with hold-to-compare, plus side edge-peeking and bottom sitting interactions.
- **Offline lines & online AI chat**: Built-in lines, touch interactions, and wardrobe switching work offline. Connect any OpenAI-compatible AI chat service for streaming replies, long-term memory, memory journals, worldbooks, chat assist, proactive care, and 2–4 character group chat.
- **Home widgets & timed companion**: Share companion status to Home Screen widgets, or start a 30 / 60 minute timed companion countdown notification (with Android 16+ live updates where supported).
- **Power & smoothness profiles**: Choose between Smooth, Balanced, and Power Saving schedules to balance frame rates, deep-idle transitions, and battery life, with optional native-resolution scaling protection.
- **Peer-to-peer sync & secure storage**: Pair with Desket desktop or Apple clients via pairing codes over LAN or Tailscale with no cloud relay. API keys are protected by Android Keystore and packages are verified with Ed25519 signatures.

## Download

Get APK builds from [GitHub Releases](https://github.com/Time-Inside-Studio/desket-pocket-android/releases), or compile from source following [Build from Source](#build-from-source).

| Platform | Requirements | Notes |
| --- | --- | --- |
| Android | Android 9 (API 28) or higher | Requires an up-to-date Android System WebView with AndroidX JavaScriptSandbox support |

**System permissions**

- **Floating overlay**: Grant "Display over other apps" when enabling floating overlay companionship in settings.
- **Notifications & timed companion**: Allow notifications for timed companion countdowns and background proactive care.
- **Camera**: Required when scanning a pairing code from another device.

**Migrating from older builds**

Changing the application package name (`app.desket.pocket`) separates storage from older builds. Keep the older app installed, sync required data to a trusted peer first, install the new build and re-pair into the device group, then verify characters, chats, model settings, and keys before removing the old device and app. Local-only data in the old app is not migrated automatically.

## Quick Start

Save a v4 character package (`.petpkg`) on your device storage before importing.

1. **Import a package**: On the home screen, choose a `.petpkg` file from device storage, review its name, version, and signature verification, and confirm installation.
2. **Launch a character**: Open the character library and launch an installed character. Tap the artwork to interact, or open the top-right companion menu to try and apply wardrobe outfits.
3. **Configure online chat (optional)**: Local interactions and wardrobe work offline. For free-form chat, open **Settings → Chat & Intelligence → AI chat service**, save your service URL and API key, select and test a chat model, then send messages from the bottom input bar on the companion screen. Drag the chat sheet upward to browse history.

See the [User Guide](docs/user-guide/introduction.md), [Companion & Wardrobe](docs/user-guide/introduction.md#陪伴与衣柜), [Power Settings](docs/user-guide/introduction.md#省电与动作表现设置), and [Device Sync](docs/user-guide/introduction.md#设备同步) (Chinese) for full documentation.

## Build from Source

Requires JDK 17 or 21, Android SDK 36 (`compileSdk = 36`, `minSdk = 28`), and Build Tools 35.0.0. The repository includes the Gradle Wrapper and prebuilt `Desket Core` assets. Open the project in Android Studio and run `app` to debug.

```sh
git clone https://github.com/Time-Inside-Studio/desket-pocket-android.git
cd desket-pocket-android
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

On Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

| Task | Command | Notes |
| --- | --- | --- |
| Install debug APK | `./gradlew :app:installDebug` | Installs the debug build (`app.desket.pocket.debug`) to a connected device or emulator |
| Update bundled core assets | `bun tools/vendor-assets.ts` | Requires Bun 1.4.4 with sibling `desket-core` and `desket-public` checkouts |
| Host bridge tests | `bun test tools/pocket-host.test.ts` | Verifies the bundled core and Android host bridge scripts |

See the [Contributing Guide](docs/contributing/README.md) (Chinese) for project structure, overlay lifecycle, cross-device sync tests, and release signing.

## Related Repositories

| Repository | Description |
| --- | --- |
| [desket](https://github.com/Time-Inside-Studio/desket) | Desktop client for Windows and macOS (includes package authoring tools) |
| [desket-core](https://github.com/Time-Inside-Studio/desket-core) | Shared TypeScript core library |
| [desket-pocket-apple](https://github.com/Time-Inside-Studio/desket-pocket-apple) | Native Apple client for Desket Pocket (iPhone / iPad) |

## Support

Starring the repository is the easiest way to support the project. Export a privacy-redacted diagnostic report inside the app under **Settings → Help & About → Feedback & Diagnostics**, and report bugs or feature requests on [GitHub Issues](https://github.com/Time-Inside-Studio/desket-pocket-android/issues).

## License

The project’s own code is licensed under the [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE). Third-party components and resources are governed by their respective licenses.
