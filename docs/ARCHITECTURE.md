# CrossDesk Mobile — System Architecture & Repository Boundaries

This document defines the enduring architecture, module boundaries, upstream synchronization policy, and licensing rules of **CrossDesk Mobile**.

---

## 1. Core Architectural Principles

| Principle | Policy | Rationale |
| :--- | :--- | :--- |
| **Upstream Compatibility** | 100% wire-compatible with standard [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk) desktop hosts | Users can connect to unmodified Windows, macOS, and Linux CrossDesk hosts with zero custom host plugins. |
| **Shared C++17 Session Core** | All platform-independent session math & state machines live in `libs/uu_session` | Guarantees identical gesture, zoom, keymap, anti-stuck-key, macro, folder, and preset behavior on iOS and Android, backed by fast host-side C++ regression tests. |
| **Native Zero-Copy Media UI** | Android uses native Java Views + `MediaCodec -> Surface`; iOS uses SwiftUI/UIKit + `VideoToolbox -> AVSampleBufferDisplayLayer` | Delivers low latency, full hardware decoding, native Picture-in-Picture, and native OS input methods without WebView overhead. |
| **Minimal macOS Desktop Delta** | `apps/desktop` tracks upstream macOS desktop while retaining only native Mission Control Show Desktop and local Apple Development signing | Keeps macOS host compatibility effortless to sync with upstream releases while solving macOS Show Desktop and TCC permission persistence. |
| **Side-by-Side Installation** | Android `cn.crossdesk.mobile`, iOS `cn.crossdesk.mobile.ios`, display name `CrossDesk Mobile` | Allows testing and daily use alongside the official CrossDesk client without storage or bundle conflicts. |
| **Clean Asset & License Hygiene** | All session icons and cursors are generated from clean vector definitions (`scripts/generate_uu_assets.py`, `scripts/generate_mobile_cursors.py`); zero third-party brand marks in UI | Preserves full `GPL-3.0-only` / `LGPL-3.0-only` / `CeCILL-C` compliance and offline attribution. |

---

## 2. Four-Layer System Architecture

```mermaid
flowchart TD
    subgraph UI_Layer["Layer 4: Dual Native UI (Adaptive Liquid Glass)"]
        direction LR
        subgraph Android_App["Android (apps/android — Java 17 + Native Views)"]
            A_Shell["App Shell: MainActivity / Home / Recent / Settings / Announcements / Privacy / PiP & FGS"]
            A_Session["Session UI (UuSessionRootView, UuViewportCanvasView, UuNavAndControlCenter, UuKeyboardAndShortcutViews, UuVkOverlayAndEditors, UuFileTransferView)"]
        end
        subgraph iOS_App["iOS (apps/ios — SwiftUI + UIKit)"]
            I_Shell["App Shell: ContentView / Home / Recent / Settings / Announcements / Privacy / AVKit PiP"]
            I_Session["Session UI (UuSession/*: UuRemoteSessionView, UuViewportAndMouseView, UuNavAndControlCenterView, UuKeyboardAndShortcutsView, UuVkOverlayAndEditorsView, UuFileTransferView)"]
        end
    end

    subgraph Bridge_Layer["Layer 3: Native Platform Bridges"]
        A_JNI["Android JNI (apps/android/native/rtc_bridge.cpp, UuNativeEngine.java)"]
        I_ObjC["iOS ObjC++ (apps/ios/CrossDeskMobile/Bridge/CrossDeskRTCBridge.mm, UuSessionBridge.mm)"]
    end

    subgraph Shared_Core["Layer 2: Shared C++17 Session Engine (libs/uu_session)"]
        S_VP["UuViewport: 3 coordinate spaces, 10% safe zone, [0.8x, 6.0x] zoom, 8dp edge pan"]
        S_GA["UuGestureArbiter: 5-bool arbiter, touch/pointer modes, 60 deg two-finger classifier"]
        S_KL["UuKeymap & ReleaseLedger: canonical key names -> Windows VK, modifier locks, LIFO flush"]
        S_VK["UuVkEngine / UuMacroEngine / UuFolderEngine: 490 zlib presets, 3D camera, macros, radial/grid folders"]
        S_FB["UuRemoteFileBrowser: C++20 adapter over CrossDesk FileBrowser"]
    end

    subgraph Transport_Layer["Layer 1: CrossDesk Media & Wire Core"]
        Wire["libs/wire (crossdesk_wire): RemoteAction, Cursor, VideoSettings, DisplayResolution"]
        Ctrl["libs/controller: FileBrowser, DeviceTrust (Ed25519), DirectConnection"]
        MiniRTC["deps/submodules/minirtc: WSS signaling, libnice ICE/TURN, SRTP, MediaCodec/VideoToolbox/dav1d/Opus"]
    end

    A_Shell --> A_JNI
    A_Session --> A_JNI
    I_Shell --> I_ObjC
    I_Session --> I_ObjC

    A_JNI --> Shared_Core
    I_ObjC --> Shared_Core
    A_JNI --> Transport_Layer
    I_ObjC --> Transport_Layer

    Shared_Core --> Wire
    S_FB --> Ctrl
```

---

## 3. Repository Layout

