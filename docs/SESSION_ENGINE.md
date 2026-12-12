# Shared C++17 Session Engine (`libs/uu_session`)

`libs/uu_session` is a deterministic, single-threaded C++17 static library shared by Android (via JNI) and iOS (via Objective-C++). It centralizes viewport math, gesture arbitration, keymap translation, stuck-key prevention, virtual keymapping, macro execution, folder geometry, and built-in preset decompression so both mobile platforms behave identically.

---

## 1. Module Map & Execution Contract

| Header / Source | Responsibility |
| :--- | :--- |
| `uu_types.h` | Core enums (`SessionControlMode`, `KeyboardPanelState`, `AutoHideToolbarPolicy`, `InputSourceKind`), `DeviceMetrics`, `EnhancementSwitches`, `OutboundCommand` |
| `uu_viewport.h/.cpp` | Three isolated coordinate spaces, 10% outer canvas safe zone, `[0.8×, 6.0×]` pinch zoom, rotation auto-refit, `8dp` edge-panning, keyboard avoidance |
| `uu_gesture_arbiter.h/.cpp` | 5-boolean exclusive arbiter, screen-touch cursor follow, relative trackpad, 5-source right-click, `60°` two-finger scroll/scale classifier, segmented scroll curves |
| `uu_keymap_ledger.h/.cpp` | Canonical key name → CrossDesk Windows `VK_*` mapping (including OEM punctuation & numpad), greedy shortcut parser, modifier lock, global `ReleaseLedger` |
| `uu_vk_engine.h/.cpp` | Virtual keymapping JSON model & runtime (single/drag/lock/function keys, combo keys, 8-way joystick, scroll wheels, 3D camera `game_view_control`) |
| `uu_macro_engine.h/.cpp` | Macro delay validator (`0..99999`, leading-zero normalization) and deterministic timeline runner |
| `uu_folder_engine.h/.cpp` | Radial (`2–6` slots) & grid (`2–10` slots) folder slot guards and IEEE-754 `float32` layout geometry |
| `uu_vk_presets.h` / `uu_vk_presets_data.cpp` | 490 built-in keyboard+mouse presets stored as zlib-compressed 16-plan blocks (`scripts/generate_uu_vk_presets.py`) |
| `uu_embedded_data.h/.cpp` | Embedded keyboard layouts & platform default shortcut catalogs (`scripts/generate_uu_embedded_data.py`) |
| `uu_remote_file_browser.h/.cpp` | C++20 adapter bridging `libs/controller` `FileBrowser` for remote directory listing and file downloads |
| `uu_session_facade.h/.cpp` & `uu_bridge_api.h/.cpp` | Unified C/C++ entry point consumed by Android JNI and iOS Objective-C++ |

### Deterministic Clock & Command Queue
- **No background timer threads**: The engine takes an explicit monotonic timestamp (`now_ms`) on every input event and `Tick(now_ms)` call, returning `next_wakeup_ms` for the host UI loop (`Handler.postDelayed` / `DispatchSourceTimer`).
- **Ordered output queue**: Every call produces an ordered `std::vector<OutboundCommand>` (`SendWireAction`, `SendRelativeMouse`, `ViewportUpdated`, `TriggerHaptic`, `ToggleKeyboardPanel`, `ToggleVkVisibility`, `ToastMessage`), delivered sequentially to the host UI and RTC data channels.

---

## 2. Coordinate Spaces, 10% Safe Zone & Viewport Math

1. **Desktop Normalized Input Space (`u, v ∈ [0.0, 1.0]`)**:
   - The base aspect-fit video frame `(W0, H0)` is computed inside container `(Wc, Hc)` scaled by `S` and translated by `(tx, ty)`.
   - **10% Outer Canvas Safe Zone**: Panning bounds allow a `10%` overscan margin around the remote frame so the user can smoothly pull corners, docks, and taskbars away from screen edges and bottom home indicators.
   - **Rotation Auto-Refit**: When container dimensions cross portrait/landscape orientation changes, the viewport automatically refits and recenters cleanly without trapping the user off-axis.
   - **Black-Bar Rejection**: Ordinary taps outside `[0.0, 1.0]` are ignored rather than clamped onto the desktop edge.
   - **Display-Switch Geometry Gate**: After requesting a monitor or resolution change, incoming frame geometry is gated until the first new frame arrives so stale dimensions never misplace clicks.
2. **Local Zoom (`[0.8, 6.0]`) & `8dp` Edge Panning**:
   - Out-of-range pinch factors (`< 0.8` or `> 6.0`) are discarded rather than clamped to preserve focus stability; releasing below `1.0×` rebounds smoothly to `1.0×`.
   - When zoomed in or partially occluded by a keyboard, moving the pointer within `8dp` of the visible safe bounds pans `(tx, ty)` in the opposite direction until the frame edge + safe zone limit is reached.
3. **Virtual Key Container Percentage Space (`rel_x, rel_y ∈ [0.0, 100.0]`)**:
   - Stored as widget center percentages relative to the overlay container. On container resize or orientation change, widgets recalculate pixel bounds from percentages and automatically collapse open grid folders.

---

## 3. Touch, Pointer & Hardware Input Arbitration

