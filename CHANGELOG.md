# Changelog

All notable changes to **CrossDesk Mobile** (iOS, Android, and macOS Desktop Companion) are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and aligns release versions with upstream [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk).

## [Unreleased]

- _No unreleased changes yet._

## [1.7.14.1] - 2027-01-01

### Added — Desktop Obsidian HUD Island, Complete-Hide Hotkey & Cross-Platform One-Click Remote Share
- **Desktop Obsidian Precision HUD Island (`stream_window.slint`)**:
  - Redesigned the floating remote-session control bar into a top-center dynamic HUD island with 17 unified `1.5px`-stroke vector icons: collapses into a live telemetry micro-pill (`ms · fps`) with `180ms` hover-expand debounce, `2.5s` idle dim, `2s` unpinned auto-collapse, Pin toggle, and magnetic center-snap dragging.
  - Added a 2×3 Bento Control Center + Quick Shortcuts popover, unified Obsidian dark display/quality/telemetry/disconnect/file-transfer panels, fullscreen multi-display switcher chip, and unified `#13161C` macOS/Windows stream titlebar chrome.
- **Complete-Hide Toolbar + Configurable Hotkey (`Ctrl+Alt+B` / macOS `Control+Option+B`)**:
  - Added `Action::ToggleControlBar` to Desktop local shortcuts (`Settings → Shortcuts`) and a "Hide toolbar completely" action inside the HUD Control Center.
  - Completely hiding the HUD clears its click hit-test bounds and shows a 2.5s anti-trap toast displaying the active shortcut; pressing the shortcut toggles directly between completely hidden and the expanded HUD island (per-session state).
- **One-Click Remote Share, QR Code Scan & Temporary Server Routing (Desktop + iOS + Android)**:
  - Introduced unified cross-platform share links (`crossdesk://connect?v=1&p=<Base64URL>`) with readable share cards and built-in QR code generation (zero-dependency ISO/IEC 18004 C++ QR encoder on Desktop, CoreImage on iOS, ZXing on Android).
  - Added Desktop one-click local/device sharing (with password inclusion toggle and one-click one-time temporary password issuance), one-click import modal, paste auto-detection, and foreground clipboard banner across all 3 platforms.
  - Added live camera QR scanning + photo library QR decoding on iOS & Android and `crossdesk://` URL scheme / deep-link handling.
  - When importing a share from a different signaling server, users can choose **"Connect temporarily (auto-restore original server on disconnect)"** or **"Save server & switch"**.
- **Mobile Multi-Server Saved List (iOS & Android)**:
  - Upgraded Mobile "Network & Server" settings to match Desktop's multi-server list, automatically migrating existing custom server configs and supporting 1-tap switching between Official and multiple saved self-hosted nodes.

### Improved — Auto-Keyboard for Terminal / TUI CLIs & Mobile QA Parity
- **Terminal / TUI Auto-Keyboard (`text_focus`)**: Improved macOS, Windows, and Linux `text_focus` detection and `CaretBlinkDetector` block/underline cursor handling so tapping terminal/CLI inputs (e.g. Warp, Claude Code, `agy`) reliably triggers the mobile keyboard.
- **Android & iOS UI/UX Polish**:
  - Fixed Android 11/12 fullscreen `Dialog` black status bars across SSH Host Editor, Terminal Workbench, and SFTP Browser; centered wide tablet/landscape editors; fixed inverted primary/secondary buttons in terminal dialogs; added clear 3-column labels and spacing for `-L` port forwarding; unified `SSH 直连` password fields/eye toggles and footnotes; guarded SFTP/Port Forwarding buttons when disconnected; and synced matching improvements + higher contrast `inkTertiary` tokens to iOS.

