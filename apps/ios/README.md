# CrossDesk Mobile (iOS / iPadOS)

[Project Home](../../README.md) · [Architecture](../../docs/ARCHITECTURE.md) · [UI & Protocol](../../docs/UI_AND_PROTOCOL.md) · [Build & Signing](#build) · [Third-Party Licenses](#third-party-licenses)

Native iPhone and iPad remote desktop client built with SwiftUI, UIKit, Objective-C++, the shared C++17 session engine (`libs/uu_session`), and MiniRTC. There is no `WKWebView` or browser runtime. Requires **iOS / iPadOS 16.0 or newer** (`arm64` devices or Apple Silicon iOS Simulators).

The default bundle identifier in this repository is `cn.crossdesk.mobile.ios` (display name `CrossDesk Mobile`), enabling side-by-side installation with the official client. Version metadata lives in `apps/ios/CrossDeskMobile.xcodeproj/project.pbxproj` (`MARKETING_VERSION` and `CURRENT_PROJECT_VERSION`).

---

## Key Capabilities

- **Adaptive Liquid Glass UI (System / Light / Dark)**: Switch appearance live in **Settings → Appearance**. Home, Recent Devices, Settings, Announcements, Privacy, Licenses, File Transfer, and the Keymap Plan Library adapt seamlessly, while in-session video HUD overlays stay dark frosted glass for contrast.
- **Connection & View-Only Modes**: Supports official/self-hosted WSS signaling (9-digit ID) and LAN `IP:port` direct connections (requires Local Network permission). Toggle **View-Only** before connecting from the Home card header or the recent device `…` menu.
- **Shared C++17 Touch, Pointer & Peripheral Engine (`libs/uu_session`)**: Screen touch (with cursor follow), relative trackpad, native multi-touch/Apple Pencil, external hardware keyboard (`GCKeyboard`) & mouse/trackpad (`GCMouse`), 10% outer canvas safe zone, `0.8×–6.0×` pinch zoom with rotation auto-refit, Linux Wayland wheel alignment, and global `ReleaseLedger` stuck-key prevention.
- **Adaptive Layout & Compact 5-Item Navigation**: iPad supports full multitasking and two-column Home (`>= 900 pt`); iPhone supports auto-rotate or locked landscape sessions. In-session controls use the snap floating ball, compact 5-item bar (`操作 / 鼠标 / 键盘 / 桌面 / 窗口`), and control center drawer.
- **3-Tab Keyboard & Bidirectional Clipboard**: System IME (`UITextInput` sentinel with Unicode grapheme-cluster diffing to protect CJK composition and emoji), customizable platform-aware shortcut grids, docked & draggable/resizable floating PC keyboards, plus automatic clipboard sync and a 4-action manual clipboard sheet (up to 128 KiB UTF-8).
- **490 Built-In Keymapping Presets & Visual Editors**: 10-category searchable library with 16:9 visual layout previews, single/combo keys, 8-way joysticks, 3D camera control, macro timeline editor, radial/grid folders, and JSON import/export.
- **File Transfer & Remote PC Directory Browser**: Send photos/videos (`PHPickerViewController`) and files (`UIDocumentPickerViewController`), browse and download remote desktop files via CrossDesk's `FileBrowser` protocol, and export received files.
- **Trusted Devices, Privacy Screen & PiP**: Ed25519 device pairing stored in non-synchronizing device-only Keychain items; remote privacy screen toggle with stale/timeout warnings; native `AVPictureInPictureController` live video PiP (`audio` background mode using real remote playback only — no synthetic silent audio).

---

## Video Codecs

- **H.264**: Hardware VideoToolbox exclusively (OpenH264 is intentionally excluded and checked by `scripts/verify_native_build.py`).
- **H.265 (HEVC Main 8-bit 4:2:0)**: Advertised automatically when VideoToolbox reports hardware HEVC decode support.
- **AV1**: Hardware VideoToolbox NV12 decode on supported devices, with `dav1d` fallback on other devices and simulators; `SVT-AV1` for encoding support.
- **UPnP**: Disabled on iOS (matching Android); LAN direct, ICE/STUN, and TURN UDP/TCP remain active.
- Set `MINIRTC_ENABLE_AOM=true` only if you need optional `libaom` backends during development.

---

## Requirements

- **Xcode 16+** on macOS
- **Xmake 3.1.1+** on `PATH` (or via `XMAKE_BIN`)
- **CMake**, **pkgconf**, and **Python 3.9+** with `setuptools` and `wheel`
- An `arm64` iPhone/iPad running iOS 16+ or an Apple Silicon iOS Simulator

---

## Build

Initialize submodules from the repository root:

```sh
git submodule update --init --recursive
```

### Build in Xcode

1. Open `apps/ios/CrossDeskMobile.xcodeproj` and select the `CrossDeskMobile` target and scheme.
2. Under **Signing & Capabilities**, choose your Apple Development Team and a bundle identifier available to that team (default: `cn.crossdesk.mobile.ios`).
3. Connect an iPhone/iPad (with Developer Mode enabled) or choose an Apple Silicon Simulator, then build and run.

The build phase (`scripts/build_minirtc_ios.sh`) compiles MiniRTC, `crossdesk_wire`, `crossdesk_file_browser`, `crossdesk_mobile_trust`, and `uu_session` (linking `-lz`), merging them into `Vendor/<platform>/<config>/libCrossDeskMiniRTC.a` while packaging OpenSSL as a static framework with privacy resources. Device and simulator caches stay separated.

### Command-Line Builds (`xcodebuild`)

```sh
# Signed iOS device build
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -destination 'generic/platform=iOS' -allowProvisioningUpdates build

# Unsigned iOS device build (compile verification / CI)
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build

# Apple Silicon Simulator build (keep ad-hoc signing enabled so Keychain works)
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- build
```

Install a signed build onto a physical device:

```sh
xcrun devicectl device install app --device <UDID> <path-to-CrossDeskMobile.app>
```

> Keep ad-hoc signing enabled for Simulator runs (`CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=-`); disabling signing causes Keychain identity storage to fail with `-34018`.

---

## CI, Xcode Cloud & Bundle Verification

- [`.github/workflows/release.yml`](../../.github/workflows/release.yml): Triggered on `v*` tags to build and publish macOS, Android, and iOS binaries together in a single GitHub Release (with automatic ChangeLog & `SHA256SUMS.txt`). The iOS job uses minimum supported Xmake (`3.1.1`), validates the built bundle with `verify_app_bundle.py`, and packages unsigned arm64 `.ipa` + `.zip` artifacts (including dSYMs, `SourceMetadata.json`, and license notices).
- [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml): Runs version checks, doc link validation, and C++ unit tests on PRs and `main` pushes.
- **Xcode Cloud**: `ci_scripts/ci_post_clone.sh` installs host tools and initializes submodules; `ci_scripts/ci_pre_xcodebuild.sh` prebuilds native archives for `Archive - iOS` with heartbeat logging.
- **Local Bundle Validation**:
  ```sh
  python3 apps/ios/scripts/verify_app_bundle.py <path-to-CrossDeskMobile.app>
  ```
- **App Store Distribution Notes**: Update `CURRENT_PROJECT_VERSION` for each upload, configure your own `CrossDeskAppStoreID` in `Info.plist` if distributing a fork, and complete Apple's export-compliance determination (the app embeds OpenSSL and libsrtp).

---

## Privacy & Third-Party Licenses

- The bundled offline privacy policy lives at [PRIVACY.md](../../PRIVACY.md) and must be accepted before signaling or network access begins. Consent can be reviewed or withdrawn anytime in **Settings → Privacy → Privacy and Authorization**.
- `licenses/sources.json` pins SHA-256 verified source archives and review metadata for the iOS dependency set (CrossDesk `GPL-3.0-only`, MiniRTC `LGPL-3.0-only`, OpenFEC `CeCILL-C`, and bundled third-party notices). Regenerate `CrossDeskMobile/Resources/ThirdPartyLicenses.json` manually whenever dependencies change:

```sh
python3 apps/ios/scripts/generate_third_party_licenses.py --generate
```

- `SourceMetadata.json` is generated per build inside the app bundle (never modifying the working tree) and records the exact commit, MiniRTC revision, and recipe links displayed under **Settings → About**.