- **Exclusive 5-Boolean Guard**: `pointer_active`, `touch_active`, `long_active`, `scale_active`, `scroll_active`. Switching control modes always cancels active recognizers and flushes `TouchGesture` mouse buttons through `ReleaseLedger` before activating the new pipeline.
- **Screen-Touch Cursor Follow**: In `NormalTouch` mode, tapping updates and renders the local cursor at the exact touch target so visual pointer feedback stays aligned with clicks.
- **Tap & Double-Tap Stability**: `< 300ms` taps within `scaledTouchSlop` emit `down` + randomized `[70, 100)ms` `up`. Consecutive taps within `< 300ms` and `<= slop` reuse the first tap's exact `(u, v)` coordinate so the remote OS reliably recognizes double-clicks.
- **Long-Press Behavior**: `300ms` stationary press triggers left-button drag by default, or right-click when the optional *Single-Finger Long-Press Right-Click* enhancement switch is enabled.
- **5-Source Two-Finger Right-Click**: Supports two-finger tap in touch/pointer modes as well as secondary-finger tap during active pointer move, touch drag, or long-press drag (always releasing any held left button via `ReleaseLedger` before issuing right-click).
- **Two-Finger `60°` Classifier & Wheel Curves**: Vector angle `θ > 60°` locks `SCALE` (pinch + two-finger pan), while `θ <= 60°` locks `SCROLL`. Touch scroll applies piecewise acceleration (`<20px: 1×`, `20–40px: 2×`, `>=40px: 4×`) routed to `wheel_delta` when `supports_precise_wheel` is true. Hardware mouse wheels bypass touch acceleration and emit standard `120`-unit detents.

---

## 4. Key Mapping, Shortcuts & Global `ReleaseLedger`

### Canonical Key Map
- Platform inputs (Android `KeyEvent`, iOS `UIKeyboardHIDUsage`, on-screen PC keyboard labels, VK preset key strings) normalize to canonical key names before mapping to CrossDesk's standard **Windows `VK_*`** codes (including OEM punctuation `-`, `=`, `[`, `]`, `\`, `;`, `'`, `,`, `.`, `/`, `` ` ``, all 4 arrow keys, `DELETE` alias, and Numpad keys).
- The host desktop translates standard Windows VKs (`0x5B` → `Win / Cmd / Super`, `0x12` → `Alt / Option`). For macOS **Show Desktop**, `HostPlatform::MacOS` emits a balanced `VK_F11 (0x7A)` with `extended=true, scan_code=0x57` (handled natively by `apps/desktop` on macOS).
- UI displays adapt `Win / Alt` ↔ `Cmd / Opt` automatically based on `HostInfo::platform`.

### Global `ReleaseLedger` (Anti-Stuck-Key Guarantee)
- Every held keyboard key and mouse button is reference-counted by `(InputSourceKind, device_id, local_slot, wire_code, sequence)`.
- `Acquire` emits a wire `down` only on the first holder; `Release` emits a wire `up` only when the last holder releases.
- `FlushSource` / `FlushDevice` drains specific input sources (e.g., cancelled macro, unplugged HID keyboard, closed virtual mouse panel).
- `FlushAll` drains all active keys/buttons in strict **reverse LIFO order** (bypassing `viewOnly` blocks) on View-Only entry, Picture-in-Picture, app backgrounding, display switching, or disconnect.

---

## 5. Virtual Keymapping Engine & 490 Built-In Presets

### Runtime Widget Types
- **Single & Mouse Keys**: Support *hold*, *press-and-drag camera* (routes pointer delta to relative mouse), *tap-to-lock*, and built-in `function_key` actions (`visibility_switch`, `keyboard_switch`, `right_mouse_mode`, `quick_zoom`).
- **Combo Keys**: `2–4` distinct keyboard/mouse keys pressed in order and released in reverse order.
- **8-Way Joysticks**: `45°` sectors (`22.5°` boundaries) with XOR incremental direction updates and optional lower-left free-origin quadrant proxy.
- **3D Camera (`game_view_control`)**: Full viewport camera drag & sensitivity control for 3D games.
- **Macro Engine**: Character-by-character delay validation (`0..99999` ms, leading-zero normalization on focus loss), unlimited steps (capped at safety ceiling `256`), `max(500ms, total)` progress ring timing, and automatic `FlushSource(VkMacroRunner)` on cancellation.
- **Radial (`2–6` slots) & Grid (`2–10` slots) Folders**: Exact `N / K / M` slot-count invariants (preserving valid `[empty, S]` states) and step-by-step IEEE-754 `float32` geometry (including 5-slot center angles `{306°, 18°, 90°, 162°, 234°}` and separated `I / J / K` radii when `viewScale > 1`).

### 490 Built-In Keyboard+Mouse Presets
- Stored in `libs/uu_session/src/uu_vk_presets_data.cpp` using **zlib-compressed 16-plan blocks** (~307 KB total), containing 488 curated PC keyboard+mouse schemes plus the built-in `默认键鼠方案` and `单摇杆` plans (**490 presets total** across 10 categories).
- Both string and numeric widget IDs (as well as folder `collection_info.owner_id`) are normalized transparently on load.
- Regenerated offline via `scripts/generate_uu_vk_presets.py`; links `-lz` on host, Android, and iOS.

---

## 6. Host Unit Testing

Run the complete C++17 regression suite directly on the host machine (zero emulator/device needed):

```sh
xmake f -m debug -y
xmake b uu_session_test && xmake run uu_session_test
```

The suite validates viewport & safe-zone bounds, gesture arbitration, keymap & macOS Show Desktop encoding, `ReleaseLedger` LIFO flushing, macro validator edge cases, `float32` radial/grid folder geometry, and decompression/parsing of all 490 built-in presets.
