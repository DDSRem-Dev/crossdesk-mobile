<div align="center">

# CrossDesk Mobile

**Native iOS & Android remote desktop client with adaptive Liquid Glass UI, a shared C++17 interaction engine, and a macOS desktop companion.**

[![Platform](https://img.shields.io/badge/Platform-iOS%20%7C%20Android%20%7C%20macOS-2563EB?style=flat-square)](#supported-platforms)
[![Engine](https://img.shields.io/badge/Core-C%2B%2B17%20%2B%20MiniRTC-0D9F57?style=flat-square)](docs/SESSION_ENGINE.md)
[![UI](https://img.shields.io/badge/UI-Liquid%20Glass%20(Light%20%2F%20Dark)-6D4AE8?style=flat-square)](docs/UI_AND_PROTOCOL.md)
[![License](https://img.shields.io/badge/License-GPL--3.0--only-475569?style=flat-square)](LICENSE)

**English** · [简体中文](README_ZH.md) · [日本語](README_JA.md)

</div>

---

## Overview

**CrossDesk Mobile** is a mobile-focused derivative of [CrossDesk](https://github.com/kunkundi/crossdesk). It reuses CrossDesk's native WebRTC/MiniRTC media pipeline, signaling, end-to-end encryption, and desktop protocol, while delivering a redesigned mobile session experience powered by a shared C++17 engine (`libs/uu_session`) and native UI layers on iOS (SwiftUI + UIKit) and Android (Java + native Views).

It connects seamlessly to standard CrossDesk desktop hosts (Windows, macOS, and Linux) and can be installed side-by-side with the official client using independent identifiers (`cn.crossdesk.mobile` on Android, `cn.crossdesk.mobile.ios` on iOS).

## Key Features

- **Adaptive Liquid Glass UI (System / Light / Dark)** — Switch seamlessly between Follow System, Light, and Dark appearance in Settings. Active remote-session HUD overlays stay dark frosted glass for high legibility over live desktop video.
- **Precision Touch, Pointer & Hardware Input** — Screen touch (with cursor follow), relative trackpad pointer, native multi-touch/pen, external keyboard & mouse, 10% outer canvas safe zone, pinch-to-zoom (`0.8×–6.0×`) with rotation auto-refit, and a global `ReleaseLedger` that prevents stuck keys across interruptions.
- **Compact 5-Item Navigation & Control Center** — Adaptive landscape/portrait 5-item bar (`Controls`, `Mouse`, `Keyboard`, `Desktop`, `Windows`), snap-to-edge floating ball, and full control center drawer for display/resolution, frame rate/quality, audio/mic, privacy screen, view-only mode, PiP, and live network telemetry.
- **3-Tab Keyboard & Clipboard Suite** — System IME (composition-safe + grapheme-cluster diffing), customizable platform-aware shortcut grids, docked & draggable/resizable floating full PC keyboards (with arrow cluster, OEM keys, and modifier lock), plus bidirectional clipboard sync and a 4-action manual clipboard panel.
- **490 Built-In Keymapping Presets & Full Visual Editor** — Ready-to-use keyboard+mouse presets organized into 10 categories with real-time search and 16:9 visual layout previews, plus custom single/combo keys, 8-way WASD/arrow joysticks, 3D camera control, macro timeline editor, and radial/grid folders.
- **File Transfer & Remote PC Directory Browser** — Send photos, videos, and files; browse remote desktop directories and download files directly to mobile; background-safe transfer queue with export support.
- **Security, Privacy & Continuity** — Ed25519 trusted-device pairing, hardware-backed credential storage (iOS Keychain / Android Keystore), pre-connection View-Only mode, remote privacy screen toggle, and native Picture-in-Picture / foreground service keepalive.
- **macOS Desktop Companion** — Maintains upstream macOS desktop support plus native macOS Mission Control Show Desktop (window spread via `CoreDockSendNotification`) and local Apple Development signing for stable TCC permissions.

## Supported Platforms

| Target | Minimum OS / ABI | Identifier | Build Guide |
| :--- | :--- | :--- | :--- |
| **iOS / iPadOS** | iOS 16.0+ (`arm64` / Apple Silicon Simulator) | `cn.crossdesk.mobile.ios` | [apps/ios/README.md](apps/ios/README.md) |
| **Android** | Android 8.0 / API 26+ (`arm64-v8a`) | `cn.crossdesk.mobile` | [apps/android/README.md](apps/android/README.md) |
| **macOS Desktop** | macOS 14.0+ (`arm64` / `x64`) | `cn.crossdesk.app` | [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) |
| **Compatible Hosts** | Windows, macOS, Linux running CrossDesk Desktop | — | [Protocol & Capability Matrix](docs/UI_AND_PROTOCOL.md) |

## Quick Start

Initialize submodules after cloning:

```sh
git submodule update --init --recursive
```

### Run Shared C++17 Engine Tests

```sh
xmake f -m debug -y
xmake b uu_session_test && xmake run uu_session_test
```

### Build Android (Debug APK)

```sh
cd apps/android
./gradlew :app:assembleDebug
```

Output: `apps/android/app/build/outputs/apk/debug/app-debug.apk`.

### Build iOS (Xcode / `xcodebuild`)

Open `apps/ios/CrossDeskMobile.xcodeproj`, select your signing team in **Signing & Capabilities**, and build the `CrossDeskMobile` scheme — or build via CLI:

```sh
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -destination 'generic/platform=iOS' -allowProvisioningUpdates build
```

For full toolchain prerequisites, simulator builds, release signing, and macOS desktop packaging, see [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Documentation

| Document | Scope |
| :--- | :--- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | System layers, repository structure, upstream sync policy, and licensing |
| [docs/SESSION_ENGINE.md](docs/SESSION_ENGINE.md) | Shared C++17 engine (`libs/uu_session`), coordinate spaces, gestures, `ReleaseLedger`, and 490 preset pipeline |
| [docs/UI_AND_PROTOCOL.md](docs/UI_AND_PROTOCOL.md) | Adaptive Liquid Glass design system, 8-layer session UI, IME diffing, and CrossDesk protocol mapping |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | Toolchain setup, build/test commands, codegen scripts, and submodule rules |
| [apps/ios/README.md](apps/ios/README.md) | iOS / iPadOS capabilities, Xcode / Simulator / Xcode Cloud builds, and verification |
| [apps/android/README.md](apps/android/README.md) | Android capabilities, Gradle/NDK build, MediaCodec, signing, and APK verification |
| [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) | macOS Desktop maintenance scope, native Show Desktop, and local signing/packaging |
| [localization/README.md](localization/README.md) | 12-language UI localization catalog and resource generator |
| [CHANGELOG.md](CHANGELOG.md) | Release history aligned with upstream CrossDesk |
| [PRIVACY.md](PRIVACY.md) | Bundled offline privacy policy |

## License & Upstream Attribution

CrossDesk Mobile is based on [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk) and is distributed under the **GNU General Public License v3.0 only (`GPL-3.0-only`)**. See [LICENSE](LICENSE) for full terms. Third-party components (including MiniRTC under `LGPL-3.0-only` and OpenFEC under `CeCILL-C`) retain their respective licenses and are viewable offline inside **Settings → About**.
