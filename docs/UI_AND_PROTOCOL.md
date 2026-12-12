# Mobile UI Architecture, Adaptive Liquid Glass & Protocol Mapping

This document covers the dual-platform (iOS + Android) UI design system, 8-layer session container, input/IME handling, and the CrossDesk wire protocol capability matrix.

---

## 1. Adaptive Liquid Glass & Micro-Aurora Design System

Both iOS ([LiquidGlassDesign.swift](../apps/ios/CrossDeskMobile/LiquidGlassDesign.swift)) and Android ([LiquidGlass.java](../apps/android/app/src/main/java/cn/crossdesk/mobile/LiquidGlass.java)) share a unified token system inspired by the Liquid Glass optical hierarchy:

### Manual Appearance Switching (`Follow System / Light / Dark`)
- Configured at the top of **Settings → Appearance** (`跟随系统` / `明亮` / `暗黑`).
- Applies instantaneously without restarting the app across Home, Recent Devices, Settings, Announcements, Privacy Consent, About & Licenses, Password/Disconnect Modals, and Full-Screen File Transfer & Keymap Plan Library modals.
- On Android, `MainActivity` handles `uiMode` configuration changes in-place so toggling OS Dark Mode while connected never tears down an active remote session, and `WindowInsetsController` flips status/navigation bar icon polarity automatically.
- **Session HUD Isolation**: Floating overlays rendered directly over the live remote desktop video (floating ball, 5-item nav bar, control center drawer, virtual mouse, keyboards, status/network/privacy pills, runtime VK controls) explicitly remain **high-contrast dark frosted glass** in all themes so legibility never degrades against bright or dark desktop content.

### Optical Layering Rules
1. **Backdrop**: Subtle Dark or Light Micro-Aurora gradient (AGSL `RuntimeShader` on Android API 33+, layered radial Canvas on API 26–32, multi-radial `SwiftUI` gradients on iOS).
2. **Glass Shells**: Smoothstep vertical-feathered shells (`LGRoundedGlassBackground`, `LGCapsuleGlassBackground`, `LGCircleGlassBackground` on iOS using native analytical shapes only; `GlassShellDrawable` on Android).
3. **Inset Cards & Hairlines**: Single-layer translucent inset cards separated by `0.5pt/dp` hairlines (strictly avoiding nested glass-on-glass).
4. **Accessible Fallbacks**: Honors Reduce Transparency, Increased Contrast, and Reduce Motion / Android animator duration settings.

---

## 2. Eight-Layer Session Container (Z-Order)

Local UI layers (L3–L8) always remain at `1:1` physical screen scale and strictly respect `safeAreaInsets` / `DisplayCutout` / curved screen corners. Only L1 (video) and L2 (cursor projection) scale with pinch zoom.

| Layer | Role | Android (`cn.crossdesk.mobile`) | iOS (`CrossDeskMobile/UuSession`) |
| :---: | :--- | :--- | :--- |
| **L1** | Remote video surface & first-frame loader | `UuViewportCanvasView` (`SurfaceView`) | `UuViewportAndMouseView` (`AVSampleBufferDisplayLayer`) |
| **L2** | Touch/pointer capture, local cursor & virtual mouse | `UuViewportCanvasView` | `UuViewportAndMouseView` |
| **L3** | Runtime virtual keymapping overlay (`mode_vk`) | `UuVkOverlayAndEditors` | `UuVkOverlayAndEditorsView` |
| **L4** | Non-blocking banners (View-Only, Privacy Screen, Clipboard toast, Network HUD) | `UuSessionRootView` | `UuRemoteSessionView` |
| **L5** | 3-tab keyboard (IME / Shortcuts / Docked & Floating PC Keyboard) | `UuKeyboardAndShortcutViews` | `UuKeyboardAndShortcutsView` |
| **L6** | Snap floating ball, compact 5-item nav bar & control center drawer stack | `UuNavAndControlCenter` | `UuNavAndControlCenterView` |
| **L7** | Full-screen modals & editors (VK Plan Library, Canvas/Macro/Folder Editors, Shortcut Editor, File Transfer & Remote Browser, Onboarding Guide) | `UuFileTransferView`, `UuVkOverlayAndEditors`, `UuSessionRootView` | `UuFileTransferView`, `UuVkOverlayAndEditorsView`, `UuRemoteSessionView` |
| **L8** | Hardware keyboard/mouse capture & system Back priority stack | `MainActivity` + `UuSessionRootView` | `RemotePhysicalKeyboard` + `GCMouse`/`GCKeyboard` |

---

## 3. Adaptive Portrait & Landscape Topology