### Fixed
- **Android 11/12 Instant Crash on Opening SSH / Terminal Dialogs**: Guarded `Window.getInsetsController()` calls until `Dialog.show()` installs `DecorView` in `UuTerminalOverlayView` and `SshHostEditorDialog`.
- **Mobile IME Dismissal Loop**: Fixed Android and iOS soft keyboard re-summon loop so dismissing the IME during remote sessions stays reliably closed.

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.14.1` (`android_build=25`, `ios_build=26`, base semantic version `1.7.14`, artifact version `v1.7.14-1-<date>`).
- Added `remote_share_test` to `apps/desktop/xmake/targets.lua` and `.github/workflows/ci.yml`.

## [1.7.14] - 2026-12-31

### Added — Upstream v1.7.14 & v1.7.14-1 Sync (All 5 Platforms + MiniRTC `6b7ea04c`)
- **Standalone File Transfer, Wake-on-LAN & Remote Power Controls**:
  - Added standalone file transfer entry on Desktop cards & DeskHub (with transfer rate, ETA, queued-file count, and direct clipboard attachment paste), Wake-on-LAN across Desktop, iOS, and Android, and Desktop remote reboot/shutdown for authorized Windows & Linux hosts.
  - Updated `deps/submodules/minirtc` (`c2119825` → `6b7ea04c`) for improved file transfer pacing and recovery after network stalls.
- **Follow-Screen Resolution, Remote DPI Scaling & Virtual Displays**:
  - Added Remote DPI scaling selector, Windows VDD virtual display driver (without UAC elevation prompts on window matching in `v1.7.14-1`), Linux EVDI virtual display support, draggable multi-display tabs, customizable desktop shortcuts (`Ctrl+Alt+H`, `Ctrl+Alt+C`, privacy unlock), per-device cursor modes, stereo system audio, and automatic virtual microphone input switching.
  - Wired **Follow Device Screen («跟随本机屏幕»)**, **Remote DPI Scale**, and host **Fixed Display** locking directly into both iOS (`UuNavAndControlCenterView`) and Android (`UuNavAndControlCenter` / `UuSessionRootView`) control centers.
- **Mobile Tap-to-Auto-Keyboard, Cutout Support & Usability Defaults**:
  - Connected `MobileFocusTap` (`ControlType::text_focus = 24`) across `uu_session_facade.cpp`, iOS `CrossDeskRTCBridge.mm`, and Android `rtc_bridge.cpp` so tapping remote editable text fields automatically opens the `UuSession` IME keyboard (configurable in Settings and Control Center).
  - Enabled two-way mobile text clipboard sync by default, persisted mobile mute state and floating orb placement, and added Android display cutout extension (`EDGE_VIDEO`), mouse-back-as-right-click, and optional full-screen mouse capture (default OFF per `v1.7.14-1`).
- **14-Language Localization Parity (Added Arabic `ar`)**:
  - Expanded Desktop (`ui_localization.h` — all 70 custom terminal/SSH arrays), iOS (all 15 `.lproj/Localizable.strings`, 629 keys each), and Android (all 14 `values*/strings.xml`, 806 strings each) to full 14-language coverage including Arabic (`العربية`).

### Improved — Terminal HiDPI Rendering & Comprehensive Cross-Platform Audit
- **HiDPI Terminal Rendering & UI Polish**: Completed cross-platform terminal/UI audit improvements including crisp HiDPI pixel rendering, consistent interaction polish across Desktop/iOS/Android, and full multi-language coverage for every custom terminal/SSH surface.
- **Protocol Safety & Fork Preservation**: Moved custom `ControlType::terminal_signal` to `200` to avoid wire enum collision with upstream `text_focus (24)` and virtual display actions (`25`–`26`), while keeping all fork customizations intact (self-hosted `DDSRem-Dev/crossdesk-mobile` built-in updaters, Dual-Mode Zero-SSH P2P + SSH Remote Terminal, Glacier Mist mobile UI, and persistent signing configs).

### Fixed — Mobile Viewport Zoom Stability & Pinch-to-Pan Continuation
- **Preserved Zoom Across Adaptive Video Resizes**: Stopped adaptive resolution changes (same display, different stream dimensions from remote bitrate/load adaptation) from silently resetting user viewport zoom (`uu_viewport.cpp`) back to `1.0x` after idle periods; explicit monitor switches still cleanly re-fit.
- **Seamless 2-Finger Pinch → 1-Finger Pan Continuation**: Fixed `uu_gesture_arbiter.cpp` so lifting one finger after a two-finger pinch/scroll while zoomed in seamlessly transitions into one-finger viewport panning instead of dropping the remaining finger signal.
- **Stop Retrying Rejected Saved Passwords**: Synced upstream fix (#1293) preventing repeated auto-login loops when a saved host password is rejected.

### Build & Metadata
- Synchronized client versions to `1.7.14` and monotonically incremented mobile build numbers (`android_build=24`, `ios_build=25`).

## [1.7.13.9] - 2026-12-24

### Added — Cross-Platform Default Shell Selection & Terminal Workbench Overhaul
- **OS-Detected Host Shells & Windows PowerShell Auto-Preference**: Added system-detected host shell selection in Desktop Settings (gated on `Allow Zero-SSH remote terminal`) and per-host shell override in SSH Host Editors across Desktop, iOS, and Android, automatically preferring `pwsh` / `powershell.exe` on Windows hosts instead of legacy `cmd.exe`.
- **Redesigned Desktop Terminal Workbench**: Added centered Quick Launchpad (`user@host:port` / `ssh -p ...` instant connect + `~/.ssh/config` import), smooth collapsible right tool drawers (Hosts, SFTP with tracked progress/cancel/rename, `-L` Port Forwarding, Snippets, P2P Sessions), live OSC 7 CWD & grid status bar, right-click canvas/tab context menus, and keyboard shortcuts.
- **Holistic Mobile Terminal Engine Upgrade (iOS & Android)**: Upgraded native canvas renderers (CoreText glyph-batched rendering on iOS, Choreographer-coalesced Canvas on Android) with 2FA / keyboard-interactive OTP dialogs, ProxyJump TOFU verification, interactive long-press word/URL selection (opening unwrapped URLs in-app), hold/scrub 4-way arrow cluster, and tracked SFTP upload/download cancellation.

### Changed — 3-Platform SSH/Terminal UI Deduplication & Global Theme Alignment
- **Global Theme Sync Across All 3 Clients**: Removed the separate canvas light/dark toggle across Desktop, iOS, and Android so terminal chrome and ANSI-16 palettes seamlessly follow the app's global Light / Dark / System appearance.
- **Streamlined Single-Entry Controls**: Deduplicated redundant buttons/menus across Desktop (`main_window.slint`, `terminal_window.slint`), iOS (`ContentView.swift`, `UuTerminalSessionView.swift`, `UuNavAndControlCenterView.swift`), and Android (`MainActivity.java`, `UuTerminalOverlayView.java`, `UuNavAndControlCenter.java`) — consolidating linked-device routing toggles into a single 3-way segmented control (`优先 P2P` / `仅 P2P` / `优先 SSH`), simplifying Mobile Connect `SSH 直连` into minimal one-shot quick connect, unifying iOS `返回终端` floating pill across all 3 tabs (iPhone & iPad), and keeping P2P row deletion strictly to swipe-to-delete with confirmation on iOS.

### Fixed — Windows ConPTY Scrollback, Resize Sync, iOS Stutter & Light-Mode Contrast
- **Windows ConPTY Scrollback & Mobile Viewport Sync**: Preserved non-blank primary-screen rows into `libvterm` scrollback on `CSI 2 J`, `CSI H + CSI 0 J`, and `CSI N S` (`N >= rows`), guarded against spurious ConPTY `CSI 3 J` wipes during the post-`ResizePseudoConsole` window (e.g. mobile keyboard open/close), increased P2P attach scrollback hydration up to 500 lines, and fixed dropped initial `Resize` frames before `OpenAck` / `HydrateAck` (and SSH handshake pre-resize) so Windows ConPTY immediately matches mobile viewport dimensions.
- **VT Mouse Wheel Support (`libvterm` Buttons 4/5)**: Exported `mouse_mode` in `CdTermGridHeader` across iOS, Android, and Desktop and wired vertical scroll gestures/wheel to `libvterm` buttons `4`/`5` (fixing Desktop's previous `64`/`65` values dropped by `libvterm`) for TUIs such as Codex, Claude Code, vim, tmux, and less.
- **iOS 120fps Terminal Smoothness & Blank Canvas Fix**: Eliminated 6–30 Hz background SwiftUI body invalidations behind the full-screen terminal via `NSCache` thumbnails and visibility/equality guards in `RemoteSessionModel`, fixed CoreText baseline transform (`CTFontDrawGlyphs` Y-axis matrix) that caused blank ASCII rendering, and switched iOS pan/momentum scroll updates to synchronous `MainActor` execution.
- **Mobile Light-Mode Contrast & HUD Placement**: Moved the `历史回滚` pill to bottom-center across all 3 platforms so top history rows are never obscured, and replaced translucent light-glass white-on-white HUD pills/banners/overlays/buttons on iOS and Android with high-contrast adaptive surfaces.

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.9` (`android_build=23`, `ios_build=24`, base semantic version `1.7.13`, artifact version `v1.7.13-9-<date>`).

