#ifndef CROSSDESK_CONTROLLER_SMART_MOUSE_CONTROLLER_H_
#define CROSSDESK_CONTROLLER_SMART_MOUSE_CONTROLLER_H_

#include <remote_action.h>

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace crossdesk {

enum class UserMouseMode : uint8_t {
  Smart = 0,       // Automatic desktop <-> game mouse based on remote cursor visibility.
  Controller = 1,  // Always absolute local cursor rendering; ignore remote cursor hide.
  Controlled = 2,  // Always relative locked mouse + host video embedded cursor.
};

inline constexpr UserMouseMode UserMouseModeFromInt(int value) {
  switch (value) {
    case 1:
      return UserMouseMode::Controller;
    case 2:
      return UserMouseMode::Controlled;
    default:
      return UserMouseMode::Smart;
  }
}

enum class SmartMouseLockState : uint8_t {
  Absolute = 0,               // Free absolute pointer; host embed_cursor = false.
  AutoLocked = 1,             // Smart mode auto-locked due to hidden remote cursor.
  ForcedLocked = 2,           // Manually locked via hotkey or Controlled mode.
  SuspendedWaitingClick = 3,  // Lock paused by hotkey/focus/HUD/external release; click video to resume.
};

struct SmartMouseGuards {
  bool connected = false;
  bool relative_mouse_supported = false;
  bool control_enabled = true;    // !view_only && control_mouse
  bool window_active = true;      // Host stream window / app is foreground active
  bool pointer_in_video = false;  // Pointer currently inside valid video content bounds
  bool ui_blocking = false;       // Menu, popover, modal, fullscreen transition, or top bar open

  bool operator==(const SmartMouseGuards& other) const {
    return connected == other.connected &&
           relative_mouse_supported == other.relative_mouse_supported &&
           control_enabled == other.control_enabled &&
           window_active == other.window_active &&
           pointer_in_video == other.pointer_in_video &&
           ui_blocking == other.ui_blocking;
  }
};

struct SmartMouseDecision {
  SmartMouseLockState lock_state = SmartMouseLockState::Absolute;
  bool want_relative_capture = false;
  bool want_host_embed_cursor = false;
  bool should_warp_to_remote = false;
  float warp_remote_x = 0.5f;
  float warp_remote_y = 0.5f;
  bool emit_lock_toast = false;
  bool emit_unlock_toast = false;
  int64_t next_tick_ms = 0;  // Monotonic timestamp for next Tick(), or 0 if idle.
};

// Shared deterministic Smart Mouse state machine used by Desktop and Mobile.
// Zero platform dependencies; caller supplies monotonic milliseconds.
class SmartMouseController {
 public:
  static constexpr int64_t kHiddenDebounceMs = 120;
  static constexpr int64_t kTypingHideGuardMs = 600;

  void Reset(UserMouseMode preserve_mode = UserMouseMode::Smart) {
    user_mode_ = preserve_mode;
    lock_state_ = SmartMouseLockState::Absolute;
    guards_ = {};
    raw_game_hidden_ = false;
    confirmed_game_hidden_ = false;
    typing_suppressed_hide_ = false;
    hidden_since_ms_ = 0;
    last_keyboard_ms_ = -1;
    last_pointer_ms_ = -1;
    user_unlocked_pending_ = false;
    focus_lost_pending_ = false;
    ui_blocking_pending_ = false;
    forced_lock_requested_ = false;
    has_remote_cursor_pos_ = false;
    last_remote_cursor_x_ = 0.5f;
    last_remote_cursor_y_ = 0.5f;
    last_remote_cursor_display_ = -1;
  }

  UserMouseMode user_mode() const { return user_mode_; }
  SmartMouseLockState lock_state() const { return lock_state_; }
  const SmartMouseGuards& guards() const { return guards_; }
  bool is_locked() const { return IsLockedState(lock_state_); }
  bool confirmed_game_hidden() const { return confirmed_game_hidden_; }

  SmartMouseDecision CurrentDecision(int64_t now_ms = 0) const {
    SmartMouseDecision decision;
    decision.lock_state = lock_state_;
    decision.want_relative_capture = IsLockedState(lock_state_);
    decision.want_host_embed_cursor = decision.want_relative_capture;
    decision.next_tick_ms = ComputeNextTickMs(now_ms);
    return decision;
  }

  SmartMouseDecision SetUserMode(UserMouseMode mode, int64_t now_ms) {
    const SmartMouseLockState prev_state = lock_state_;
    user_mode_ = mode;
    user_unlocked_pending_ = false;
    focus_lost_pending_ = false;
    ui_blocking_pending_ = false;
    forced_lock_requested_ = false;
    if (mode == UserMouseMode::Controlled && guards_.ui_blocking) {
      ui_blocking_pending_ = true;
    }
    return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/true);
  }

  SmartMouseDecision SetGuards(const SmartMouseGuards& guards, int64_t now_ms) {
    const SmartMouseLockState prev_state = lock_state_;
    const bool was_connected = guards_.connected;
    const bool was_window_active = guards_.window_active;
    const bool was_ui_blocking = guards_.ui_blocking;
    guards_ = guards;

    if (!guards_.connected && was_connected) {
      raw_game_hidden_ = false;
      confirmed_game_hidden_ = false;
      typing_suppressed_hide_ = false;
      hidden_since_ms_ = 0;
      user_unlocked_pending_ = false;
      focus_lost_pending_ = false;
      ui_blocking_pending_ = false;
      forced_lock_requested_ = false;
      has_remote_cursor_pos_ = false;
      last_remote_cursor_display_ = -1;
    }

    const bool wants_lock = WantsLock();
    if (was_window_active && !guards_.window_active &&
        (IsLockedState(prev_state) || wants_lock)) {
      focus_lost_pending_ = true;
    }
    if (!was_ui_blocking && guards_.ui_blocking &&
        (IsLockedState(prev_state) || wants_lock)) {
      ui_blocking_pending_ = true;
    }

    return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/false);
  }

  SmartMouseDecision OnRemoteCursorState(const CursorState& state,
                                         int selected_display,
                                         int64_t now_ms) {
    const SmartMouseLockState prev_state = lock_state_;

    if (state.position_valid && state.position_update && state.display_id >= 0 &&
        (selected_display < 0 || state.display_id == selected_display) &&
        std::isfinite(state.x) && std::isfinite(state.y)) {
      has_remote_cursor_pos_ = true;
      last_remote_cursor_x_ = std::clamp(state.x, 0.0f, 1.0f);
      last_remote_cursor_y_ = std::clamp(state.y, 0.0f, 1.0f);
      last_remote_cursor_display_ = state.display_id;
    }

    // Ignore unknown/unavailable samples so transient sampling hiccups do not flicker lock state.
    if (state.render_mode == CursorRenderMode::unknown) {
      return Evaluate(now_ms, prev_state, /*allow_toast=*/false, /*from_user_action=*/false);
    }

    const bool is_game_hidden = IsRemoteGameCursorHidden(state);
    if (is_game_hidden) {
      if (!raw_game_hidden_) {
        raw_game_hidden_ = true;
        hidden_since_ms_ = now_ms;
        confirmed_game_hidden_ = false;
        typing_suppressed_hide_ =
            last_keyboard_ms_ >= 0 &&
            now_ms >= last_keyboard_ms_ &&
            (now_ms - last_keyboard_ms_) < kTypingHideGuardMs &&
            last_pointer_ms_ < last_keyboard_ms_;
      }
      UpdateHiddenConfirmation(now_ms);
    } else {
      // Immediate 0ms exit on visible cursor (separate / embedded / legacy-visible / non-game hidden).
      raw_game_hidden_ = false;
      confirmed_game_hidden_ = false;
      typing_suppressed_hide_ = false;
      hidden_since_ms_ = 0;
      if (user_mode_ == UserMouseMode::Smart && !forced_lock_requested_) {
        user_unlocked_pending_ = false;
        focus_lost_pending_ = false;
        ui_blocking_pending_ = false;
      }
    }

    return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/false);
  }

  SmartMouseDecision OnKeyboardActivity(int64_t now_ms) {
    last_keyboard_ms_ = now_ms;
    return CurrentDecision(now_ms);
  }

  SmartMouseDecision OnPointerActivity(int64_t now_ms) {
    const SmartMouseLockState prev_state = lock_state_;
    last_pointer_ms_ = now_ms;
    if (raw_game_hidden_ && typing_suppressed_hide_) {
      // User moved the mouse after typing; start a fresh debounce window so
      // editors/OS that unhide on mouse move can report visible before we lock.
      typing_suppressed_hide_ = false;
      hidden_since_ms_ = now_ms;
      confirmed_game_hidden_ = false;
    }
    return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/false);
  }

  SmartMouseDecision OnToggleShortcut(int64_t now_ms) {
    const SmartMouseLockState prev_state = lock_state_;
    if (!CanEverLock()) {
      return CurrentDecision(now_ms);
    }

    // If currently locked, always allow unlocking regardless of UI/focus state.
    if (IsLockedState(prev_state)) {
      if (user_mode_ == UserMouseMode::Smart &&
          prev_state == SmartMouseLockState::ForcedLocked) {
        forced_lock_requested_ = false;
        if (confirmed_game_hidden_) {
          user_unlocked_pending_ = true;
        }
      } else {
        user_unlocked_pending_ = true;
      }
      return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/true);
    }

    // Do not enter a new lock while window is inactive or UI is blocking.
    if (!guards_.window_active || guards_.ui_blocking) {
      return CurrentDecision(now_ms);
    }

    user_unlocked_pending_ = false;
    focus_lost_pending_ = false;
    ui_blocking_pending_ = false;

    switch (user_mode_) {
      case UserMouseMode::Smart:
        if (!confirmed_game_hidden_) {
          forced_lock_requested_ = true;
        }
        break;
      case UserMouseMode::Controller:
        // Shortcut from Controller mode switches to Controlled mode and locks.
        user_mode_ = UserMouseMode::Controlled;
        forced_lock_requested_ = false;
        break;
      case UserMouseMode::Controlled:
        break;
    }

    // Explicit hotkey lock works even if pointer_in_video wasn't tracked yet
    // (e.g., cursor parked near edge), provided window is active and unblocked.
    return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/true,
                    /*bypass_pointer_region_guard=*/true);
  }

  SmartMouseDecision OnVideoClick(int64_t now_ms) {
    const SmartMouseLockState prev_state = lock_state_;
    last_pointer_ms_ = now_ms;
    if (lock_state_ != SmartMouseLockState::SuspendedWaitingClick) {
      if (raw_game_hidden_ && typing_suppressed_hide_) {
        typing_suppressed_hide_ = false;
        hidden_since_ms_ = now_ms;
        confirmed_game_hidden_ = false;
      }
      return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/false);
    }

    if (!CanEverLock() || !guards_.window_active || guards_.ui_blocking) {
      return CurrentDecision(now_ms);
    }

    user_unlocked_pending_ = false;
    focus_lost_pending_ = false;
    ui_blocking_pending_ = false;
    return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/true,
                    /*bypass_pointer_region_guard=*/true);
  }

  SmartMouseDecision OnExternalLockLost(int64_t now_ms) {
    const SmartMouseLockState prev_state = lock_state_;
    if (!IsLockedState(prev_state)) {
      return CurrentDecision(now_ms);
    }
    user_unlocked_pending_ = true;
    return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/true);
  }

  SmartMouseDecision Tick(int64_t now_ms) {
    const SmartMouseLockState prev_state = lock_state_;
    UpdateHiddenConfirmation(now_ms);
    return Evaluate(now_ms, prev_state, /*allow_toast=*/true, /*from_user_action=*/false);
  }

  static bool IsRemoteGameCursorHidden(const CursorState& state) {
    if (state.render_mode == CursorRenderMode::hidden) {
      return state.hidden_reason == CursorHiddenReason::system_hidden ||
             state.hidden_reason == CursorHiddenReason::confined_by_app;
    }
    if (state.render_mode == CursorRenderMode::legacy) {
      // Legacy hosts predate render_mode/hidden_reason and only report visible.
      return !state.visible;
    }
    return false;
  }

 private:
  static bool IsLockedState(SmartMouseLockState state) {
    return state == SmartMouseLockState::AutoLocked ||
           state == SmartMouseLockState::ForcedLocked;
  }

  bool CanEverLock() const {
    return guards_.connected && guards_.relative_mouse_supported &&
           guards_.control_enabled;
  }

  bool WantsLock() const {
    if (!CanEverLock()) return false;
    switch (user_mode_) {
      case UserMouseMode::Controller:
        return false;
      case UserMouseMode::Controlled:
        return true;
      case UserMouseMode::Smart:
        return forced_lock_requested_ || confirmed_game_hidden_;
    }
    return false;
  }

  void UpdateHiddenConfirmation(int64_t now_ms) {
    if (!raw_game_hidden_ || confirmed_game_hidden_ || typing_suppressed_hide_) {
      return;
    }
    if (now_ms >= hidden_since_ms_ &&
        (now_ms - hidden_since_ms_) >= kHiddenDebounceMs) {
      confirmed_game_hidden_ = true;
    }
  }

  int64_t ComputeNextTickMs(int64_t now_ms) const {
    if (raw_game_hidden_ && !confirmed_game_hidden_ && !typing_suppressed_hide_ &&
        user_mode_ == UserMouseMode::Smart && CanEverLock()) {
      const int64_t target = hidden_since_ms_ + kHiddenDebounceMs;
      return target > now_ms ? target : (now_ms + 1);
    }
    return 0;
  }

  SmartMouseDecision Evaluate(int64_t now_ms,
                              SmartMouseLockState prev_state,
                              bool allow_toast,
                              bool from_user_action,
                              bool bypass_pointer_region_guard = false) {
    SmartMouseLockState next_state = SmartMouseLockState::Absolute;

    if (!CanEverLock() || user_mode_ == UserMouseMode::Controller) {
      next_state = SmartMouseLockState::Absolute;
    } else {
      const bool wants_forced =
          user_mode_ == UserMouseMode::Controlled ||
          (user_mode_ == UserMouseMode::Smart && forced_lock_requested_);
      const bool wants_auto =
          user_mode_ == UserMouseMode::Smart && !forced_lock_requested_ &&
          confirmed_game_hidden_;

      if (wants_forced || wants_auto) {
        const bool suspended_by_pending =
            user_unlocked_pending_ || focus_lost_pending_ || ui_blocking_pending_;
        const bool blocked_by_env = !guards_.window_active || guards_.ui_blocking;
        const bool region_ok =
            IsLockedState(prev_state) || bypass_pointer_region_guard ||
            guards_.pointer_in_video;

        if (suspended_by_pending || blocked_by_env) {
          next_state = SmartMouseLockState::SuspendedWaitingClick;
        } else if (!region_ok) {
          // Pointer is outside video (e.g., black bars / title bar): wait
          // without forcing a click-to-resume toast unless already suspended.
          next_state = prev_state == SmartMouseLockState::SuspendedWaitingClick
                           ? SmartMouseLockState::SuspendedWaitingClick
                           : SmartMouseLockState::Absolute;
        } else {
          next_state = wants_forced ? SmartMouseLockState::ForcedLocked
                                    : SmartMouseLockState::AutoLocked;
        }
      }
    }

    lock_state_ = next_state;

    SmartMouseDecision decision;
    decision.lock_state = lock_state_;
    decision.want_relative_capture = IsLockedState(lock_state_);
    decision.want_host_embed_cursor = decision.want_relative_capture;
    decision.next_tick_ms = ComputeNextTickMs(now_ms);

    const bool was_locked = IsLockedState(prev_state);
    const bool now_locked = IsLockedState(lock_state_);

    if (!was_locked && now_locked) {
      decision.emit_lock_toast = allow_toast;
    } else if (was_locked && !now_locked) {
      // Warp local pointer to the remote cursor's exact position when leaving
      // lock (e.g., opening in-game Esc menu or unlocking via hotkey).
      if (guards_.connected && has_remote_cursor_pos_) {
        decision.should_warp_to_remote = true;
        decision.warp_remote_x = last_remote_cursor_x_;
        decision.warp_remote_y = last_remote_cursor_y_;
      }
      if (allow_toast && from_user_action) {
        decision.emit_unlock_toast = true;
      }
    }

    return decision;
  }

  UserMouseMode user_mode_ = UserMouseMode::Smart;
  SmartMouseLockState lock_state_ = SmartMouseLockState::Absolute;
  SmartMouseGuards guards_{};

  bool raw_game_hidden_ = false;
  bool confirmed_game_hidden_ = false;
  bool typing_suppressed_hide_ = false;
  int64_t hidden_since_ms_ = 0;

  int64_t last_keyboard_ms_ = -1;
  int64_t last_pointer_ms_ = -1;

  bool user_unlocked_pending_ = false;
  bool focus_lost_pending_ = false;
  bool ui_blocking_pending_ = false;
  bool forced_lock_requested_ = false;

  bool has_remote_cursor_pos_ = false;
  float last_remote_cursor_x_ = 0.5f;
  float last_remote_cursor_y_ = 0.5f;
  int last_remote_cursor_display_ = -1;
};

}  // namespace crossdesk

#endif  // CROSSDESK_CONTROLLER_SMART_MOUSE_CONTROLLER_H_
