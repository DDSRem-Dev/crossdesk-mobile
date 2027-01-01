/*
 * @Author: DI JUNKUN
 * @Date: 2026-09-16
 * Copyright (c) 2026 by DI JUNKUN, All Rights Reserved.
 */

#ifndef _WINDOWS_CURSOR_STATE_H_
#define _WINDOWS_CURSOR_STATE_H_

#include <remote_action.h>
#include <windows.h>

#include <chrono>
#include <vector>

#include "windows_cursor_shape.h"

namespace crossdesk {

// Used by both ordinary and secure-desktop capture. Confirmed device absence
// permits a controller-side locator even when no cursor handle is available.
// Touch/pen suppression and cursors already in the frame retain precedence.
class WindowsCursorState {
 public:
  void Sample(const CURSORINFO& info, bool embedded, CursorState* state) {
    const bool showing = (info.flags & CURSOR_SHOWING) != 0;
    const bool confined = showing && !embedded && IsConfinedToTinyForegroundRect();
    state->render_mode = embedded ? CursorRenderMode::embedded
                         : (showing && !confined) ? CursorRenderMode::separate
                                                  : CursorRenderMode::hidden;
    state->visible = state->render_mode == CursorRenderMode::separate;
    state->shape = state->visible ? ShapeFromWindowsCursor(info.hCursor)
                                  : RemoteCursorShape::none;
    state->hidden_reason = CursorHiddenReason::unspecified;
    if (confined) {
      state->hidden_reason = CursorHiddenReason::confined_by_app;
    } else if (!showing && !embedded) {
      state->hidden_reason = (info.flags & CURSOR_SUPPRESSED)
                                 ? CursorHiddenReason::system_suppressed
                             : NoPointingDevice()
                                 ? CursorHiddenReason::no_pointing_device
                                 : CursorHiddenReason::system_hidden;
    }
  }

 private:
  // Detect 3D games that confine the cursor to a tiny <=4x4px box inside the
  // active foreground window without hiding the OS cursor.
  static bool IsConfinedToTinyForegroundRect() {
    RECT clip{};
    if (!GetClipCursor(&clip)) return false;
    const LONG w = clip.right - clip.left;
    const LONG h = clip.bottom - clip.top;
    if (w <= 0 || h <= 0 || w > 4 || h > 4) return false;
    if ((GetAsyncKeyState(VK_LBUTTON) & 0x8000) ||
        (GetAsyncKeyState(VK_RBUTTON) & 0x8000) ||
        (GetAsyncKeyState(VK_MBUTTON) & 0x8000)) {
      return false;
    }
    HWND fg = GetForegroundWindow();
    if (!fg) return false;
    RECT client{};
    if (!GetClientRect(fg, &client)) return false;
    POINT tl{client.left, client.top};
    POINT br{client.right, client.bottom};
    if (!ClientToScreen(fg, &tl) || !ClientToScreen(fg, &br)) return false;
    RECT screen_client{tl.x, tl.y, br.x, br.y};
    RECT intersection{};
    return IntersectRect(&intersection, &screen_client, &clip) != FALSE;
  }
  // A null cursor handle cannot distinguish application hiding from a desktop
  // without a mouse. Use device presence to gate the locator; the controller
  // still requires remote pointer input before displaying it.
  // Query hidden, unsuppressed cursors at most once per second and require two
  // successful absent observations. Query failures, RDP
  // (whose devices may be absent from Raw Input), and present mice all disallow
  // fallback and break the sequence of absent observations.
  bool NoPointingDevice() {
    const auto now = std::chrono::steady_clock::now();
    if (now < next_device_check_) return absence_confirmed_;
    next_device_check_ = now + std::chrono::seconds(1);
    const bool absent = DetectDeviceAbsence();
    absence_confirmed_ = absent && absent_before_;
    absent_before_ = absent;
    return absence_confirmed_;
  }

  static bool DetectDeviceAbsence() {
    if (GetSystemMetrics(SM_MOUSEPRESENT) ||
        GetSystemMetrics(SM_REMOTESESSION)) {
      return false;
    }
    UINT count = 0;
    if (GetRawInputDeviceList(nullptr, &count, sizeof(RAWINPUTDEVICELIST)) ==
            static_cast<UINT>(-1) ||
        count > 4096)
      return false;
    if (count == 0) return true;
    std::vector<RAWINPUTDEVICELIST> devices(count);
    const UINT read = GetRawInputDeviceList(devices.data(), &count,
                                            sizeof(RAWINPUTDEVICELIST));
    if (read == static_cast<UINT>(-1) || read > devices.size()) return false;
    for (UINT i = 0; i < read; ++i) {
      if (devices[i].dwType == RIM_TYPEMOUSE) return false;
    }
    return true;
  }

  bool absent_before_ = false;
  bool absence_confirmed_ = false;
  std::chrono::steady_clock::time_point next_device_check_{};
};

}  // namespace crossdesk

#endif
