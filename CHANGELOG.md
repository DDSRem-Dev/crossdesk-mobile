# Changelog

All notable changes to **CrossDesk Mobile** (iOS, Android, and macOS Desktop Companion) are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and aligns release versions with upstream [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk).

## [Unreleased]

- _No unreleased changes yet._

## [1.7.12] - 2026-12-15

### Synced — Upstream CrossDesk `v1.7.11` – `v1.7.12`
- **MiniRTC Submodule Upgrade (`8ab79fdb` → `ff248d37`)**: Faster direct ICE startup and recent-path reconnection, improved bulk pacing during file transfers on constrained links, VideoToolbox cadence stability, Android HEVC frame reordering & Surface recovery, Opus CELT music quality in system audio, and custom verification clock support for Roughtime.
- **Opt-In Two-Way Clipboard Text Sync (iOS & Android)**: Added session-scoped automatic bidirectional text clipboard sync (`双向自动同步文本剪贴板`, off by default; auto-disables on disconnect or in View-Only mode) integrated into the Liquid Glass Clipboard sheet alongside the 4 manual clipboard actions.
- **Windows Auto-Unlock & Credential Management (iOS & Android)**: Added Windows lock-screen unlock prompts on connect (`mobile_windows_unlock`) with saved lock-screen credentials, blank-account option, and direct *Edit connection password* / *Edit lock-screen password* actions in recent device menus.
- **Multi-File Transfer Queue & Remote File Browser (`mobile_file_browser`)**: Upgraded file picking to support multi-file selection, queued transfers, per-file failure retry (`SessionFiles` / `SessionTransfers`), and unified compatibility with the Liquid Glass file transfer & remote PC directory browser.
- **Session Input, Orientation & Display Controls**: Added portrait lock support (`RemoteOrientation` / `SessionOrientation`), virtual mouse follow-pointer mode (`虚拟鼠标按键跟随指针`), middle-click & drag on the virtual mouse, vertical scroll-wheel inversion (`翻转滚轮方向`), Huawei/Honor smart keyboard `Esc` compatibility, remote cursor rendering in View-Only mode, and per-controller independent display selection.
- **Unified 12-Language Theme Engine**: Synchronized upstream `ThemeMode` (`themeMode` preference with seamless migration from legacy keys) and full 12-language localization catalog (`localization/catalog.json`) while preserving CrossDesk Mobile's Adaptive Dark/Light Liquid Glass design system.
- **macOS Desktop Companion (`apps/desktop`)**: Synced DeskHub control retention & clipboard file/folder paste, per-device preferences (privacy screen, audio, fullscreen, lock-on-disconnect), Keep-Awake mode, multiple saved self-hosted signaling servers with isolated identities, optional Roughtime certificate verification, macOS black-screen & Mac↔Windows keyboard/IME/punctuation/keypad fixes, and verified macOS update rollback—while preserving native macOS Mission Control Show Desktop (`CoreDockSendNotification`) and Apple Development signing.

### Build & Tooling
- Synced `xmake.lua`, `apps/desktop/xmake/targets.lua`, and `scripts/version.py` with upstream `v1.7.12` (including `path_manager` target, `mobile_file_browser` / `mobile_windows_unlock` compilation on Android & iOS, and mobile-monorepo guards for absent `apps/cli` / `apps/mcp` in release version checks).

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