```text
crossdesk-mobile/
├── README.md / README_ZH.md / README_JA.md   # Trilingual user-facing landing pages
├── CHANGELOG.md                              # Curated release changelog aligned with upstream
├── PRIVACY.md                                # Offline privacy policy bundled into mobile builds
├── LICENSE                                   # GNU GPL-3.0-only
├── xmake.lua                                 # Root Xmake build (CROSSDESK_BUILD_DESKTOP=false by default)
├── .github/
│   ├── workflows/
│   │   ├── ci.yml                            # PR/push verification (C++ tests, versions, docs, macOS keyboard test)
│   │   └── release.yml                       # Tag-triggered (v*) tri-platform release (macOS / Android / iOS)
│   ├── actions/ensure-xmake/                 # Minimum Xmake version check action
│   └── scripts/                              # Auto release notes generator & macOS Developer ID signing setup
├── deps/
│   ├── submodules/minirtc/                   # MiniRTC media/ICE/TLS submodule
│   └── thirdparty/slint/                     # Slint desktop UI dependency & patches (macOS Desktop)
├── libs/
│   ├── wire/                                 # CrossDesk wire protocol serialization & tests
│   ├── controller/                           # FileBrowser, Ed25519 device trust, DirectConnection
│   └── uu_session/                           # Shared C++17 session engine, 490 zlib presets & unit tests
├── apps/
│   ├── android/                              # Native Android client (cn.crossdesk.mobile)
│   ├── ios/                                  # Native iOS/iPadOS client (cn.crossdesk.mobile.ios)
│   └── desktop/                              # macOS Desktop companion (Show Desktop + Apple Dev signing)
├── localization/                             # 12-language catalog.json and offline resource generator
├── scripts/
│   ├── generate_mobile_cursors.py            # Vector cursor generator
│   ├── generate_uu_assets.py                 # Android VectorDrawable + iOS asset generator
│   ├── generate_uu_embedded_data.py          # Embedded keyboard/shortcut C++ table generator
│   ├── generate_uu_vk_presets.py             # Compressed 490 keymap preset C++ generator
│   └── version.py                            # Client version synchronization helper
└── docs/
    ├── ARCHITECTURE.md                       # This document
    ├── SESSION_ENGINE.md                     # C++17 shared engine technical reference
    ├── UI_AND_PROTOCOL.md                    # Liquid Glass UI, layout, IME & protocol mapping
    └── DEVELOPMENT.md                        # Build, test, signing, codegen & upstream sync guide
```

---

## 4. Reused Upstream Layers vs. Mobile-Enhanced Modules

| Domain | Strategy | Implementation |
| :--- | :--- | :--- |
| **Signaling, ICE/TURN, Direct IP, SRTP, TLS Trust** | Upstream reused | `deps/submodules/minirtc`, `libs/controller`, `NativeSession.java`, `CrossDeskRTCBridge.mm` |
| **Ed25519 Trusted Device Pairing & Credential Storage** | Upstream reused | `mobile_device_trust.cpp`, Android Keystore (`SecretStore`), iOS Keychain |
| **Home, Recent Devices, Presence, Thumbnails, Announcements, Updates** | Upstream logic + Liquid Glass adaptive UI | `MainActivity.java`, `ContentView.swift`, `LiquidGlass.java`, `LiquidGlassDesign.swift` |
| **Hardware Video Decode, Audio, Mic, PiP, Background Keepalive** | Upstream media pipeline wrapped by `UuSession` | `MediaCodec`/`VideoToolbox`, `AVAudioEngine`/`AudioPlayer`, `RemotePictureInPicture`, `RemoteSessionService` |
| **In-Session Viewport, Gestures, Virtual Mouse, 5-Item Nav, Control Center** | Replaced by shared C++17 engine + native session UI | `libs/uu_session` + Android `Uu*` / iOS `UuSession/*` |
| **3-Tab Keyboard, IME Diffing, Floating PC Keyboard, Custom Shortcuts** | Replaced by shared C++17 engine + native session UI | `UuKeyboardAndShortcutViews.java`, `UuKeyboardAndShortcutsView.swift` |
| **Virtual Keymapping, 490 Built-In Presets, Macros, Radial/Grid Folders** | Replaced by shared C++17 engine + visual editors | `uu_vk_engine.cpp`, `uu_vk_presets_data.cpp`, `UuVkOverlayAndEditors*` |
| **File Transfer & Remote PC Directory Browser** | Upstream `FileBrowser` bridged to full-screen mobile UI | `uu_remote_file_browser.cpp`, `UuFileTransferView*` |
| **macOS Desktop Show Desktop & Local Signing** | Minimal delta on upstream macOS desktop | `apps/desktop/src/platform/macos/input/keyboard/keyboard_capturer.cpp`, `apps/desktop/scripts/macos/` |

---

## 5. Upstream Sync & Compliance Rules

1. **Git Upstream Tracking**: Keep the `upstream` remote pointing at `https://github.com/kunkundi/crossdesk.git`. Shared wire/controller files and unmodified upstream mobile files can be checked out directly from upstream release tags; customized files (`MainActivity.java`, `ContentView.swift`, `RemoteSessionModel.swift`, `CrossDeskRTCBridge.mm`, `NativeSession.java`) are merged cleanly while preserving `UuSession`, Liquid Glass theming, and macOS Show Desktop deltas.
2. **Submodule Boundary (`deps/submodules/minirtc`)**: Do not blindly overwrite local cross-compile workarounds inside `deps/submodules/minirtc` (such as macOS host `libyuv` CMake JPEG detection disabling) when syncing parent-repo changes.
3. **Version Source of Truth**: Keep client release versions synchronized across:
   - `apps/android/gradle.properties` (`crossdeskVersionName`, `crossdeskVersionCode`)
   - `apps/ios/CrossDeskMobile.xcodeproj/project.pbxproj` (`MARKETING_VERSION`, `CURRENT_PROJECT_VERSION`)
   - `apps/desktop/xmake/options.lua` (`CROSSDESK_VERSION`)
4. **Open-Source Licensing**: Preserve [LICENSE](../LICENSE) (`GPL-3.0-only`), [PRIVACY.md](../PRIVACY.md), OpenFEC `CeCILL-C` notices, and per-platform third-party license catalogs (`apps/android/scripts/generate_notices.py`, `apps/ios/scripts/generate_third_party_licenses.py`).
