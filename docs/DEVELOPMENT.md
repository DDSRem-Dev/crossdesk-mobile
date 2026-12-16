# Developer, Build & Maintenance Guide

This guide documents evergreen build, test, code-generation, signing, and upstream-sync workflows for **CrossDesk Mobile**.

---

## 1. Prerequisites

| Tool | Requirement | Used By |
| :--- | :--- | :--- |
| **Git** | With submodule support | All targets |
| **Xmake** | `3.1.1+` (`PATH` or `XMAKE_BIN`) | C++17 `uu_session`, Android native, iOS native, macOS Desktop |
| **Python 3** | `3.9+` with `setuptools` & `wheel` | Native build scripts, asset/preset/license generators |
| **CMake / Ninja / pkgconf** | Host build utilities | Native dependencies (MiniRTC, GLib, libyuv, etc.) |
| **JDK** | JDK 17+ (e.g., Android Studio JBR) | Android Gradle build |
| **Android SDK / NDK** | Platform `36.1`, Build Tools `36.0.0`, NDK `28.2.13676358` (r28c) | Android APK & JNI |
| **Xcode** | Xcode 16+ (macOS host) | iOS / iPadOS & macOS Desktop |

Initialize submodules once after cloning:

```sh
git submodule update --init --recursive
```

---

## 2. Shared C++17 Engine & Wire Tests

`xmake.lua` defaults to `CROSSDESK_BUILD_DESKTOP=false` and `CROSSDESK_BUILD_CLI=false` so mobile/engine iteration stays fast:

```sh
xmake f -m debug -y
xmake b uu_session_test && xmake run uu_session_test
```

To run the wire protocol test as well:

```sh
xmake b crossdesk_wire_test && xmake run crossdesk_wire_test
```

---

## 3. Building & Testing Each Platform

### Android (`apps/android`)

```sh
cd apps/android
./gradlew :app:assembleDebug
```

- **Debug APK**: `apps/android/app/build/outputs/apk/debug/app-debug.apk`
- **Install via ADB**: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
- **APK integrity & native tests**:
  ```sh
  python3 test/verify_apk.py app/build/outputs/apk/debug/app-debug.apk
  python3 test/run_native.py
  ```
- See [apps/android/README.md](../apps/android/README.md) for Release signing, MediaCodec details, and instrumentation testing.

### iOS / iPadOS (`apps/ios`)

Open `apps/ios/CrossDeskMobile.xcodeproj`, configure your signing team under **Signing & Capabilities**, or build from CLI:

```sh
# Signed device build
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -destination 'generic/platform=iOS' -allowProvisioningUpdates build

# Unsigned device build (CI / compile check)
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build

# Apple Silicon Simulator build (keep ad-hoc signing enabled for Keychain)
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- build
```

Install a signed build to a connected device:

```sh
xcrun devicectl device install app --device <UDID> <path-to-CrossDeskMobile.app>
```

See [apps/ios/README.md](../apps/ios/README.md) for Xcode Cloud, bundle validation, and App Store export steps.

### macOS Desktop Companion (`apps/desktop`)

```sh
xmake f -m release --CROSSDESK_BUILD_DESKTOP=true --target_minver=14.0 --USE_CUDA=false -y
xmake b macos_keyboard_capturer_test && xmake run macos_keyboard_capturer_test
xmake b crossdesk
```

Reset back to lightweight mobile mode afterwards:

```sh
xmake f -m debug --CROSSDESK_BUILD_DESKTOP=false -y
```

See [apps/desktop/MACOS_MAINTENANCE.md](../apps/desktop/MACOS_MAINTENANCE.md) for Apple Development signing and `.pkg` packaging.

---

## 4. Code & Asset Generation Scripts

| Script | Purpose | Outputs |
| :--- | :--- | :--- |
| `scripts/generate_uu_assets.py` | Generates crisp monochrome vector icons from parametric SVG definitions | Android `res/drawable/uu_ic_*.xml`, iOS `Assets.xcassets/uu_ic_*.imageset` |
| `scripts/generate_mobile_cursors.py` | Generates vector cursor bitmaps & hotspot tables | Android/iOS cursor assets |
| `scripts/generate_uu_embedded_data.py` | Generates embedded keyboard & platform default shortcut C++ tables | `libs/uu_session/src/uu_embedded_data.cpp` |
| `scripts/generate_uu_vk_presets.py` | Packs keyboard+mouse JSON presets into zlib 16-plan C++ blocks | `libs/uu_session/src/uu_vk_presets_data.cpp` |
| `localization/generate.py` | Generates offline localization tables from `localization/catalog.json` | Desktop header, Android `strings.xml` + `LocalizationKeys.java`, iOS `*.lproj/Localizable.strings` |
| `apps/android/scripts/generate_notices.py` | Generates Android offline license catalog & bundled `PRIVACY.md` | Android build intermediates (`:app:generateNotices`) |
| `apps/ios/scripts/generate_third_party_licenses.py` | Regenerates `ThirdPartyLicenses.json` from SHA-256 pinned archives | `apps/ios/CrossDeskMobile/Resources/ThirdPartyLicenses.json` |
| `scripts/version.py` | Displays or synchronizes client versions across targets | `gradle.properties`, `project.pbxproj`, `options.lua` |