## [1.7.13.8] - 2026-12-23

### Fixed — Desktop Zero-SSH P2P Remote Terminal Connection & Headless Mode
- **Missing `kTerminalStream` on Desktop ID Viewer Peer**: Registered `MiniRtcAddDataStream(props->peer_, kTerminalStream, true)` in `apps/desktop/src/gui/runtime/connection_runtime.cpp`, resolving the issue where Desktop-to-Desktop P2P terminal tabs hung indefinitely on `正在建立终端连接... Zero-SSH · P2P` because outbound `Opcode::OpenReq` frames had no registered terminal data channel.
- **Prevented Unexpected Remote Desktop Window Popup in Headless Terminal Mode**: Preserved `stream_window_open_ = false` and muted remote audio inside `ConnectTo()` when `mode.terminal_only` is active (including across password prompts and retry reconnects), prevented DeskHub wall mode and video callbacks from hijacking or decoding video for headless terminal sessions, paused the terminal connect timeout while awaiting user password entry, and wired `ShowStreamWindow()` to seamlessly upgrade an existing headless P2P tunnel to full remote desktop when requested later.
- **Windows & Linux Terminal Window Icon**: Added `icon: @image-url("../../../resources/linux/crossdesk_256x256.png")` to `TerminalWindow` (`terminal_window.slint`) and wired Windows multi-DPI `ConfigureWindowsWindowIcons(hwnd)` in `TerminalWindowController::ApplyNativeChrome()` so the secondary terminal window displays the proper CrossDesk icon in the Windows titlebar and taskbar.

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.8` (`android_build=22`, `ios_build=23`, base semantic version `1.7.13`, artifact version `v1.7.13-8-<date>`).

## [1.7.13.7] - 2026-12-22

### Added — Remote P2P Persistent Session Deletion (All 5 Platforms)
- **Core C++17 & C ABI (`libs/ssh_terminal`)**: Added `TerminalSessionManager::TerminateRemoteP2pSession(uint16_t)` and `cd_term_terminate_p2p_session` to cleanly terminate remote persistent host PTYs (`Opcode::Close`), close matching local tabs, and refresh cached session state, backed by unit tests.
- **iOS & Android Mobile**: Added per-row delete buttons (plus iOS swipe-to-delete) and one-tap **「清理未打开的后台会话」** bulk cleanup inside the Remote P2P Persistent Sessions sheet/dialog, with `[已打开]` badges distinguishing active vs. detached background shells.
- **Desktop Companion (macOS / Windows / Linux)**: Added per-row delete (`✕`) and bulk detached-session cleanup inside the `P2P 会话` drawer.

### Redesigned — Official-Aligned Desktop Terminal Window
- **Native Official Visual Parity**: Rebuilt `TerminalWindow` (`apps/desktop/src/gui/ui/terminal_window.slint`) using official CrossDesk `WorkbenchStyle`, `WorkbenchCard`, `WorkbenchButton`, `RoundedLineEdit`, `SettingsDialog`, `SettingsGroup`, `SettingsToggleRow`, `SurfaceSeparator`, and `DrawerScrollView` components with bundled Font Awesome icons (`fa_solid_900_ttf`).
- **Native Titlebar & Theme Synchronization**: Wired `TerminalWindowController` to apply macOS `ConfigureOpaqueWindowChrome` / Windows `ConfigureWindowsNativeTitlebar` and follow the main window's Light/Dark theme automatically, while preserving a dedicated 1-click **暗底 / 浅底** terminal canvas toggle.
- **Zero Horizontal Clipping & Modal Host Editor**: Replaced horizontal-scrolling sidebar forms with properly constrained drawers (`horizontal-scrollbar-policy: always-off`, `content-width: self.visible-width`) and a centered 500px official `SettingsDialog` SSH Host Editor modal.

### Fixed
- **Desktop Settings Overlap & i18n**: Fixed Security `SettingsGroup` row count (`rows: 6 + ...` → `7 + ...`) in `main_window.slint` so `系统权限` no longer collides with `本地存储`; localized all desktop terminal strings across Chinese, Japanese, and English.
- **Mobile & Desktop Deleted P2P Session Persistence Race**: Fixed an async dispatch + immediate headless `terminalOnly` disconnect race on iOS/Android/Desktop where `Opcode::Close` was dropped before flushing over MiniRTC SCTP. iOS now dispatches `sendP2pFrame` synchronously on `MainActor`, keeps the headless tunnel open while managing sessions, and waits for host `Opcode::ListResp` confirmation (with safe fallback timeout) before disconnecting; Android and Desktop similarly defer headless teardown until `Opcode::Close` flushes and fix Android's `"p2p"` track string matching.

### Documentation
- **3-Language README Overhaul**: Rewrote [README.md](README.md), [README_ZH.md](README_ZH.md), and [README_JA.md](README_JA.md) to comprehensively document all 5 platforms, Dual-Mode Remote Terminal, Glacier Mist 3-Tab & 16:9 Previews, Landscape Peripheral Rail, 490 Keymap Presets, Self-Hosted Ed25519 Auto-Update, and Persistent Signing.

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.7` (`android_build=21`, `ios_build=22`, base semantic version `1.7.13`, artifact version `v1.7.13-7-<date>`).

## [1.7.13.6] - 2026-12-22

