<div align="center">

# CrossDesk Mobile

**5-platform enhanced CrossDesk suite: Glacier Mist Liquid Glass native iOS & Android remote desktop, shared C++17 dual-mode remote terminal (Zero-SSH P2P + SSHv2), and official-aligned macOS / Windows / Linux desktop builds.**

[![Platform](https://img.shields.io/badge/Platform-iOS%20%7C%20Android%20%7C%20macOS%20%7C%20Windows%20%7C%20Linux-2563EB?style=flat-square)](#supported-platforms)
[![Core](https://img.shields.io/badge/Core-C%2B%2B17%20%2B%20MiniRTC%20%2B%20libssh2%2Flibvterm-0D9F57?style=flat-square)](docs/SESSION_ENGINE.md)
[![UI](https://img.shields.io/badge/UI-Liquid%20Glass%20(Mobile)%20%7C%20Slint%20(Desktop)-6D4AE8?style=flat-square)](docs/UI_AND_PROTOCOL.md)
[![License](https://img.shields.io/badge/License-GPL--3.0--only-475569?style=flat-square)](LICENSE)

**English** · [简体中文](README_ZH.md) · [日本語](README_JA.md)

</div>

---

## Overview

**CrossDesk Mobile** is a 5-platform enhanced derivative of [CrossDesk](https://github.com/kunkundi/crossdesk). It stays synchronized with upstream MiniRTC media transport, signaling, end-to-end encryption, and desktop protocols while adding:

- A ground-up **Glacier Mist Liquid Glass** mobile experience on **iOS** (SwiftUI + UIKit) and **Android** (Java + native Views) powered by a shared C++17 session engine (`libs/uu_session`).
- A **5-platform Dual-Mode Remote Terminal** (`libs/ssh_terminal` + `libs/host_pty`) uniting **Zero-SSH persistent P2P PTY** and full **SSHv2** across iOS, Android, macOS, Windows, and Linux.
- Full **Desktop parity** (`macOS`, `Windows`, `Linux`) keeping the official Slint workbench design system, enhanced with self-hosted Ed25519-signed auto-updates, native macOS Show Desktop, and persistent release signing.

Mobile apps use independent identifiers (`cn.crossdesk.mobile` on Android, `cn.crossdesk.mobile.ios` on iOS) so they can be installed side-by-side with the official client.

## Key Features

### 1. 5-Platform Dual-Mode Remote Terminal (Zero-SSH P2P + SSHv2)
- **Decoupled 1-Tap Host Terminal (`>_`) & Smart Channel Routing** — Every CrossDesk host card/row on iOS, Android, and Desktop exposes a direct `>_` button that opens a **headless (terminal-only) P2P tunnel** with zero video stream overhead. Defaults to Zero-SSH P2P (0 ms reuse if desktop is already connected), supports a per-host **Prefer SSH** toggle, automatically falls back to a host's configured SSH channel when P2P is unreachable or disabled, and lets mobile users upgrade a headless terminal directly into full remote desktop.
- **Zero-SSH Persistent P2P Remote PTY (`libs/host_pty`)** — Runs over encrypted MiniRTC (`'XT'` v1 binary framing, 256 KiB credit-window flow control, 0 ms out-of-band `SIGINT`/`SIGTERM`/`SIGHUP`). Host PTY multiplexer (`forkpty` on macOS/Linux, ConPTY on Windows) survives network disconnects with a 256 KiB delta ring + server-side VT ANSI snapshot hydration, supports remote session listing, re-attachment, single termination, and one-tap cleanup of detached background sessions, and is guarded by the desktop setting **Allow Zero-SSH remote terminal** (strictly disabled in `View Only` mode).
- **Full Standard SSHv2 Engine (`libssh2 1.11.1` + `libvterm 0.3.3`)** — Statically vendored across all 5 platforms with TrueColor, CJK wide characters, 10,000-line scrollback, and OSC 52 clipboard sync. Supports Password, PEM Private Key (+ passphrase), and 2FA Keyboard-Interactive, strict **TOFU SHA-256** host-key pinning & MITM change alerts, standalone connection testing, multi-hop **ProxyJump**, live dynamic Local `-L` Port Forwarding, full **SFTP** file manager (browse / upload / download / mkdir / rename / delete), command snippets, and OS-encrypted secret vaults (iOS/macOS Keychain, AndroidKeyStore AES-256-GCM, Windows CredMan+DPAPI, Linux libsecret).
- **Platform-Native Terminal UX** — Mobile ships a Glacier Mist **Extra-Key Bar** (`Esc`, `Tab`, latched/locked `Ctrl`/`Alt`, arrows, symbols, `Shift+Enter`, Bracketed Paste, `^C`/`^D`, Snippets) + pinch-to-zoom font scaling; Desktop ships an official-styled standalone `CrossDesk Terminal` window matching `WorkbenchStyle` Light/Dark chrome, native titlebars, centered `SettingsDialog` SSH editor, and optional Dark/Light terminal canvas toggle.

### 2. Mobile-First Glacier Mist UI & Remote Control (iOS & Android)
- **Zero-Duplication 3-Tab Shell & 16:9 Live Screen Previews** — Floating Liquid Glass 3-tab pill dock (`Devices` · `Connect` · `Me`, auto-adapting to a frosted left sidebar on tablets `>= 820pt/dp`), inline `System / Light / Dark` appearance switcher, and `Plus Jakarta Sans` + `JetBrains Mono` typography hierarchy. Toggle between **Compact Device List** (`76×44` 16:9 saved remote thumbnails) and **2-Column 16:9 Preview Cards**, with instant search and `All / Desktop / Terminal / Online / ★ Favorites / Custom Groups` filter pills.
- **Precision Touch, Pointer & Landscape Ergonomics** — Cursor-follow screen touch, relative trackpad, native multi-touch/pen, external keyboard & mouse, 10% outer canvas safe zone, pinch-to-zoom (`0.8×–6.0×`) with rotation auto-refit, global `ReleaseLedger` anti-stuck-key engine, and **Landscape Left Toolbar + Right Peripheral Rail** (`Off / Scroll Only / Peripheral Rail` + collapsible edge micro-handle).
- **Video Adaptation, Audio & Control Center** — Compact 5-item navigation bar (`Controls`, `Mouse`, `Keyboard`, `Desktop`, `Windows`), snap-to-edge floating ball, full control center with **Video Adaptation Preference** (`Smooth / Quality / Balanced`), per-device remembered microphone sharing, privacy screen, view-only mode, Picture-in-Picture / foreground keepalive, and live network telemetry.
- **3-Tab Keyboard, Clipboard & 490 Built-In Keymap Presets** — Composition-safe IME with grapheme-cluster diffing, OS-aware shortcut grids, docked & draggable/resizable floating full PC keyboards (full 4-way arrows, OEM keys, modifier lock), bidirectional clipboard + 4-action manual panel, **490 built-in 10-category keymap presets** with 16:9 previews, and a visual editor for single/combo keys, 8-way joysticks, 3D camera, macros, and radial/grid folders with JSON import/export.
- **File Transfer & Remote PC Directory Browser** — Upload photos, videos, and files; browse remote desktop directories and download directly to mobile with background-safe transfer queues.

### 3. Desktop Enhancements, 5-Platform Releases & Self-Hosted Auto-Update
- **Official Desktop Fidelity & Enhancements** — Preserves the official Slint desktop interface across macOS, Windows, and Linux while adding native macOS Mission Control **Show Desktop** (window spread via `CoreDockSendNotification`), Windows x64 **AMD AMF** hardware encoding support, and Xfce virtual-desktop `.deb` packages for headless Linux hosts.
- **Self-Hosted Ed25519 Signed Auto-Updates** — All 5 platforms check updates against `DDSRem-Dev/crossdesk-mobile` GitHub Releases. Every release publishes a unified `version.json` with formatted Release Notes and **Ed25519-signed update envelopes** across all 8 desktop update targets (`macos-arm64/x64`, `windows-x64/x86`, `linux-amd64/arm64` standard & Xfce) with chunk-level resumable downloads.
- **Persistent Release Signing** — CI builds ship release-signed Android APKs (stable keystore for seamless in-place upgrades) and persistently signed macOS `.pkg` installers (preserving Screen Recording / Accessibility TCC permissions across upgrades).

## Supported Platforms

| Target | Minimum OS / ABI | Package Artifacts | Identifier / Guide |
| :--- | :--- | :--- | :--- |
| **iOS / iPadOS** | iOS 16.0+ (`arm64` / Apple Silicon Simulator) | `.ipa` / `.zip` | `cn.crossdesk.mobile.ios` · [apps/ios/README.md](apps/ios/README.md) |
| **Android** | Android 8.0 / API 26+ (`arm64-v8a`) | Signed `.apk` | `cn.crossdesk.mobile` · [apps/android/README.md](apps/android/README.md) |
| **macOS Desktop** | macOS 13.0+ (`arm64` / `x64`) | `.pkg` | `cn.crossdesk.app` · [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) |
| **Windows Desktop** | Windows 10/11 (`x64` w/ AMF & `x86`) | NSIS `.exe` + Portable `.zip` | [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) |
| **Linux Desktop** | Ubuntu 20.04+ / Debian (`amd64` / `arm64`) | Standard `.deb` + Xfce `.deb` | [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) |

## Quick Start

Initialize submodules after cloning:

```sh
git submodule update --init --recursive
```

### Run Shared C++17 Core Tests (Session, Wire, SSH & Host PTY)

```sh
xmake f -m release --CROSSDESK_BUILD_DESKTOP=false --CROSSDESK_BUILD_CLI=false -y
xmake b crossdesk_wire_test uu_session_test ssh_terminal_test
xmake run crossdesk_wire_test && xmake run uu_session_test && xmake run ssh_terminal_test
```

### Build Desktop (macOS / Windows / Linux)

```sh
xmake f -m release --CROSSDESK_BUILD_DESKTOP=true -y
xmake b crossdesk
```

### Build Android (Debug / Release APK)

```sh
cd apps/android
./gradlew :app:assembleDebug
```

Output: `apps/android/app/build/outputs/apk/debug/app-debug.apk`.

### Build iOS (Xcode / `xcodebuild`)

Open `apps/ios/CrossDeskMobile.xcodeproj`, select your signing team in **Signing & Capabilities**, and build `CrossDeskMobile` — or build via CLI:

```sh
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Release \
  -destination 'generic/platform=iOS' -allowProvisioningUpdates build
```

For full toolchain prerequisites, Windows/Linux packaging scripts, and signing workflows, see [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Documentation

| Document | Scope |
| :--- | :--- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | System layers, repository structure, upstream sync policy, and licensing |
| [docs/SESSION_ENGINE.md](docs/SESSION_ENGINE.md) | Shared C++17 engine (`libs/uu_session`), coordinate spaces, gestures, `ReleaseLedger`, and 490 preset pipeline |
| [docs/UI_AND_PROTOCOL.md](docs/UI_AND_PROTOCOL.md) | Adaptive Liquid Glass design system, 8-layer session UI, IME diffing, and CrossDesk protocol mapping |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | Toolchain setup, 5-platform build/test commands, codegen scripts, and submodule rules |
| [apps/ios/README.md](apps/ios/README.md) | iOS / iPadOS capabilities, Xcode / Simulator / Xcode Cloud builds, and verification |
| [apps/android/README.md](apps/android/README.md) | Android capabilities, Gradle/NDK build, MediaCodec, signing, and APK verification |
| [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) | macOS Desktop maintenance scope, native Show Desktop, and persistent signing/packaging |
| [localization/README.md](localization/README.md) | 12-language UI localization catalog and resource generator |
| [CHANGELOG.md](CHANGELOG.md) | Full release history aligned with upstream CrossDesk |
| [PRIVACY.md](PRIVACY.md) | Bundled offline privacy policy |

## License & Upstream Attribution

CrossDesk Mobile is based on [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk) and is distributed under the **GNU General Public License v3.0 only (`GPL-3.0-only`)**. See [LICENSE](LICENSE) for full terms. Third-party components (including MiniRTC under `LGPL-3.0-only`, OpenFEC under `CeCILL-C`, `libvterm` under `MIT`, and `libssh2` under `BSD-3-Clause`) retain their respective licenses and are viewable offline inside **Settings → About**.