---

## 5. Tag-Triggered Tri-Platform Release (`release.yml`)

Pushing any `v*` tag triggers [`.github/workflows/release.yml`](../.github/workflows/release.yml) to test and publish **macOS (`arm64` & `x64` `.pkg`)**, **Android (`arm64-v8a` `.apk`)**, and **iOS (`arm64` `.ipa` + `.zip`)** binaries along with `SHA256SUMS.txt` and auto-generated release notes:

```sh
# 1. Synchronize client versions across macOS Desktop, Android, and iOS
python3 scripts/version.py set client <X.Y.Z>
python3 scripts/version.py check client

# 2. Update CHANGELOG.md (optional; commits and upstream release-notes.json are also collected automatically)
# 3. Commit, tag, and push to trigger the tri-platform GitHub Release
git tag v<X.Y.Z>
git push origin main --tags
```

- **Automated ChangeLog**: `.github/scripts/generate_release_notes.py` merges the matching `CHANGELOG.md` entry, grouped Conventional Commits since the previous tag, upstream `apps/desktop/resources/release-notes.json`, and an artifacts table with SHA-256 digests.
- **Release Signing**:
  - **Android** (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, optional `ANDROID_KEY_PASSWORD`): An isolated no-checkout `sign-android` job **always** runs `zipalign -P 16` + `apksigner` and publishes a directly installable Release APK (`crossdesk-mobile-android-arm64-<version>.apk`, without an `-unsigned` label). When the free project keystore secrets are configured, it uses that persistent release certificate (enabling seamless in-place upgrades across releases); otherwise it automatically generates a free RSA-4096 PKCS12 keystore via `keytool` in CI.
  - **macOS** (`MACOS_APP_CERTIFICATE_P12_BASE64`, `MACOS_INSTALLER_CERTIFICATE_P12_BASE64`, `MACOS_P12_PASSWORD`, `APPLE_ID`, `APPLE_APP_SPECIFIC_PASSWORD`, `APPLE_TEAM_ID`): When configured, `.github/scripts/setup_macos_signing.sh` signs, notarizes, and staples both `arm64` and `x64` installers; otherwise ad-hoc signed `.pkg` installers are published cleanly.
- **Continuous Integration**: [`.github/workflows/ci.yml`](../.github/workflows/ci.yml) runs version checks, Markdown link checks, release-notes self-tests, `uu_session_test`, `crossdesk_wire_test`, and `macos_keyboard_capturer_test` on PRs and `main` pushes.

---

## 6. Upstream Synchronization & Submodule Notes

1. **Fetching Upstream Releases**:
   ```sh
   git fetch upstream --tags
   git diff --stat <previous-upstream-base>..<target-tag>
   ```
2. **Merge Strategy**:
   - Unmodified upstream files (`libs/wire/*`, `libs/controller/*`, `deps/thirdparty/slint/*`, untouched mobile input/localization files) can be checked out directly from the target tag.
   - Customized files (`MainActivity.java`, `NativeSession.java`, `ContentView.swift`, `RemoteSessionModel.swift`, `CrossDeskRTCBridge.mm`, `apps/desktop/src/platform/macos/input/keyboard/keyboard_capturer.cpp`) should be merged selectively so `UuSession`, adaptive Liquid Glass theming, and macOS Show Desktop remain intact.
   - Update client versions consistently (`gradle.properties`, `project.pbxproj`, `apps/desktop/xmake/options.lua`).
3. **`deps/submodules/minirtc` Boundary**:
   - Keep `deps/submodules/minirtc` clean of accidental parent-repo staging when local cross-compile workarounds (e.g., `CMAKE_DISABLE_FIND_PACKAGE_JPEG=ON` in `libyuv` for macOS-hosted Android/iOS builds) are active.
4. **Commit Convention**:
   - Use Conventional Commits (`feat(scope): ...`, `fix(scope): ...`, `docs: ...`, `chore(sync): ...`).