### Added — 5-Platform Dual-Mode Remote Terminal (Zero-SSH P2P + Standard SSHv2)
- **Decoupled Host Terminal & Smart Channel Routing**:
  - **1-Tap Direct Host Terminal (`>_`)**: Every CrossDesk host row/card on iOS, Android, and Desktop now exposes a direct `>_` terminal button that opens a **headless (terminal-only) P2P tunnel** with zero video overhead—no need to open the remote desktop first.
  - **Unified Host & Connect Flow**: Tab 1 (`设备`) unifies desktop and pure-terminal hosts under `全部｜桌面｜纯终端`; Tab 2 (`连接`) separates **CrossDesk 主机** (`远程控制｜仅观看｜终端`) from **SSH 直连** (`user@host:port`).
  - **Smart Channel Policy**: Defaults to Zero-SSH persistent P2P (0ms reuse when desktop is connected), automatically falls back to a host's configured SSH channel when P2P is unreachable or disabled, supports a per-host **优先走 SSH** toggle, and lets users seamlessly upgrade a headless terminal session into full remote desktop or open a cross-channel tab from the terminal menu.
- **Track A — Standard Direct / ProxyJump SSHv2 Engine (`libssh2 1.11.1` + `libvterm 0.3.3`)**:
  - Full TrueColor / CJK / 10,000-line scrollback / OSC 52 VT100/xterm emulation shared via C++17 (`libs/ssh_terminal`), statically vendored across all 5 platforms.
  - Supports Password, PEM Private Key (+ passphrase), and Keyboard-Interactive (2FA), strict **TOFU SHA-256** host-key pinning & MITM change warning, standalone `TestConnection()`, multi-hop **ProxyJump**, dynamic live Local `-L` Port Forwarding, full **SFTP** file browsing/upload/download/mkdir/rename/remove, and OS-encrypted secret vaults (iOS/macOS Keychain, AndroidKeyStore AES-256-GCM, Windows CredMan+DPAPI, Linux libsecret).
  - Mobile terminal features a docked Glacier Mist **Extra-Key Bar** (`Esc`, `Tab`, sticky/locked `Ctrl`/`Alt`, arrows, symbols, `Shift+Enter`, Bracketed Paste, `^C`/`^D`, Snippets) and pinch-to-zoom font scaling.
- **Track B — Zero-SSH Persistent P2P Remote PTY (`libs/host_pty`)**:
  - Runs over CrossDesk's encrypted MiniRTC `kTerminalStream` (`'XT'` v1 binary framing) with 256 KiB credit-window flow control and 0ms out-of-band `SIGINT`/`SIGTERM`/`SIGHUP` on `kControlStream`.
  - Host persistent PTY multiplexer (`forkpty` on macOS/Linux, ConPTY on Windows) survives network disconnects with 256 KiB sliding delta ring + server-side VT ANSI snapshot zero-garble hydration, guarded by the Desktop Security setting `允许免 SSH 远程终端` (`allow_remote_terminal`, strictly blocked in `view_only`).
- **Desktop Minimal-Invasion Terminal Window**: Preserves the upstream desktop layout while adding a top-bar `终端` entry, recent-card `>_` action, stream toolbar terminal button, and standalone multi-tab Slint `TerminalWindow`.

### Improved — Mobile Typography, Update Modal & 5-Platform Packaging Parity
- **Mobile Multi-Font Hierarchy & Fixes**: Added bundled `Plus Jakarta Sans` + `JetBrains Mono` typography across iOS and Android, fixed the update dialog release URL overflow, and restored crisp high-contrast styling on the iOS connected-server status pill.
- **5-Platform CI & Release Restoration (macOS / Windows / Linux / Android / iOS)**:
  - Restored Windows (`x64` & `x86` NSIS `.exe` + portable `.zip`) and Linux (`amd64` & `arm64` standard & Xfce virtual-desktop `.deb`) desktop sources, packaging scripts, and Release CI workflows.
  - Signed all 8 desktop auto-update targets—including `linux-amd64-virtual-desktop-xfce` and `linux-arm64-virtual-desktop-xfce`—with Ed25519 update envelopes in `version.json`.
  - Updated desktop About repository/build URLs to `DDSRem-Dev/crossdesk-mobile` and embedded `libvterm` (MIT) and `libssh2` (BSD-3-Clause) third-party licenses.

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.6` (`android_build=20`, `ios_build=21`, base semantic version `1.7.13`, artifact version `v1.7.13-6-<date>`).

## [1.7.13.5] - 2026-12-22

### Added & Redesigned — Mobile Main UI & Remote Screen Previews (iOS & Android)
- **Zero-Duplication Glacier Mist 3-Tab Shell**: Refactored iOS and Android home and settings flows into a clean 3-tab floating Liquid Glass pill dock (`设备`｜`连接`｜`我的`) that automatically adapts to a frosted left sidebar on tablets / wide screens (`>= 820pt/dp`), eliminating redundant buttons and menus while keeping all remote-session UI untouched.
- **16:9 Remote Screen Previews in Both List & Card Views**:
  - Default **Compact Device List** embeds a crisp `76×44` (16:9) live-saved remote desktop thumbnail with a corner OS emblem (falling back smoothly to Glacier Mist platform gradient + OS icon when no thumbnail is saved), plus instant search, `全部 / 在线 / ★ 收藏 / 自定义分组` filter pills, persisted favorites sorting (`Favorite+Online > Favorite+Offline > Online > Offline`), and native swipe/overflow actions.
  - One-tap toggle (`⊞ / ☰`) switches to refined **2-Column 16:9 Preview Cards** with floating translucent top-left presence capsules; offline devices gently desaturate and dim their previews so online status is legible at a glance.
- **Pure Quick Connect & 4-Category Settings Hub**: Dedicated `连接` tab with `远程控制 | 仅观看` mode switch, 3-3-3 auto-formatted ID/IP/domain input + inline `粘贴`, optional inline password, and `保存密码到本机`; streamlined `我的` tab with compact local ID copy card, single inline `自动 | 浅色 | 深色` appearance selector, and 4 non-overlapping sub-pages (`操控与画面`、`网络与服务器`、`隐私与安全`、`关于与更新`).

### Synced — Upstream CrossDesk `v1.7.13-4`
- **MiniRTC Submodule Upgrade (`0de9096e` → `c2119825`)**:
  - Adaptive audio playout, shared file transfer pacing, improved video frame recovery & fallback RTX, idle desktop sharpening across codecs (HEVC/AV1/H264), multi-exit ICE checks, Apple socket address lengths, weak-network DTLS recovery, signaling server identity verification, and async log draining on shutdown.
- **Manual Video Adaptation Preference (`画面偏好`: `帧率优先` / `画质优先` / `平衡`)**: Restored across macOS Desktop, Android, and iOS—including per-device settings and live switching inside both the standard controls and our custom UU Control Center Display drawer.
- **Per-Device Remembered Microphone Sharing (`#1218`)**: Automatically remembers and restores microphone sharing per remote device across Desktop, Android, and iOS sessions when permission is already granted.
- **Input, Session & Platform Fixes**:
  - Preserves precise trackpad scrolling on iOS/iPadOS (`#1219`) and held Backspace/Delete key repeat on iPad hardware keyboards (`#1209`).
  - Preserves physical keys and dead keys in macOS desktop window input (`#1214`), hides stale frames and times out unresponsive desktop sessions (`#1127`), recovers desktop sessions after direct ICE consent expires (`#1190`), limits concurrent incoming file transfers with rejection reporting, and clamps remote mouse wheel steps per action.
