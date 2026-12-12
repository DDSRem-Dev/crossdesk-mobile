# Changelog

All notable changes to **CrossDesk Mobile** (iOS, Android, and macOS Desktop Companion) are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and aligns release versions with upstream [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk).

## [Unreleased]

- Unified tag-triggered CI release pipeline (`.github/workflows/release.yml`) publishing **macOS (`arm64` / `x64`)**, **Android (`arm64-v8a`)**, and **iOS (`arm64`)** binaries with automatic release changelog and `SHA256SUMS.txt` generation.

## [1.7.10] - 2026-12-12

### Added — CrossDesk Mobile
- **Adaptive Liquid Glass UI (Follow System / Light / Dark)**: Added manual appearance switching (`跟随系统` / `明亮` / `暗黑`) in Settings on both iOS and Android, with full Light + Dark Micro-Aurora Liquid Glass styling across Home, Recent Devices, Settings, Announcements, Privacy, Licenses, File Transfer, and Keymap Plan Library while preserving high-contrast dark glass for in-session video HUD overlays.
- **Shared C++17 Session Engine (`libs/uu_session`)**: Unified cross-platform viewport math, 5-boolean gesture arbiter, canonical keymap translation, global `ReleaseLedger` anti-stuck-key ledger, macro engine, radial/grid folder `float32` geometry, and `uu_session_test` host regression suite.
- **490 Built-In Keyboard+Mouse Keymapping Presets**: Embedded 490 curated keyboard+mouse schemes in zlib-compressed 16-plan blocks (~307 KB), featuring Builtin/Custom tabs, 10 category filters, real-time name/alias search, 16:9 visual layout previews, 3D camera (`game_view_control`) support, and full visual Canvas/Macro/Folder editors.
- **Compact 5-Item Navigation Bar & Control Center**: Redesigned adaptive landscape/portrait 5-item bar (`操作` / `鼠标` / `键盘` / `桌面` / `窗口`), snap-to-edge floating ball, and nested control center drawer.
- **3-Tab Keyboard & Remote File Browser**: System IME with composition protection and Unicode grapheme-cluster diffing, customizable platform-aware shortcut grids, docked & draggable/resizable floating PC keyboards, and full-screen file transfer with CrossDesk `FileBrowser` remote PC directory browsing.
- **macOS Desktop Companion**: Maintained upstream macOS desktop with native Mission Control **Show Desktop** window spread (`CoreDockSendNotification`) and Apple Development signing support for stable TCC permissions.
- **Trilingual Documentation**: Added English (`README.md`), Simplified Chinese (`README_ZH.md`), and Japanese (`README_JA.md`) root READMEs alongside evergreen reference guides under `docs/`.

### Synced — Upstream CrossDesk `v1.7.10`
- **Pre-Connect View-Only Mode**: Added a **View-Only (`仅观看`)** toggle to the Home remote-desktop card and recent-device `…` menu, with an in-session *"当前处于仅观看模式"* status notice.
- **Upgraded 4-Action Clipboard Sheet**: Added *Paste from device*, *Send text* (with reliable completion ACK), *Paste to remote*, and *Copy to device* actions alongside local clipboard feedback.
- **Input & Viewport Enhancements**: Synced Linux Wayland mouse-wheel direction handling on iOS, *Pin the virtual mouse pointer (`固定虚拟鼠标指针`)* preference, Home scroll overscroll bounds, and recent-connection scrollbar gutter polish.
- **Desktop & Shared Wire/Controller**: Synced two-way drag-and-drop file transfer (`supports_file_drag_out`, `FileBrowser` drag-copy, macOS drop directory & window drag), Slint `1.19.1` timer destruction patch, and updated multi-language localization strings across iOS, Android, and macOS Desktop.

### Fixed
- **Viewport & Keyboard Ergonomics**: Added a 10% outer canvas safe zone, screen-touch cursor follow, rotation auto-refit, full 4-way arrow + OEM punctuation + Numpad Enter support on docked/floating PC keyboards, 120fps floating keyboard drag, and zero-gap iOS IME anchoring.
- **Safe-Area & Display Cutout Adaptation**: Adapted notch, Dynamic Island, and curved screen corners across full-screen modals and landscape overlays on iOS and Android, and resolved virtual keymap aspect-ratio distortion during portrait-to-landscape rotation.