| Component | Landscape Layout | Portrait Layout |
| :--- | :--- | :--- |
| **Snap Floating Ball** | Snaps to nearest edge (`400ms`), hides cleanly on idle (`2000ms`), respects display cutouts & curved corners | Same edge snapping within top/bottom safe areas |
| **Compact 5-Item Navigation Bar** | Right-edge vertical `48pt/dp` dock: **操作 · 鼠标 · 键盘 · 桌面 · 窗口** | Bottom full-width horizontal bar with mirrored ergonomics |
| **Control Center Drawer** | Right-side translucent glass drawer (`~360dp` wide) with nested subpage back-stack | Bottom full-width scrollable glass sheet above nav bar |
| **3-Tab Keyboard (`输入法 / 快捷键 / 电脑键盘`)** | Docked compact layout or draggable/resizable floating PC keyboard (120fps drag, `0.75×–1.0×` scale) | Docked split layout anchored seamlessly to system IME guide (zero gap split on iOS); floating mode also available |
| **Shortcut Grid** | 9-column keycap grid (key combo + alias) | 5-column keycap grid |
| **VK Plan Library & Editors** | Multi-column 490-preset library (Builtin / Custom tabs, 10 category chips, search, 16:9 visual layout preview); full-screen landscape canvas/macro/folder editors | Adaptive column grid in library; auto-locks to landscape when opening canvas/macro/folder editors or 3-step onboarding |
| **File Transfer & Remote Browser** | Wide action cards + 3 task tabs (`传输中 / 已接收 / 已发送`) + remote PC directory stack | Single-column flow with safe-area padding |

---

## 4. System IME Composition & Grapheme Diffing

- **Android (`InputConnectionWrapper`)**: Absorbs `setComposingText` locally so unfinished Pinyin/CJK pre-edit never leaks to the host. `commitText` transmits confirmed UTF-8 directly via `nText` when `supports_text_input` is true (falling back to ASCII key chords on older hosts). `deleteSurroundingText` issues a single balanced `VK_BACK (0x08)`.
- **iOS (`UITextInput` sentinel bridge)**: Ignores active `markedTextRange` pre-edit. Confirmed text diffs against a local snapshot by **Unicode Extended Grapheme Cluster (`Swift.Character`)** rather than UTF-16 code units, preventing multi-code-unit emoji from emitting duplicate backspaces during autocorrect or dictation.

---

## 5. CrossDesk Protocol Mapping & Capability Gating

All capabilities degrade gracefully based on `HostInfo` flags reported by the remote CrossDesk host:

| Mobile Action / Feature | CrossDesk Wire / Native Mechanism | Capability Gate & Notes |
| :--- | :--- | :--- |
| **Pre-Connect & In-Session View-Only** | Home header toggle + recent device `…` menu + control center toggle | Flushes `ReleaseLedger`, disables remote inputs & mic, displays *"当前处于仅观看模式"* status notice |
| **Nav → 桌面 (Show Desktop)** | Windows/Linux: `Win+D`; macOS: `VK_F11` (`extended=true, scan_code=0x57`) | Disabled in View-Only; macOS companion triggers native Mission Control window spread |
| **Nav → 窗口 (Show Windows)** | Windows: `Win+Tab`; macOS: `Ctrl+Up`; Linux: `Super` | Disabled in View-Only |
| **Display & Resolution Switching** | `ControlType::display_id`, `ControlType::display_resolution` | Waits for host ACK & first new frame before unlocking viewport geometry |
| **Video Quality / FPS / Preference** | `ControlType::video_settings` (`30/60`, `120/144` when `supports_high_frame_rate`) | Optimistic UI with `request_id` ACK & 5-second timeout rollback |
| **Native Multi-Touch & Pen** | `ControlType::touch_frame` | Shown only when `supports_native_touch` is true; mutually exclusive with VK mode |
| **Linux Wayland Wheel** | `uses_wayland_pointer` + pointer move before scroll | Aligns vertical/horizontal wheel direction on Linux Wayland vs. X11 hosts |
| **Privacy Screen & Disconnect Lock** | `ControlType::privacy_command`, `disconnect_lock_request` | Gated by `supports_privacy_screen` & `lock_on_disconnect`; 5s stale / 15s timeout banners |
| **Clipboard Sync & 4-Action Sheet** | Reliable `clipboard` stream (`<= 128 KiB` UTF-8) + completion ACK | Supports *Paste from device*, *Send text*, *Paste to remote*, *Copy to device*, plus optional auto-sync with loop deduplication |
| **File Transfer & Remote Download** | `file` / `file_feedback` (64 KiB ACK chunks) + `FileBrowser` (`list` / `copy`) | Remote directory browsing gated by `supports_file_browser`; send/receive always available |
| **System Actions (`Lock` / `Ctrl+Alt+Del` / `Task Manager`)** | `ServiceCommandFlag::lock_workstation`, `send_sas`, or OS chord fallback | `Ctrl+Alt+Del` shown on Windows when remote service is active |
| **Audio & Microphone** | `audio_capture` (48 kHz Opus) + `MicrophoneInput` | Microphone gated by `supports_microphone` & OS recording permission |
| **Picture-in-Picture & Backgrounding** | iOS `AVPictureInPictureController`; Android PiP + `specialUse` foreground service fallback | Triggers `ReleaseLedger.FlushAll()` on entry |