- **macOS Desktop Baseline & Custom Features Preserved**: macOS desktop UI remains aligned cleanly with upstream `v1.7.13-4` (plus our self-hosted `DDSRem-Dev/crossdesk-mobile` updater, Ed25519 verification, and native macOS Show Desktop `CoreDockSendNotification`), alongside all mobile custom enhancements (Glacier Mist theme, 490 keymap presets, landscape left toolbar + right peripheral rail, persistent Android & macOS signing).

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.5` (`android_build=19`, `ios_build=20`, base semantic version `1.7.13`, artifact version `v1.7.13-5-<date>`).
- Updated `apps/desktop/resources/release-notes.json` with upstream `1.7.13-4` release notes.

## [1.7.13.4] - 2026-12-20

### Synced — Upstream CrossDesk `v1.7.13-3`
- **MiniRTC Submodule Upgrade (`08d63398` → `0de9096e`)**:
  - **Resolution Upgrade Stability & Desktop Video Floors (`#1184`)**: Prevents sudden frame-rate drops when raising resolution while scrolling pages or dragging windows; verifies bandwidth can sustain both higher resolution and smooth frame rate before stepping up, and applies a 540-pixel minimum short edge with medium quality floor for interactive desktop sessions (`PreviewSubscriptions::ApplyVideoMinimums`).
  - **High-Latency & Burst-Loss Video Recovery**: Adapts NACK retransmission, FEC redundancy, playout timing, and paced sending to network latency and packet loss so continuous loss no longer freezes video for extended periods, and re-probes direct-session bandwidth cleanly on recovery.
  - **Non-Blocking Logging**: Prevents paused Windows console output from blocking MiniRTC and desktop UI/connection callbacks (`rd_log.cpp`).
- **Resumable Desktop In-App Updates & Retry Progress (macOS Companion)**:
  - **Chunk-Level Resume Across Interruptions**: Persists completed 1 MiB download parts in `package_download.cpp` (`.parts` progress map via `private_file`) so temporary disconnections resume cleanly instead of restarting from 0%, with single-connection fallback on repeated range failures and explicit 3xx redirect body handling for GitHub Releases CDN redirects.
  - **Verification & Countdown UI**: Adds `Verifying` (`正在校验更新…`), `WaitingToRetry` (`等待自动重试` + live countdown), manual `重试更新` action, and updated multi-language localization across `gui_application.cpp`, `main_window.slint`, `update_controller.cpp`, and `localization/catalog.json`—while keeping all `DDSRem-Dev/crossdesk-mobile` GitHub Releases URLs, HTTPS redirect support, and embedded Ed25519 public key verification intact.
- **Custom Features Preserved**: Full Glacier Mist Liquid Glass design system, adaptive Light/Dark/System theme switching, 490 built-in keymap presets, landscape left toolbar + right peripheral rail (`关闭` / `仅滚轮` / `外设条` / 微把手), native macOS Show Desktop (`CoreDockSendNotification`), persistent Android & macOS signing, and self-hosted GitHub built-in updates (`DDSRem-Dev/crossdesk-mobile`).

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.4` (`android_build=18`, `ios_build=19`, base semantic version `1.7.13`, artifact version `v1.7.13-4-<date>`).
- Updated `apps/desktop/resources/release-notes.json` with upstream `1.7.13-3` release notes.

## [1.7.13.3] - 2026-12-19

### Synced — Upstream CrossDesk `v1.7.13-2`
- **MiniRTC Submodule Upgrade (`ba4208ab` → `08d63398`)**:
  - **Multi-Exit ICE & Apple Network Compatibility (`#1168`)**: Alternates direct ICE paths across multi-exit IPv4 networks and fixes `libnice` socket address length initialization on macOS and iOS.
  - **Desktop Video Quality, Codec Recovery & Hardware Acceleration (`#1141`)**: Improves HEVC sharpness during continuous scrolling and brief pauses, adds detail recovery on low-cadence/static desktops, fixes NVIDIA NVDEC resolution-change freezes, improves Intel Quick Sync QP / bitrate adaptation and burst-loss recovery, and enables hardware & SVT-AV1 temporal-layer / codec selection.
- **macOS Desktop Companion (`apps/desktop`)**:
  - **Transient `Caps Lock` Input-Source Filtering (`#1155`)**: Defers brief hardware `Caps Lock` taps used to switch macOS input sources so remote Windows/Linux `Caps Lock` no longer toggles accidentally, while preserving immediate explicit `Caps Lock` toggling and native macOS Mission Control Show Desktop (`CoreDockSendNotification`).
  - **Sharper Enlarged Video, Decoded FPS & Multi-Viewer Capture (`#1172`)**: Improves text contrast when enlarging remote video in `metal_video_renderer.mm`, moves desktop frame copies outside the presentation lock, adapts shared screen capture cadence to active viewer demand, and reports decoded FPS (with target FPS tooltip) in the desktop Network Status panel.
  - **Clipboard File Size Verification & Display Resolution Verification (`#1145`, `#1160`)**: Verifies transferred clipboard file sizes on completion before marking transfers finished, validates display resolution changes before acknowledging them (with rollback), and improves multi-monitor DPI window fitting (`#1144`) and localization (`localization/catalog.json`).
- **iOS & iPadOS (`apps/ios`)**:
  - **Full-Screen Document Picker on iPadOS (`#1136`)**: Presents `UIDocumentPickerViewController` via `.fullScreenCover` in both upstream `RemoteSessionView` and custom UU Session `UuFileTransferView` to restore reliable "Open" taps on iPadOS.
  - **Keyboard Lift, Pointer Panning & iPad Keyboard Fit (`#1164`, `#1135`)**: Synced upstream `RemoteTouchInputView`, `RemoteMouseInput`, and `RemoteSessionView` keyboard lifting, pointer edge-panning at 1× fit, and spacious iPad single-page computer keyboard layout.
- **Android (`apps/android`)**:
  - **Hardware Mouse Click-Through Protection (`#1140`)**: Added `ACTION_BUTTON_PRESS` / `ACTION_BUTTON_RELEASE` generic-motion consumption on both upstream `SessionControls` and custom UU Session `UuNavAndControlCenter` (floating ball, primary toolbar, Control Center drawer, scrim, and landscape right peripheral rail) so external mouse clicks on floating controls never bleed through to the remote desktop.
- **Custom Features Preserved**: Full Glacier Mist Liquid Glass design system, Light/Dark/System theme switching, 490 built-in keymap presets, landscape left toolbar + right peripheral rail (`关闭` / `仅滚轮` / `外设条` / 微把手), native macOS Show Desktop, persistent Android & macOS signing, and self-hosted GitHub built-in updates (`DDSRem-Dev/crossdesk-mobile`).

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.3` (`android_build=17`, `ios_build=18`, base semantic version `1.7.13`, artifact version `v1.7.13-3-<date>`).
- Updated `.github/actions/ensure-xmake/action.yml` to `xmake-io/github-action-setup-xmake@v1.2.5` and expanded `macos_keyboard_capturer_test.cpp` with transient `Caps Lock` verification.

## [1.7.13.2] - 2026-12-18

### Added — Landscape Left Toolbar & Right Peripheral Rail (iOS & Android)
- **Ergonomic Landscape Left Toolbar & Left-Anchored Control Center**: Moved the landscape 5-item Glacier Mist navigation bar (`操作 / 鼠标 / 键盘 / 桌面 / 窗口`) to the **left edge** with asymmetric Dynamic Island / DisplayCutout avoidance, and anchored the landscape Control Center drawer to slide out directly beside the left toolbar—while keeping the portrait bottom 5-item bar and bottom drawer completely unchanged.
- **Right-Edge Peripheral Quick Rail (`关闭` / `仅滚轮` / `外设条`)**: Added a dedicated landscape right-edge peripheral rail configurable in **Control Center → 显示 → 横屏右侧外设** (default: `外设条`):
  - **Full Peripheral Rail (`外设条`)**: Combines a top press-and-hold **`右键`** button (click or right-drag with custom mouse glyph), a middle tactile **`滚轮`** scroll track (`▲ / ▼` single-notch nudges, knurled recessed groove, glowing Ice Sky active thumb pill, continuous vertical scroll with haptic detents and `反转滚轮` support), and a bottom **`拖拽`** left-button drag-lock toggle for effortless selection and window dragging.
  - **Scroll-Only Mode (`仅滚轮`)**: Slimmer scroll-only Glacier Mist capsule with an independent circular collapse button.
  - **Right-Edge Micro-Handle & Anti-Stuck Safety**: Collapses via bottom chevron or right-swipe into an auto-dimming translucent right-edge micro-handle (`‹`, tap or swipe left to expand), and automatically releases any held right-button or left drag-lock across orientation switches, collapse, Control Center open, View-Only, keymapping, keyboard overlays, PiP, and background transitions.

### Added — Self-Hosted GitHub Built-In Updates (iOS, Android & macOS)
- **Unified GitHub Releases Update Feed**: Switched built-in update checking and package downloads on iOS, Android, and macOS to `https://github.com/DDSRem-Dev/crossdesk-mobile/releases/latest/download/version.json`.
- **Ed25519-Signed Desktop Envelopes & Multi-Platform Manifest**: Added `.github/scripts/generate_version_manifest.py` to generate and publish `version.json` with Ed25519-signed macOS update payloads, embedded public key verification in macOS (`apps/desktop`), safe GitHub Releases HTTPS redirect support on macOS and Android, and semantic + build-number comparison (`version_code` on Android, `build` on iOS).

### Improved — Persistent Signing & Seamless Upgrades (Android & macOS)
- **Persistent Android Release Signing**: Configured permanent repository release keystore signing (`zipalign -P 16` + `apksigner` v2/v3) so released Android APKs support seamless in-place upgrades across versions.
- **Persistent macOS Self-Signed Code Signing**: Added persistent self-signed code signing in CI (`setup_macos_self_signed.sh`, `sign_app.sh`, `verify_app.sh`) and updated `HasStableCodeSignature()` in `mac_permission_migration.mm` so macOS Accessibility and Screen Recording permissions persist across app upgrades instead of requiring re-authorization every release.

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.2` (`android_build=16`, `ios_build=17`, base semantic version `1.7.13`, artifact version `v1.7.13-2-<date>`).

## [1.7.13.1] - 2026-12-18

### Synced — Upstream CrossDesk `v1.7.13-1`
- **Unified Automatic Video Quality Adaptation**: Removed the legacy three-mode video preference selector (*帧率优先* / *画质优先* / *平衡*) across desktop, Android, iOS, and UU Session Control Center → Display; hosts now automatically adapt video resolution and frame rate to network feedback and encoder load while preserving Low/Medium/High quality and target frame-rate selection, prioritizing clarity first and frame rate next on bandwidth recovery.
- **MiniRTC Submodule Upgrade (`c2447c88` → `ba4208ab`)**: Updated desktop default starting bitrate to 300 kbps for both direct and relay paths (preserving existing user settings), improved WAN pacing/probing, RTX & FEC recovery, concurrent file-transfer QoS, receiver shutdown & audio reordering, and smoother H.264/HEVC desktop streaming with better text sharpness.
- **Keyboard Lock State Sync & macOS Keyboard Fixes (`#1124`, `#1132`)**: Synced `Caps Lock` (macOS) and lock-key states when starting control of Windows hosts, fixed `UCKeyTranslate` Carbon modifier conversion on macOS so `Caps Lock` no longer interferes with physical key forwarding, preserved macOS `Option` window shortcuts (`mac_window_keyboard.mm`), and added JIS Yen/Underscore scan-code mapping—while keeping native macOS Mission Control Show Desktop (`CoreDockSendNotification`) intact.
- **Reconnect Resolution Restore & Rendering Stability (`#1133`, `#186`)**: Restored remembered remote display resolutions reliably after reconnect (including retrying after unlocking a Windows lock screen), avoided CUDA upload stalls on display switches, and paused remote rendering while minimized.
- **Huawei / Honor MatePad Two-Finger Touchpad Scrolling (`#1027`)**: Added `HuaweiHonorInputCompat.isTouchpadFinger` handling to both upstream `RemoteVideoView` and custom `UuViewportCanvasView` so buttonless single-finger mouse strokes reported by MatePad keyboards scroll smoothly without jumping the remote cursor.
- **Android In-App Updates**: Added `AppUpdateInstaller`, `AppUpdatePackage`, `REQUEST_INSTALL_PACKAGES` permission, and download/progress/cancel/verify UI integrated cleanly into Glacier Mist `AboutPages` and `MainActivity`.
- **Custom Features Preserved**: Full Glacier Mist Liquid Glass design system, adaptive Light/Dark/System theme switching, 490 built-in keymap presets, UU Session HUD & Control Center, native macOS Show Desktop, and always-signed Android Release APK CI pipeline remain intact.

### Build & Metadata
- Monotonically incremented mobile build numbers for `v1.7.13.1` (`android_build=15`, `ios_build=16`, keeping base semantic version `1.7.13` to match `scripts/version.py` and release artifact versioning `v1.7.13-1-<date>`).
- Synced `.github/actions/ensure-xmake/action.yml` `version` output for CI/Release toolchain reporting.

## [1.7.13] - 2026-12-17

### Synced — Upstream CrossDesk `v1.7.13`
- **MiniRTC Submodule Upgrade (`ff248d37` → `c2447c88`)**: Adaptive bandwidth pacing across concurrent file transfers to protect remote video smoothness, improved weak-network first-frame arrival and DTLS recovery, transport feedback & RTP fragmentation fixes, and smoother audio/video under packet loss.
- **Customizable Per-OS Modifier Key Mapping (iOS, Android & macOS Desktop, `#1086`)**: Added `mobile_keyboard_mapping` / `keyboard_mapper` presets (*原始按键* / *快捷键习惯* / *物理位置* / *自定义*) saved per remote OS and device, wired directly into the Control Center → Peripherals drawer (`KeyboardMappingDialog` on Android, `KeyboardMappingSheet` on iOS).
- **External Hardware Keyboard → Remote IME Routing (iOS & Android, `#1079`, `#1104`)**: Hardware keyboards connected to phones/tablets now forward typing strokes directly to the remote Mac/Windows IME (`prefers_ime_keys`, Android pre-IME interception, iOS `UIResponder.pressesBegan` on both video canvas and sentinel IME bridge), while on-screen touch keyboards keep local IME composition.
- **Portrait-Lock-Independent Mobile Auto-Rotate (`#1087`)**: Full-screen phone sessions now rotate automatically even when system portrait lock is enabled (`SCREEN_ORIENTATION_FULL_SENSOR` on Android, `CoreMotion` accelerometer on iOS with `NSMotionUsageDescription`), controlled by an in-session **自动旋转屏幕** toggle in Control Center → Display.
- **Android Stylus & Windows Privacy Mode Click Compatibility (`#1096`)**: Differentiated quick stationary Android pen taps (left click with `mouse_click_compatibility`) from pressure/tilt native drawing strokes, and added `mouse_click_compatibility` on `libs/uu_session` touch tap releases so Windows privacy-screen clicks register reliably.
- **Android 11+ System Keyboard Dismissal Fix (`#507`) & Lock-Screen Privacy Screen (`#1092`)**: Added `WindowInsetsAnimation.Callback` IME refresh feeding both upstream and UU keyboard layers, and enabled privacy-screen toggling on lock screens when supported by the host (`lock_screen_supported`).
- **macOS Desktop Companion (`apps/desktop`)**: Lowered minimum macOS deployment target to **macOS 13.0** (`#1068`), synced macOS input modifier isolation & extended/media keys (`extended_keys.mm`, `#1072`), fixed Caps Lock IME recovery from Windows (`#1107`) and macOS clipboard image preservation (`#1048`), desktop game-mode toolbar auto-collapse (`#1112`), window work-area fitting (`#1091`), rejected-password retry guard (`#1102`), transient update-check retry (`#1106`), and **Vietnamese (`vi`)** localization across all platforms (`#1075`)—while preserving native macOS Mission Control Show Desktop (`CoreDockSendNotification`) and Apple Development signing.

### Fixed — `v1.7.12` Parity & UU Session Layer Wiring (iOS & Android)
- **Unified Privacy-First Clipboard Auto-Sync & Updated `PRIVACY.md` (`#476`)**: Removed the legacy persistent default-ON UU `clipboardAutoSync` bypass so Control Center → Security and the Manual Clipboard sheet share the single official session-scoped, default-OFF bidirectional clipboard sync toggle (auto-pausing in background/PiP and auto-disabling on View-Only/disconnect); updated bundled `PRIVACY.md` to `2026-12-15` (adding Roughtime, Windows auto-unlock, and opt-in clipboard sync disclosures).
- **Wired All Settings Switches Into `libs/uu_session` & Active Sessions**:
  - **Vertical Scroll Reversal (`invertWheel`, `#930`)**: Applied consistently across two-finger scroll, virtual mouse wheel strip, and physical mouse wheel on both iOS and Android.
  - **iPad Apple Pencil Double-Tap Shortcuts & Palm Rejection (`#571`)**: Installed `UIPencilInteraction` (`RemoteShortcutStore.pencilDoubleTap`) and 0.3s post-lift palm rejection with coalesced pencil samples on `UuMultiTouchUIView`.
  - **Control Center Disconnect-Lock Toggle & Copy Alignment (`#1059`)**: Wired Control Center → Security *"远程结束后，被控端锁屏"* into both Android and iOS disconnect confirmation flows (respecting host policy and multi-controller guards), and aligned iOS lock-failure copy with Android.
  - **Separated Virtual Mouse Pin, Follow Pointer & Fixed Picture (`FIXED_PICTURE`)**: Separated `fixedMousePointer`, `mouseBarFollowsPointer`, and `fixedPicture` in `libs/uu_session`, `UuPrefs`, `UuPrefsStore`, and Control Center → Advanced so pinned-pointer viewport panning and edge auto-panning work independently.
- **View-Only Remote Cursor & Host Cursor Position Sync (`#1030`, `#1033`)**: Forwarded host cursor coordinates and visual offsets into `libs/uu_session` and rendered remote cursors in View-Only mode on both Android and iOS.
- **Android External Mouse, Touchpad & Game-Mode Pointer Capture (`#1027`, `#692`, `#955`)**: Wired buttonless touchpad two-finger scroll filtering (`CLASSIFICATION_TWO_FINGER_SWIPE`), Huawei/Honor `SynthesizedMouseWheel` + hover middle button + right-button Back remapping, and API 26+ Game Mode `requestPointerCapture` toggled via `Ctrl+Alt+Enter` or Control Center → Peripherals.
- **File Transfer Retry & Multi-Select Photos (`#702`)**: Added one-tap **重试** buttons for failed outgoing transfers in `UuFileTransferView` on both Android and iOS, and enabled multi-selection (`selectionLimit = 0`) in the iOS photo/video picker.
- **iOS Orientation Persistence (`#946`)**: Persisted in-session **旋转屏幕** and **自动旋转屏幕** choices to `session.preferences.orientation` across reconnects.

### Build & CI
- Updated macOS CI and Release workflows to `MACOSX_DEPLOYMENT_TARGET=13.0` (`min13` dependency caches) to match upstream macOS 13 support, and added Google Cloud Maven Central mirror fallback on Android Gradle HTTP 429 rate limits while preserving always-signed Android Release APKs.
- Expanded `uu_session_test` with unit tests covering `invert_wheel`, `fixed_picture`, `fixed_mouse_pointer`, View-Only remote cursor sync, and `mouse_click_compatibility`.

## [1.7.12.2] - 2026-12-16

### Fixed — Android Control Center Scrolling
- **Eliminated 1 Hz Scroll Snap-Back in Control Center Drawer**: Stopped periodic `statisticsTick` / `service_status` privacy heartbeats from unconditionally rebuilding `UuNavAndControlCenter` and destroying its `ScrollView` / `HorizontalScrollView` every second.
- **In-Place Updates & Scroll Offset Preservation**: Added state-signature diffing across host/video/resolution/privacy/microphone callbacks, in-place `TextView` updates for main drawer summaries and 1 Hz network telemetry rows, and `OnPreDrawListener` scroll-position restoration across same-page refreshes and sub-page back navigation.

### Improved — Android Free Release Signing (CI)
- **Always-Signed Release APK (No `unsigned` Release Tag)**: Updated `.github/workflows/release.yml` so the isolated no-checkout `sign-android` job always runs `zipalign -P 16` + `apksigner` (APK Signature Scheme v2/v3) and publishes `crossdesk-mobile-android-arm64-<version>.apk` directly—removing `-unsigned` and Debug APKs from GitHub Releases.
- **Flexible Free Signing Modes**: Supports persistent repository keystore secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, optional `ANDROID_KEY_PASSWORD`) for in-place upgrades across releases, with automatic free RSA-4096 PKCS12 keystore generation via `keytool` when secrets are not yet configured.

## [1.7.12.1] - 2026-12-16

### Improved — Glacier Mist Liquid Glass & Cutout Adaptation (iOS & Android)
- **Unified Glacier Mist Palette (`冰川海雾`)**: Harmonized Light (`#F7FBFF` + Glacier Sky `#0284C7` + Aurora Mint `#059669`) and Dark (`#070D17` + Ice Sky `#38BDF8` + Emerald `#34D399`) tokens across Home, Settings, Announcements, Privacy, Licenses, Session HUD, File Transfer, Keymap Plan Library, and Editors—unifying `LGColors`, `MobileTheme`, `MobileUi`, and dynamic `UuTheme` with consistent primary glass CTAs across both modes.
- **Next-Gen Liquid Glass Optics**:
  - **iOS 26+**: Removed opaque top gradients that previously masked native `.glassEffect`, switching page chrome and controls to unobstructed `.glassEffect(.regular.tint(...).interactive())` grouped with `GlassEffectContainer`, while using translucent dark arctic backing + `.glassEffect(.clear)` lens for over-video HUDs.
  - **Android**: Added an API 33+ AGSL procedural Liquid Glass shader (`sdRoundBox` Fresnel rim glow + diagonal specular sheen + glacier tint) and API 31+ `FLAG_BLUR_BEHIND` real window blur on `GlassDialog`.
- **Edge-to-Edge Dynamic Island / Notch / Cutout Chrome**:
  - Full-bleed Glacier Mist Aurora backgrounds with scroll-edge floating glass headers on portrait/landscape fullscreen modals.
  - **Asymmetric Single-Side Landscape Cutout Avoidance**: Detects which physical side holds the Dynamic Island/notch/cutout (`LGCutoutInsets` on iOS, per-side `DisplayCutout` insets on Android) and clears only that side while keeping a crisp 14pt/dp margin on the cutout-free edge; removed Android `safeArea` outer black letterbox bars during remote sessions.

### Fixed — File Transfer & Modal Back Navigation (C++ / iOS / Android)
- **Root Directory Loop Fix (`libs/uu_session`)**: Normalized `parent == path` (e.g., macOS `/` and Windows `C:\`) to `@roots` in `UuRemoteFileBrowser`, with regression coverage in `uu_session_test`.
- **Step-by-Step Remote Directory Back & Clickable Breadcrumbs**: Tapping `‹ 上一级` (or Android system Back) now steps up directory-by-directory before returning to the File Transfer page, paired with a clickable horizontal path breadcrumb bar (`电脑磁盘 › ...`), scroll-position preservation on selection, and a dedicated top-right `✕` 1-tap close button.
- **44pt / 42dp Tactile Back & Close Hit Targets**: Replaced low-hit-area plain text back buttons across File Transfer, Keymap Plan Library, Plan Preview, Canvas & Sub-Editors, Shortcut Editor, and Control Center Drawer with full-hit-area interactive Liquid Glass capsule/circle buttons.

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
