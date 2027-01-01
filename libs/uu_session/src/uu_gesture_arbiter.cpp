#include "uu_session/uu_gesture_arbiter.h"

#include <algorithm>
#include <cmath>

namespace crossdesk::uu {

namespace {
constexpr int64_t kTapMaxDurationMs = 300;
constexpr int64_t kLongPressThresholdMs = 300;
constexpr int32_t kTouchDragMouseSlot = 1;
constexpr int32_t kLongDragMouseSlot = 2;
constexpr int32_t kVkViewDragMouseSlot = 3;
constexpr float kPi = 3.14159265358979323846f;
}  // namespace

int64_t UuGestureArbiter::NextClickHoldDurationMs() {
  // Deterministic xorshift32 yielding [70, 100) ms per UU Spec §3.2 & §10.3
  prng_state_ ^= prng_state_ << 13;
  prng_state_ ^= prng_state_ >> 17;
  prng_state_ ^= prng_state_ << 5;
  return 70 + static_cast<int64_t>(prng_state_ % 30u);
}

int UuGestureArbiter::ComputeTouchPiecewiseWheelDelta(float raw_delta_px, bool is_horizontal) {
  if (!std::isfinite(raw_delta_px) || raw_delta_px == 0.0f) return 0;
  const float a = std::abs(raw_delta_px);
  float mag = 0.0f;
  if (a < 20.0f) {
    mag = std::ceil(a);
  } else if (a < 40.0f) {
    mag = std::ceil(2.0f * a);
  } else {
    mag = std::ceil(4.0f * a);
  }
  int signed_val = (raw_delta_px < 0.0f) ? -static_cast<int>(mag) : static_cast<int>(mag);
  // UU Spec §3.2: horizontal raw is negated, vertical is preserved
  return is_horizontal ? -signed_val : signed_val;
}

void UuGestureArbiter::SetMode(SessionControlMode new_mode, int64_t now_ms, ReleaseLedger& ledger,
                               std::vector<OutboundCommand>& out) {
  if (mode_ == new_mode) return;
  // UU Spec §3: Must cancel active detectors & flush arbiter before assembling new mode
  CancelAll(now_ms, ledger, out);
  mode_ = new_mode;
}

void UuGestureArbiter::CancelAll(int64_t now_ms, ReleaseLedger& ledger,
                                 std::vector<OutboundCommand>& out) {
  (void)now_ms;
  if (mode_ == SessionControlMode::RawMultiTouch && !pointers_.empty()) {
    // Empty touch_frame cancels active host multi-touch gesture
    OutboundCommand cancel_touch;
    cancel_touch.kind = OutboundCommand::Kind::SendWireAction;
    cancel_touch.bypass_view_only = true;
    cancel_touch.wire_action.type = crossdesk::ControlType::touch_frame;
    out.push_back(std::move(cancel_touch));
  }
  pointers_.clear();
  primary_pointer_id_ = -1;
  secondary_pointer_id_ = -1;
  long_press_armed_ = false;
  long_press_consumed_as_right_click_ = false;
  physical_mouse_intervened_ = false;
  two_finger_ever_armed_ = false;
  right_click_fired_in_gesture_ = false;
  local_pan_only_drag_ = false;
  vk_view_drag_active_ = false;
  vk_view_drag_btn_held_ = false;
  two_finger_kind_ = TwoFingerKind::Unclassified;
  two_finger_start_ms_ = 0;
  prev_pinch_dist_ = 0.0f;
  prev_pinch_focus_x_ = 0.0f;
  prev_pinch_focus_y_ = 0.0f;
  has_prev_pinch_focus_ = false;
  single_finger_pan_after_scale_ = false;
  single_finger_scroll_continuation_ = false;
  flags_ = {};
  pending_clicks_.clear();

  auto flushed = ledger.FlushSource(InputSourceKind::TouchGesture);
  for (auto& cmd : flushed) {
    out.push_back(std::move(cmd));
  }
}

void UuGestureArbiter::EmitAbsoluteMove(float u, float v,
                                        std::vector<OutboundCommand>& out) const {
  if (mode_ == SessionControlMode::ViewOnly) return;
  OutboundCommand cmd;
  cmd.kind = OutboundCommand::Kind::SendWireAction;
  cmd.wire_action.type = crossdesk::ControlType::mouse;
  cmd.wire_action.m = {std::clamp(u, 0.0f, 1.0f),
                       std::clamp(v, 0.0f, 1.0f),
                       0,
                       crossdesk::MouseFlag::move,
                       false,
                       0.0f,
                       0.0f,
                       0};
  out.push_back(std::move(cmd));
}

void UuGestureArbiter::EmitWheel(float u, float v, int dx_units, int dy_units,
                                 std::vector<OutboundCommand>& out) const {
  if (mode_ == SessionControlMode::ViewOnly) return;
  auto push_axis = [&](crossdesk::MouseFlag flag, int units) {
    if (units == 0) return;
    OutboundCommand cmd;
    cmd.kind = OutboundCommand::Kind::SendWireAction;
    cmd.wire_action.type = crossdesk::ControlType::mouse;
    cmd.wire_action.m.x = std::clamp(u, 0.0f, 1.0f);
    cmd.wire_action.m.y = std::clamp(v, 0.0f, 1.0f);
    cmd.wire_action.m.flag = flag;
    cmd.wire_action.m.relative = false;
    if (host_precise_wheel_) {
      cmd.wire_action.m.s = (units > 0) ? 1 : -1;
      cmd.wire_action.m.wheel_delta = units;
    } else {
      const int steps = (units >= 0) ? std::max(1, (units + 60) / 120)
                                     : std::min(-1, (units - 60) / 120);
      cmd.wire_action.m.s = steps;
      cmd.wire_action.m.wheel_delta = 0;
    }
    out.push_back(std::move(cmd));
  };
  const int v_units = invert_wheel_ ? -dy_units : dy_units;
  push_axis(crossdesk::MouseFlag::wheel_horizontal, dx_units);
  push_axis(crossdesk::MouseFlag::wheel_vertical, v_units);
}

void UuGestureArbiter::ScheduleTapClick(LedgerMouseButton button, float u, float v, bool relative,
                                        int64_t now_ms, ReleaseLedger& ledger,
                                        std::vector<OutboundCommand>& out) {
  if (mode_ == SessionControlMode::ViewOnly) return;
  if (!relative) {
    EmitAbsoluteMove(u, v, out);
  }
  const int32_t slot = next_click_slot_++;
  if (next_click_slot_ > 1000000) next_click_slot_ = 100;
  if (auto down_cmd = ledger.AcquireMouseButton(InputSourceKind::TouchGesture, 0, slot, button, u,
                                                v, relative)) {
    out.push_back(std::move(*down_cmd));
  }
  PendingClickRelease pending;
  pending.slot = slot;
  pending.button = button;
  pending.u = u;
  pending.v = v;
  pending.relative = relative;
  pending.release_at_ms = now_ms + NextClickHoldDurationMs();
  pending_clicks_.push_back(pending);
}

void UuGestureArbiter::ReleaseActiveLeftDragBeforeRightClick(UuViewport& viewport,
                                                             ReleaseLedger& ledger,
                                                             std::vector<OutboundCommand>& out) {
  const auto snap = viewport.Snapshot();
  if (flags_.touch_active) {
    flags_.touch_active = false;
    if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::TouchGesture, 0, kTouchDragMouseSlot,
                                           snap.cursor_norm_u, snap.cursor_norm_v)) {
      out.push_back(std::move(*rel));
    }
  }
  if (flags_.long_active) {
    flags_.long_active = false;
    long_press_armed_ = false;
    if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::TouchGesture, 0, kLongDragMouseSlot,
                                           snap.cursor_norm_u, snap.cursor_norm_v)) {
      out.push_back(std::move(*rel));
    }
  }
}

void UuGestureArbiter::HandleRawMultiTouch(TouchEventAction action, int32_t changed_pointer_id,
                                           const std::vector<TouchPointSample>& points,
                                           UuViewport& viewport,
                                           std::vector<OutboundCommand>& out) {
  if (flags_.scale_active) return;
  if (action == TouchEventAction::Cancel) {
    pointers_.clear();
    OutboundCommand cmd;
    cmd.kind = OutboundCommand::Kind::SendWireAction;
    cmd.wire_action.type = crossdesk::ControlType::touch_frame;
    out.push_back(std::move(cmd));
    return;
  }

  OutboundCommand cmd;
  cmd.kind = OutboundCommand::Kind::SendWireAction;
  cmd.wire_action.type = crossdesk::ControlType::touch_frame;

  for (const auto& pt : points) {
    if (static_cast<int>(cmd.wire_action.contacts.size()) >= crossdesk::kMaxTouchContacts) break;
    auto norm = viewport.ScreenToNormalizedDesktop(pt.x_px, pt.y_px);
    if (!norm.has_value()) continue;  // UU Spec §3.3: keep only u,v in [0,1]

    crossdesk::TouchContact contact;
    contact.id = pt.pointer_id;
    contact.x = norm->first;
    contact.y = norm->second;
    if (pt.pointer_id == changed_pointer_id) {
      switch (action) {
        case TouchEventAction::Down:
          contact.phase = crossdesk::TouchPhase::down;
          break;
        case TouchEventAction::Move:
          contact.phase = crossdesk::TouchPhase::move;
          break;
        case TouchEventAction::Up:
          contact.phase = crossdesk::TouchPhase::up;
          break;
        case TouchEventAction::Cancel:
          contact.phase = crossdesk::TouchPhase::cancel;
          break;
      }
    } else {
      contact.phase = (action == TouchEventAction::Move) ? crossdesk::TouchPhase::move
                                                         : crossdesk::TouchPhase::stationary;
    }
    if (pt.is_pen) {
      contact.pen = crossdesk::PenSample{std::clamp(pt.pressure, 0.0f, 1.0f), pt.tilt_x, pt.tilt_y,
                                         pt.pen_flags};
    }
    cmd.wire_action.contacts.push_back(contact);
  }
  if (!cmd.wire_action.contacts.empty() || action == TouchEventAction::Up) {
    out.push_back(std::move(cmd));
  }
}

UuGestureArbiter::TwoFingerKind UuGestureArbiter::ClassifyTwoFingers(const TrackedPointer& p1,
                                                                     const TrackedPointer& p2,
                                                                     int64_t now_ms,
                                                                     const DeviceMetrics& m) {
  const float s = std::max(4.0f, m.scaled_touch_slop_px);
  const float dp1 = std::max(1.0f, m.density);
  const float dp8 = 8.0f * dp1;
  const float dx1 = p1.curr_x - p1.start_x;
  const float dy1 = p1.curr_y - p1.start_y;
  const float dx2 = p2.curr_x - p2.start_x;
  const float dy2 = p2.curr_y - p2.start_y;
  const float len1 = std::hypot(dx1, dy1);
  const float len2 = std::hypot(dx2, dy2);
  const int64_t elapsed = now_ms - two_finger_start_ms_;

  // UU Spec §3.2 Two-Finger Classifier (P.h):
  // 1. Both < slop and < 50ms -> wait
  if (len1 < s && len2 < s && elapsed < 50) {
    return TwoFingerKind::Unclassified;
  }
  // 2. Either < 1dp, other < screenHeight/5, and < 500ms -> wait unless >= 8dp anchored pinch
  const float fifth_h = static_cast<float>(std::max(100, m.container_height_px)) / 5.0f;
  if (len1 < dp1 || len2 < dp1) {
    const float moving = std::max(len1, len2);
    if (moving >= dp8) {
      return TwoFingerKind::Scale;  // 3. 1-finger anchored pinch >= 8dp
    }
    if (moving < fifth_h && elapsed < 500) {
      return TwoFingerKind::Unclassified;
    }
  }
  if (len1 < 1e-3f || len2 < 1e-3f) {
    return TwoFingerKind::Unclassified;
  }
  // 4. Both moving: vector angle > 60 deg => SCALE, <= 60 deg => SCROLL
  const float cos_theta =
      std::clamp((dx1 * dx2 + dy1 * dy2) / (len1 * len2), -1.0f, 1.0f);
  const float angle_deg = std::acos(cos_theta) * (180.0f / kPi);
  return (angle_deg > 60.0f) ? TwoFingerKind::Scale : TwoFingerKind::Scroll;
}

void UuGestureArbiter::OnTouchEvent(TouchEventAction action, int32_t changed_pointer_id,
                                    const std::vector<TouchPointSample>& all_active_points,
                                    int64_t now_ms, const EnhancementSwitches& switches,
                                    UuViewport& viewport, ReleaseLedger& ledger,
                                    std::vector<OutboundCommand>& out) {
  if (mode_ == SessionControlMode::RawMultiTouch) {
    HandleRawMultiTouch(action, changed_pointer_id, all_active_points, viewport, out);
    return;
  }

  if (action == TouchEventAction::Cancel) {
    CancelAll(now_ms, ledger, out);
    viewport.FinishScaleOrPanGesture();
    OutboundCommand vp_cmd;
    vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
    vp_cmd.viewport = viewport.Snapshot();
    out.push_back(std::move(vp_cmd));
    return;
  }

  const auto& m = viewport.Metrics();
  const float slop = std::max(4.0f, m.scaled_touch_slop_px);
  const float half_slop = slop * 0.5f;

  if (action == TouchEventAction::Down) {
    const TouchPointSample* sample = nullptr;
    for (const auto& pt : all_active_points) {
      if (pt.pointer_id == changed_pointer_id) {
        sample = &pt;
        break;
      }
    }
    if (!sample) return;

    TrackedPointer tp;
    tp.id = sample->pointer_id;
    tp.start_x = tp.prev_x = tp.curr_x = sample->x_px;
    tp.start_y = tp.prev_y = tp.curr_y = sample->y_px;
    tp.down_time_ms = tp.last_move_time_ms = now_ms;
    pointers_[tp.id] = tp;

    if (pointers_.size() == 1) {
      primary_pointer_id_ = tp.id;
      secondary_pointer_id_ = -1;
      physical_mouse_intervened_ = false;
      two_finger_ever_armed_ = false;
      right_click_fired_in_gesture_ = false;
      local_pan_only_drag_ = false;
      vk_view_drag_active_ = false;
      vk_view_drag_btn_held_ = false;
      prev_pinch_dist_ = 0.0f;
      prev_pinch_focus_x_ = 0.0f;
      prev_pinch_focus_y_ = 0.0f;
      has_prev_pinch_focus_ = false;
      single_finger_pan_after_scale_ = false;
      single_finger_scroll_continuation_ = false;
      two_finger_kind_ = TwoFingerKind::Unclassified;
      long_press_consumed_as_right_click_ = false;
      long_press_armed_ = (mode_ == SessionControlMode::NormalTouch ||
                           mode_ == SessionControlMode::NormalPointer);
      // In NormalTouch (unzoomed, no keyboard pan), immediately move local cursor to fingertip on touch-down
      if (mode_ == SessionControlMode::NormalTouch && viewport.Snapshot().scale <= 1.001f &&
          m.keyboard_occluded_top_px == 0) {
        if (auto norm = viewport.ScreenToNormalizedDesktop(tp.curr_x, tp.curr_y)) {
          viewport.SetCursorNormalized(norm->first, norm->second);
          OutboundCommand vp_cmd;
          vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
          vp_cmd.viewport = viewport.Snapshot();
          out.push_back(std::move(vp_cmd));
        }
      }
    } else if (pointers_.size() == 2) {
      secondary_pointer_id_ = tp.id;
      two_finger_ever_armed_ = true;
      long_press_armed_ = false;
      two_finger_start_ms_ = now_ms;
      single_finger_pan_after_scale_ = false;
      single_finger_scroll_continuation_ = false;

      // UU Spec §3.1: Second finger entering ends Touch Mode 1-finger drag (if not converted to right-click)
      if (mode_ == SessionControlMode::NormalTouch && flags_.touch_active) {
        // Keep armed for possible TOUCH_MOVE + 2nd finger short tap right-click,
        // but pause further 1-finger drag moves.
      }
      auto it1 = pointers_.find(primary_pointer_id_);
      auto it2 = pointers_.find(secondary_pointer_id_);
      if (it1 == pointers_.end() || it2 == pointers_.end() || it1 == it2) {
        auto iter = pointers_.begin();
        primary_pointer_id_ = iter->first;
        ++iter;
        secondary_pointer_id_ = iter->first;
        it1 = pointers_.find(primary_pointer_id_);
        it2 = pointers_.find(secondary_pointer_id_);
      }
      if (it1 != pointers_.end() && it2 != pointers_.end()) {
        // Sync current coordinates of the already-down finger from this touch batch if present.
        for (const auto& pt : all_active_points) {
          if (pt.pointer_id == it1->first) {
            it1->second.curr_x = pt.x_px;
            it1->second.curr_y = pt.y_px;
            break;
          }
        }
        // Reset start/prev positions at 2-finger entry for clean vector classification / zero-jump pinch resume.
        it1->second.start_x = it1->second.prev_x = it1->second.curr_x;
        it1->second.start_y = it1->second.prev_y = it1->second.curr_y;
        it2->second.start_x = it2->second.prev_x = it2->second.curr_x;
        it2->second.start_y = it2->second.prev_y = it2->second.curr_y;
        prev_pinch_dist_ = std::hypot(it1->second.curr_x - it2->second.curr_x,
                                      it1->second.curr_y - it2->second.curr_y);
        if (flags_.scale_active) {
          // Seamlessly resume 2-finger pinch after a 1-finger pan continuation!
          two_finger_kind_ = TwoFingerKind::Scale;
          prev_pinch_focus_x_ = (it1->second.curr_x + it2->second.curr_x) * 0.5f;
          prev_pinch_focus_y_ = (it1->second.curr_y + it2->second.curr_y) * 0.5f;
          has_prev_pinch_focus_ = true;
        } else {
          two_finger_kind_ = TwoFingerKind::Unclassified;
          has_prev_pinch_focus_ = false;
        }
      }
    } else {
      long_press_armed_ = false;
    }
    return;
  }

  if (action == TouchEventAction::Move) {
    for (const auto& pt : all_active_points) {
      auto it = pointers_.find(pt.pointer_id);
      if (it == pointers_.end()) continue;
      auto& tp = it->second;
      tp.prev_x = tp.curr_x;
      tp.prev_y = tp.curr_y;
      tp.curr_x = pt.x_px;
      tp.curr_y = pt.y_px;
      const float adx = std::abs(tp.curr_x - tp.start_x);
      const float ady = std::abs(tp.curr_y - tp.start_y);
      tp.max_axis_drift = std::max({tp.max_axis_drift, adx, ady});
      const int64_t dt = std::max<int64_t>(1, now_ms - tp.last_move_time_ms);
      tp.last_vel_px_per_sec =
          (std::hypot(tp.curr_x - tp.prev_x, tp.curr_y - tp.prev_y) * 1000.0f) /
          static_cast<float>(dt);
      tp.last_move_time_ms = now_ms;
    }

    // Check long-press half-slop guard
    if (long_press_armed_ && pointers_.size() == 1) {
      const auto& p1 = pointers_[primary_pointer_id_];
      if (p1.max_axis_drift > half_slop || flags_.scroll_active || flags_.scale_active) {
        long_press_armed_ = false;
      }
    }

    // 1-Finger Move Handling
    if (pointers_.size() == 1) {
      auto it = pointers_.find(primary_pointer_id_);
      if (it == pointers_.end()) it = pointers_.begin();
      auto& p = it->second;
      const float dx = p.curr_x - p.prev_x;
      const float dy = p.curr_y - p.prev_y;
      if (dx == 0.0f && dy == 0.0f) return;

      // Remaining 1-finger scroll continuation (>= 50 px/s)
      if (single_finger_scroll_continuation_ && flags_.scroll_active) {
        if (p.last_vel_px_per_sec >= 50.0f) {
          const bool horiz = std::abs(dx) > std::abs(dy);
          const int units = ComputeTouchPiecewiseWheelDelta(horiz ? dx : dy, horiz);
          const auto snap = viewport.Snapshot();
          EmitWheel(snap.cursor_norm_u, snap.cursor_norm_v, horiz ? units : 0, horiz ? 0 : units,
                    out);
        } else {
          single_finger_scroll_continuation_ = false;
          flags_.scroll_active = false;
        }
        return;
      }

      // Seamless 1-finger viewport pan continuation after lifting one pinch finger
      if (single_finger_pan_after_scale_ && flags_.scale_active) {
        const bool clamp = viewport.Snapshot().scale >= 1.0f - 0.001f;
        viewport.ApplyPanDelta(dx, dy, clamp);
        OutboundCommand vp_cmd;
        vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
        vp_cmd.viewport = viewport.Snapshot();
        out.push_back(std::move(vp_cmd));
        return;
      }

      if (two_finger_ever_armed_) {
        // If already zoomed and user aborted a 2-finger gesture without right-clicking
        // or scrolling, allow dragging the remaining finger to pan in Touch / ViewOnly mode.
        if (!right_click_fired_in_gesture_ && !flags_.scroll_active && !flags_.touch_active &&
            !flags_.long_active &&
            (mode_ == SessionControlMode::NormalTouch || mode_ == SessionControlMode::ViewOnly) &&
            viewport.Snapshot().scale > 1.001f) {
          const float dist = std::hypot(p.curr_x - p.start_x, p.curr_y - p.start_y);
          if (!local_pan_only_drag_ && dist >= slop) {
            local_pan_only_drag_ = true;
          }
          if (local_pan_only_drag_) {
            viewport.ApplyPanDelta(dx, dy, true);
            OutboundCommand vp_cmd;
            vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
            vp_cmd.viewport = viewport.Snapshot();
            out.push_back(std::move(vp_cmd));
          }
        }
        return;  // Pause 1-finger remote pointer/drag after multi-finger interaction
      }

      // Active Long-Press Drag
      if (flags_.long_active && mode_ != SessionControlMode::ViewOnly) {
        if (mode_ == SessionControlMode::NormalPointer) {
          auto [u, v] =
              viewport.MoveCursorByScreenDelta(dx * pointer_speed_, dy * pointer_speed_);
          EmitAbsoluteMove(u, v, out);
          OutboundCommand vp_cmd;
          vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
          vp_cmd.viewport = viewport.Snapshot();
          out.push_back(std::move(vp_cmd));
        } else if (auto norm = viewport.ScreenToNormalizedDesktop(p.curr_x, p.curr_y)) {
          viewport.SetCursorNormalized(norm->first, norm->second);
          EmitAbsoluteMove(norm->first, norm->second, out);
          OutboundCommand vp_cmd;
          vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
          vp_cmd.viewport = viewport.Snapshot();
          out.push_back(std::move(vp_cmd));
        }
        return;
      }

      // View-Only or KeymappingVk Blank Space
      if (mode_ == SessionControlMode::ViewOnly) {
        viewport.ApplyPanDelta(dx, dy, true);
        OutboundCommand vp_cmd;
        vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
        vp_cmd.viewport = viewport.Snapshot();
        out.push_back(std::move(vp_cmd));
        return;
      }

      if (mode_ == SessionControlMode::KeymappingVk) {
        // Blank-space 3D camera / game_view_control drag in VK mode
        if (vk_view_.has_config && !vk_view_.is_open) {
          return;
        }
        if (vk_view_.right_half_only && p.start_x < static_cast<float>(m.container_width_px) * 0.5f) {
          return;
        }
        const float dist = std::hypot(p.curr_x - p.start_x, p.curr_y - p.start_y);
        if (!vk_view_drag_active_ && dist < std::max(2.0f, slop * 0.35f)) {
          return;
        }
        vk_view_drag_active_ = true;

        const int held_btn = right_mouse_default_ ? 2 : vk_view_.drag_button;
        if (held_btn != 0 && !vk_view_drag_btn_held_) {
          vk_view_drag_btn_held_ = true;
          auto snap = viewport.Snapshot();
          float btn_u = snap.cursor_norm_u;
          float btn_v = snap.cursor_norm_v;
          if (vk_view_.move_to_click) {
            if (auto norm = viewport.ScreenToNormalizedDesktop(p.start_x, p.start_y)) {
              btn_u = norm->first;
              btn_v = norm->second;
              viewport.SetCursorNormalized(btn_u, btn_v);
              EmitAbsoluteMove(btn_u, btn_v, out);
            }
          }
          const LedgerMouseButton mb = (held_btn == 2)   ? LedgerMouseButton::Right
                                       : (held_btn == 3) ? LedgerMouseButton::Middle
                                                         : LedgerMouseButton::Left;
          if (auto down_cmd = ledger.AcquireMouseButton(InputSourceKind::TouchGesture, 0,
                                                        kVkViewDragMouseSlot, mb, btn_u, btn_v,
                                                        false)) {
            out.push_back(std::move(*down_cmd));
          }
        }

        const float cam_factor = static_cast<float>(vk_camera_sens_) / 50.0f;
        const float sx = dx * pointer_speed_ * vk_view_.sens_x * cam_factor;
        const float sy = dy * pointer_speed_ * vk_view_.sens_y * cam_factor;
        if (host_relative_mouse_) {
          OutboundCommand rel;
          rel.kind = OutboundCommand::Kind::SendRelativeMouse;
          rel.mouse_flag = static_cast<int>(crossdesk::MouseFlag::move);
          rel.rel_dx = sx;
          rel.rel_dy = sy;
          out.push_back(std::move(rel));
        } else {
          auto [u, v] = viewport.MoveCursorByScreenDelta(sx, sy);
          EmitAbsoluteMove(u, v, out);
        }
        return;
      }

      // Normal Pointer Mode: no slop startup gate!
      if (mode_ == SessionControlMode::NormalPointer) {
        flags_.pointer_active = true;
        if (!viewport.CursorVisible() && host_relative_mouse_) {
          const float sdx = dx * pointer_speed_;
          const float sdy = dy * pointer_speed_;
          OutboundCommand rel;
          rel.kind = OutboundCommand::Kind::SendRelativeMouse;
          rel.mouse_flag = static_cast<int>(crossdesk::MouseFlag::move);
          rel.rel_dx = (sdx > 0.0f) ? std::ceil(sdx) : std::floor(sdx);
          rel.rel_dy = (sdy > 0.0f) ? std::ceil(sdy) : std::floor(sdy);
          out.push_back(std::move(rel));
        } else {
          auto [u, v] =
              viewport.MoveCursorByScreenDelta(dx * pointer_speed_, dy * pointer_speed_);
          EmitAbsoluteMove(u, v, out);
          OutboundCommand vp_cmd;
          vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
          vp_cmd.viewport = viewport.Snapshot();
          out.push_back(std::move(vp_cmd));
        }
        return;
      }

      // Normal Touch Mode: starts drag once Euclidean displacement >= slop
      if (mode_ == SessionControlMode::NormalTouch && !long_press_consumed_as_right_click_) {
        const float dist = std::hypot(p.curr_x - p.start_x, p.curr_y - p.start_y);
        if (!flags_.touch_active && !local_pan_only_drag_ && dist >= slop &&
            !flags_.scroll_active && !flags_.long_active && !flags_.scale_active) {
          long_press_armed_ = false;
          // UU Spec §3.1: When zoomed > 1x or keyboard occludes frame, 1-finger drag pans locally!
          if (viewport.Snapshot().scale > 1.001f || m.keyboard_occluded_top_px > 0) {
            local_pan_only_drag_ = true;
          } else if (auto start_norm = viewport.ScreenToNormalizedDesktop(p.start_x, p.start_y)) {
            flags_.touch_active = true;
            viewport.SetCursorNormalized(start_norm->first, start_norm->second);
            EmitAbsoluteMove(start_norm->first, start_norm->second, out);
            OutboundCommand vp_cmd;
            vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
            vp_cmd.viewport = viewport.Snapshot();
            out.push_back(std::move(vp_cmd));
            if (auto down_cmd = ledger.AcquireMouseButton(
                    InputSourceKind::TouchGesture, 0, kTouchDragMouseSlot, DefaultTapButton(),
                    start_norm->first, start_norm->second, false)) {
              out.push_back(std::move(*down_cmd));
            }
          }
        }
        if (local_pan_only_drag_) {
          viewport.ApplyPanDelta(dx, dy, true);
          OutboundCommand vp_cmd;
          vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
          vp_cmd.viewport = viewport.Snapshot();
          out.push_back(std::move(vp_cmd));
        } else if (flags_.touch_active) {
          if (auto norm = viewport.ScreenToNormalizedDesktop(p.curr_x, p.curr_y)) {
            viewport.SetCursorNormalized(norm->first, norm->second);
            EmitAbsoluteMove(norm->first, norm->second, out);
            OutboundCommand vp_cmd;
            vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
            vp_cmd.viewport = viewport.Snapshot();
            out.push_back(std::move(vp_cmd));
          }
        }
      }
      return;
    }

    // 2-Finger Move Handling (Classifier -> SCALE + PAN vs SCROLL)
    if (pointers_.size() >= 2) {
      auto it1 = pointers_.find(primary_pointer_id_);
      auto it2 = pointers_.find(secondary_pointer_id_);
      if (it1 == pointers_.end() || it2 == pointers_.end()) return;
      const auto& p1 = it1->second;
      const auto& p2 = it2->second;

      // Do not classify 2-finger scroll/scale if primary finger is already in an active drag
      if (flags_.touch_active || flags_.long_active) {
        return;
      }
      if (mode_ == SessionControlMode::KeymappingVk && !vk_pinch_zoom_allowed_) {
        return;
      }

      if (two_finger_kind_ == TwoFingerKind::Unclassified) {
        two_finger_kind_ = ClassifyTwoFingers(p1, p2, now_ms, m);
        if (two_finger_kind_ == TwoFingerKind::Scale && !flags_.scroll_active &&
            !flags_.long_active) {
          flags_.scale_active = true;
          prev_pinch_dist_ = std::hypot(p1.curr_x - p2.curr_x, p1.curr_y - p2.curr_y);
          prev_pinch_focus_x_ = (p1.curr_x + p2.curr_x) * 0.5f;
          prev_pinch_focus_y_ = (p1.curr_y + p2.curr_y) * 0.5f;
          has_prev_pinch_focus_ = true;
        } else if (two_finger_kind_ == TwoFingerKind::Scroll &&
                   mode_ != SessionControlMode::ViewOnly && !flags_.scale_active &&
                   !flags_.long_active) {
          flags_.scroll_active = true;
        }
      }

      if (flags_.scale_active) {
        const float curr_dist = std::hypot(p1.curr_x - p2.curr_x, p1.curr_y - p2.curr_y);
        const float focus_x = (p1.curr_x + p2.curr_x) * 0.5f;
        const float focus_y = (p1.curr_y + p2.curr_y) * 0.5f;
        if (!has_prev_pinch_focus_) {
          prev_pinch_focus_x_ = focus_x;
          prev_pinch_focus_y_ = focus_y;
          has_prev_pinch_focus_ = true;
        }
        bool updated = false;
        if (prev_pinch_dist_ > 1.0f && curr_dist > 1.0f) {
          updated = viewport.ApplyPinchScaleFactor(curr_dist / prev_pinch_dist_,
                                                   prev_pinch_focus_x_, prev_pinch_focus_y_);
          prev_pinch_dist_ = curr_dist;
        }
        // Focal-point translation keeps both fingers locked to their touched desktop pixels
        // during simultaneous 2-finger pinch + pan (and pure 2-finger pan when scaleActive).
        const float pan_dx = focus_x - prev_pinch_focus_x_;
        const float pan_dy = focus_y - prev_pinch_focus_y_;
        if (pan_dx != 0.0f || pan_dy != 0.0f) {
          viewport.ApplyPanDelta(pan_dx, pan_dy, false);
          updated = true;
        }
        prev_pinch_focus_x_ = focus_x;
        prev_pinch_focus_y_ = focus_y;
        if (updated) {
          OutboundCommand vp_cmd;
          vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
          vp_cmd.viewport = viewport.Snapshot();
          out.push_back(std::move(vp_cmd));
        }
      } else if (flags_.scroll_active && mode_ != SessionControlMode::ViewOnly) {
        // UU Spec §3.2: Pick finger with larger frame Euclidean length, then dominant axis (tie -> Y)
        const float dx1 = p1.curr_x - p1.prev_x;
        const float dy1 = p1.curr_y - p1.prev_y;
        const float dx2 = p2.curr_x - p2.prev_x;
        const float dy2 = p2.curr_y - p2.prev_y;
        const float len1 = std::hypot(dx1, dy1);
        const float len2 = std::hypot(dx2, dy2);
        const float chosen_dx = (len1 >= len2) ? dx1 : dx2;
        const float chosen_dy = (len1 >= len2) ? dy1 : dy2;
        const bool horiz = std::abs(chosen_dx) > std::abs(chosen_dy);
        const int units =
            ComputeTouchPiecewiseWheelDelta(horiz ? chosen_dx : chosen_dy, horiz);
        if (units != 0) {
          const auto snap = viewport.Snapshot();
          EmitWheel(snap.cursor_norm_u, snap.cursor_norm_v, horiz ? units : 0, horiz ? 0 : units,
                    out);
        }
      }
    }
    return;
  }

  if (action == TouchEventAction::Up) {
    auto it = pointers_.find(changed_pointer_id);
    if (it == pointers_.end()) return;
    const TrackedPointer lifted = it->second;
    pointers_.erase(it);

    // Check 5 Right-Click Sources when 2nd finger lifts (or 1st lifts during 2-finger tap)
    if (two_finger_ever_armed_ && !right_click_fired_in_gesture_ && !flags_.scroll_active &&
        !flags_.scale_active && mode_ != SessionControlMode::ViewOnly &&
        mode_ != SessionControlMode::KeymappingVk) {
      const int64_t dur = now_ms - lifted.down_time_ms;
      // Sources 3/4/5: 2nd finger short tap while 1st finger moving/dragging
      if (changed_pointer_id == secondary_pointer_id_ && dur < kTapMaxDurationMs &&
          lifted.max_axis_drift <= slop &&
          (flags_.pointer_active || flags_.touch_active || flags_.long_active)) {
        right_click_fired_in_gesture_ = true;
        ReleaseActiveLeftDragBeforeRightClick(viewport, ledger, out);
        const auto snap = viewport.Snapshot();
        ScheduleTapClick(LedgerMouseButton::Right, snap.cursor_norm_u, snap.cursor_norm_v, false,
                         now_ms, ledger, out);
      } else if (dur < kTapMaxDurationMs && lifted.max_axis_drift <= slop) {
        // Sources 1/2: SIMPLE_TAP (Pointer Mode) & TOUCH_TAP (Touch Mode)
        if (mode_ == SessionControlMode::NormalTouch) {
          // TOUCH_TAP fires when 2nd finger lifts (<300ms) while 1st finger <= s/2, at 1st finger start
          auto it1 = pointers_.find(primary_pointer_id_);
          if (changed_pointer_id == secondary_pointer_id_ && it1 != pointers_.end() &&
              it1->second.max_axis_drift <= half_slop) {
            if (auto norm = viewport.ScreenToNormalizedDesktop(it1->second.start_x,
                                                               it1->second.start_y)) {
              right_click_fired_in_gesture_ = true;
              ReleaseActiveLeftDragBeforeRightClick(viewport, ledger, out);
              viewport.SetCursorNormalized(norm->first, norm->second);
              ScheduleTapClick(LedgerMouseButton::Right, norm->first, norm->second, false, now_ms,
                               ledger, out);
              OutboundCommand vp_cmd;
              vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
              vp_cmd.viewport = viewport.Snapshot();
              out.push_back(std::move(vp_cmd));
            }
          }
        } else if (mode_ == SessionControlMode::NormalPointer && pointers_.empty()) {
          // SIMPLE_TAP fires on final UP
          right_click_fired_in_gesture_ = true;
          const auto snap = viewport.Snapshot();
          ScheduleTapClick(LedgerMouseButton::Right, snap.cursor_norm_u, snap.cursor_norm_v,
                           !snap.cursor_visible && host_relative_mouse_, now_ms, ledger, out);
        }
      }
    }

    // Transition from 3+ fingers down to 2 fingers remaining: re-anchor active pair cleanly
    if (pointers_.size() == 2) {
      if (pointers_.find(primary_pointer_id_) == pointers_.end() ||
          pointers_.find(secondary_pointer_id_) == pointers_.end()) {
        auto iter = pointers_.begin();
        primary_pointer_id_ = iter->first;
        ++iter;
        secondary_pointer_id_ = iter->first;
      }
      auto it1 = pointers_.find(primary_pointer_id_);
      auto it2 = pointers_.find(secondary_pointer_id_);
      if (it1 != pointers_.end() && it2 != pointers_.end()) {
        for (const auto& pt : all_active_points) {
          if (pt.pointer_id == it1->first) {
            it1->second.curr_x = pt.x_px;
            it1->second.curr_y = pt.y_px;
          } else if (pt.pointer_id == it2->first) {
            it2->second.curr_x = pt.x_px;
            it2->second.curr_y = pt.y_px;
          }
        }
        it1->second.prev_x = it1->second.curr_x;
        it1->second.prev_y = it1->second.curr_y;
        it2->second.prev_x = it2->second.curr_x;
        it2->second.prev_y = it2->second.curr_y;
        if (flags_.scale_active) {
          prev_pinch_dist_ = std::hypot(it1->second.curr_x - it2->second.curr_x,
                                        it1->second.curr_y - it2->second.curr_y);
          prev_pinch_focus_x_ = (it1->second.curr_x + it2->second.curr_x) * 0.5f;
          prev_pinch_focus_y_ = (it1->second.curr_y + it2->second.curr_y) * 0.5f;
          has_prev_pinch_focus_ = true;
        }
      }
    }

    // Transition from 2 fingers down to 1 finger remaining
    if (pointers_.size() == 1) {
      auto& rem = pointers_.begin()->second;
      primary_pointer_id_ = rem.id;
      secondary_pointer_id_ = -1;
      // Sync remaining finger's latest coordinates from this Up batch to avoid any 1-frame jump.
      for (const auto& pt : all_active_points) {
        if (pt.pointer_id == rem.id) {
          rem.curr_x = pt.x_px;
          rem.curr_y = pt.y_px;
          break;
        }
      }
      rem.prev_x = rem.curr_x;
      rem.prev_y = rem.curr_y;

      if (flags_.scale_active) {
        // Keep scale_active armed so lifting one pinch finger seamlessly transitions
        // to 1-finger viewport panning (and FinishScaleOrPanGesture runs on final UP).
        single_finger_pan_after_scale_ = true;
        has_prev_pinch_focus_ = false;
      } else if (flags_.scroll_active) {
        single_finger_scroll_continuation_ = (rem.last_vel_px_per_sec >= 50.0f);
        if (!single_finger_scroll_continuation_) {
          flags_.scroll_active = false;
        }
      } else if (two_finger_ever_armed_ && !right_click_fired_in_gesture_ &&
                 !flags_.touch_active && !flags_.long_active &&
                 (mode_ == SessionControlMode::NormalTouch ||
                  mode_ == SessionControlMode::ViewOnly) &&
                 viewport.Snapshot().scale > 1.001f) {
        rem.start_x = rem.curr_x;
        rem.start_y = rem.curr_y;
      }
    }

    // Final finger lifted
    if (pointers_.empty()) {
      long_press_armed_ = false;
      // Single-finger tap check (<300ms, <= slop, no two-finger, no scroll/scale/drag, no physical mouse)
      if (!two_finger_ever_armed_ && !right_click_fired_in_gesture_ &&
          !long_press_consumed_as_right_click_ && !flags_.touch_active && !flags_.long_active &&
          !flags_.scroll_active && !flags_.scale_active && !local_pan_only_drag_ &&
          !physical_mouse_intervened_ &&
          (mode_ == SessionControlMode::NormalTouch ||
           mode_ == SessionControlMode::NormalPointer)) {
        const int64_t dur = now_ms - lifted.down_time_ms;
        if (dur < kTapMaxDurationMs && lifted.max_axis_drift <= slop) {
          float target_u = 0.5f;
          float target_v = 0.5f;
          bool valid_target = false;
          bool use_relative = false;

          if (mode_ == SessionControlMode::NormalPointer) {
            const auto snap = viewport.Snapshot();
            target_u = snap.cursor_norm_u;
            target_v = snap.cursor_norm_v;
            use_relative = !snap.cursor_visible && host_relative_mouse_;
            valid_target = true;
          } else if (auto norm =
                         viewport.ScreenToNormalizedDesktop(lifted.start_x, lifted.start_y)) {
            target_u = norm->first;
            target_v = norm->second;
            valid_target = true;
          }

          if (valid_target) {
            // UU Spec §3.1: Reuse 1st tap exact coordinates on double-tap (<300ms and <=slop)
            if ((now_ms - last_tap_time_ms_) < kTapMaxDurationMs &&
                std::hypot(lifted.start_x - last_tap_screen_x_,
                           lifted.start_y - last_tap_screen_y_) <= slop) {
              target_u = last_tap_norm_u_;
              target_v = last_tap_norm_v_;
            } else {
              last_tap_screen_x_ = lifted.start_x;
              last_tap_screen_y_ = lifted.start_y;
              last_tap_norm_u_ = target_u;
              last_tap_norm_v_ = target_v;
            }
            last_tap_time_ms_ = now_ms;
            if (!use_relative) {
              viewport.SetCursorNormalized(target_u, target_v);
            }
            ScheduleTapClick(DefaultTapButton(), target_u, target_v, use_relative, now_ms, ledger,
                             out);
            if (!use_relative) {
              OutboundCommand vp_cmd;
              vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
              vp_cmd.viewport = viewport.Snapshot();
              out.push_back(std::move(vp_cmd));
            }
          }
        }
      }

      // Release any held VK 3D camera drag mouse button, or allow blank-space menu tap if permitted
      if (mode_ == SessionControlMode::KeymappingVk) {
        const auto vk_snap = viewport.Snapshot();
        if (vk_view_drag_btn_held_) {
          vk_view_drag_btn_held_ = false;
          if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::TouchGesture, 0,
                                                 kVkViewDragMouseSlot, vk_snap.cursor_norm_u,
                                                 vk_snap.cursor_norm_v)) {
            out.push_back(std::move(*rel));
          }
        } else if (!vk_view_drag_active_ && !two_finger_ever_armed_ && !flags_.scale_active &&
                   !vk_view_.game_touch_forbidden) {
          const int64_t dur = now_ms - lifted.down_time_ms;
          if (dur < kTapMaxDurationMs && lifted.max_axis_drift <= slop) {
            if (auto norm = viewport.ScreenToNormalizedDesktop(lifted.start_x, lifted.start_y)) {
              viewport.SetCursorNormalized(norm->first, norm->second);
              ScheduleTapClick(DefaultTapButton(), norm->first, norm->second, false, now_ms, ledger,
                               out);
              OutboundCommand vp_cmd;
              vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
              vp_cmd.viewport = viewport.Snapshot();
              out.push_back(std::move(vp_cmd));
            }
          }
        }
        vk_view_drag_active_ = false;
      }

      // Release any held touch drag or long-press drag button
      const auto snap = viewport.Snapshot();
      if (flags_.touch_active) {
        if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::TouchGesture, 0,
                                               kTouchDragMouseSlot, snap.cursor_norm_u,
                                               snap.cursor_norm_v)) {
          out.push_back(std::move(*rel));
        }
      }
      if (flags_.long_active) {
        if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::TouchGesture, 0,
                                               kLongDragMouseSlot, snap.cursor_norm_u,
                                               snap.cursor_norm_v)) {
          out.push_back(std::move(*rel));
        }
      }

      const bool had_viewport_gesture = flags_.scale_active || local_pan_only_drag_;
      flags_ = {};
      local_pan_only_drag_ = false;
      prev_pinch_dist_ = 0.0f;
      prev_pinch_focus_x_ = 0.0f;
      prev_pinch_focus_y_ = 0.0f;
      has_prev_pinch_focus_ = false;
      single_finger_pan_after_scale_ = false;
      single_finger_scroll_continuation_ = false;
      two_finger_kind_ = TwoFingerKind::Unclassified;
      primary_pointer_id_ = -1;
      secondary_pointer_id_ = -1;

      if (had_viewport_gesture) {
        viewport.FinishScaleOrPanGesture();
        OutboundCommand vp_cmd;
        vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
        vp_cmd.viewport = viewport.Snapshot();
        out.push_back(std::move(vp_cmd));
      }
    }
  }
}

int64_t UuGestureArbiter::Tick(int64_t now_ms, const EnhancementSwitches& switches,
                               UuViewport& viewport, ReleaseLedger& ledger,
                               std::vector<OutboundCommand>& out) {
  // 1. Fire pending [70, 100)ms click releases
  for (auto it = pending_clicks_.begin(); it != pending_clicks_.end();) {
    if (now_ms >= it->release_at_ms) {
      if (auto rel =
              ledger.ReleaseMouseSlot(InputSourceKind::TouchGesture, 0, it->slot, it->u, it->v)) {
        if (it->button == LedgerMouseButton::Left && !it->relative &&
            rel->kind == OutboundCommand::Kind::SendWireAction &&
            rel->wire_action.type == crossdesk::ControlType::mouse &&
            rel->wire_action.m.flag == crossdesk::MouseFlag::left_up) {
          rel->wire_action.mouse_click_compatibility = true;
        }
        out.push_back(std::move(*rel));
      }
      it = pending_clicks_.erase(it);
    } else {
      ++it;
    }
  }

  // 2. Check 300ms single-finger long press
  if (long_press_armed_ && pointers_.size() == 1 && !flags_.scroll_active &&
      !flags_.scale_active && !flags_.touch_active && !flags_.long_active) {
    const auto it = pointers_.find(primary_pointer_id_);
    if (it != pointers_.end()) {
      const auto& p = it->second;
      const float half_slop = std::max(2.0f, viewport.Metrics().scaled_touch_slop_px * 0.5f);
      if (p.max_axis_drift > half_slop) {
        long_press_armed_ = false;
      } else if ((now_ms - p.down_time_ms) >= kLongPressThresholdMs) {
        long_press_armed_ = false;
        float target_u = viewport.Snapshot().cursor_norm_u;
        float target_v = viewport.Snapshot().cursor_norm_v;
        bool ok = true;
        if (mode_ == SessionControlMode::NormalTouch) {
          auto norm = viewport.ScreenToNormalizedDesktop(p.curr_x, p.curr_y);
          if (norm.has_value()) {
            target_u = norm->first;
            target_v = norm->second;
            viewport.SetCursorNormalized(target_u, target_v);
          } else {
            ok = false;
          }
        }
        if (ok && mode_ != SessionControlMode::ViewOnly) {
          OutboundCommand hap;
          hap.kind = OutboundCommand::Kind::TriggerHaptic;
          out.push_back(std::move(hap));

          if (switches.single_finger_long_press_right_click) {
            // D5 Optional Enhancement: 300ms single-finger long press triggers Right-Click
            long_press_consumed_as_right_click_ = true;
            ScheduleTapClick(LedgerMouseButton::Right, target_u, target_v, false, now_ms, ledger,
                             out);
          } else {
            // Default UU Legacy Spec §3.1: 300ms long-press presses default mouse button & drags
            flags_.long_active = true;
            EmitAbsoluteMove(target_u, target_v, out);
            if (auto down_cmd = ledger.AcquireMouseButton(
                    InputSourceKind::TouchGesture, 0, kLongDragMouseSlot, DefaultTapButton(),
                    target_u, target_v, false)) {
              out.push_back(std::move(*down_cmd));
            }
          }
          OutboundCommand vp_cmd;
          vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
          vp_cmd.viewport = viewport.Snapshot();
          out.push_back(std::move(vp_cmd));
        }
      }
    }
  }

  // Compute earliest next wakeup timestamp
  int64_t earliest = 0;
  for (const auto& pc : pending_clicks_) {
    earliest = (earliest == 0) ? pc.release_at_ms : std::min(earliest, pc.release_at_ms);
  }
  if (long_press_armed_ && pointers_.size() == 1) {
    auto it = pointers_.find(primary_pointer_id_);
    if (it != pointers_.end()) {
      const int64_t lp_due = it->second.down_time_ms + kLongPressThresholdMs;
      earliest = (earliest == 0) ? lp_due : std::min(earliest, lp_due);
    }
  }
  return earliest;
}

void UuGestureArbiter::OnVirtualMouseMoveDelta(float dx_px, float dy_px, UuViewport& viewport,
                                               std::vector<OutboundCommand>& out) {
  if (mode_ == SessionControlMode::ViewOnly) return;
  auto [u, v] = viewport.MoveCursorByScreenDelta(dx_px * pointer_speed_, dy_px * pointer_speed_);
  EmitAbsoluteMove(u, v, out);
  OutboundCommand vp_cmd;
  vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
  vp_cmd.viewport = viewport.Snapshot();
  out.push_back(std::move(vp_cmd));
}

void UuGestureArbiter::OnVirtualMouseButton(LedgerMouseButton button, bool is_down,
                                            UuViewport& viewport, ReleaseLedger& ledger,
                                            std::vector<OutboundCommand>& out) {
  const auto snap = viewport.Snapshot();
  const int32_t slot = static_cast<int32_t>(button);
  if (is_down) {
    if (mode_ == SessionControlMode::ViewOnly) return;
    EmitAbsoluteMove(snap.cursor_norm_u, snap.cursor_norm_v, out);
    if (auto cmd = ledger.AcquireMouseButton(InputSourceKind::VirtualMousePanel, 0, slot, button,
                                             snap.cursor_norm_u, snap.cursor_norm_v, false)) {
      out.push_back(std::move(*cmd));
    }
  } else {
    if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::VirtualMousePanel, 0, slot,
                                           snap.cursor_norm_u, snap.cursor_norm_v)) {
      out.push_back(std::move(*rel));
    }
  }
}

void UuGestureArbiter::OnVirtualMouseWheelDelta(float dy_px, UuViewport& viewport,
                                                std::vector<OutboundCommand>& out) {
  if (mode_ == SessionControlMode::ViewOnly) return;
  const int units = ComputeTouchPiecewiseWheelDelta(dy_px, false);
  if (units != 0) {
    const auto snap = viewport.Snapshot();
    EmitWheel(snap.cursor_norm_u, snap.cursor_norm_v, 0, units, out);
  }
}

void UuGestureArbiter::TriggerButtonClick(LedgerMouseButton button, float u, float v,
                                          bool use_current_cursor, int64_t now_ms,
                                          UuViewport& viewport, ReleaseLedger& ledger,
                                          std::vector<OutboundCommand>& out) {
  if (mode_ == SessionControlMode::ViewOnly) return;
  float target_u = u;
  float target_v = v;
  if (use_current_cursor) {
    const auto snap = viewport.Snapshot();
    target_u = snap.cursor_norm_u;
    target_v = snap.cursor_norm_v;
  } else {
    viewport.SetCursorNormalized(u, v);
    const auto snap = viewport.Snapshot();
    target_u = snap.cursor_norm_u;
    target_v = snap.cursor_norm_v;
  }
  ScheduleTapClick(button, target_u, target_v, false, now_ms, ledger, out);
  OutboundCommand vp_cmd;
  vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
  vp_cmd.viewport = viewport.Snapshot();
  out.push_back(std::move(vp_cmd));
}

void UuGestureArbiter::OnPhysicalMouseMove(int32_t device_id, float x_or_dx, float y_or_dy,
                                           bool is_relative, UuViewport& viewport,
                                           std::vector<OutboundCommand>& out) {
  (void)device_id;
  if (mode_ == SessionControlMode::ViewOnly) return;
  if (is_relative) {
    if ((physical_mouse_locked_ || !viewport.CursorVisible()) && host_relative_mouse_) {
      OutboundCommand rel;
      rel.kind = OutboundCommand::Kind::SendRelativeMouse;
      rel.mouse_flag = static_cast<int>(crossdesk::MouseFlag::move);
      rel.rel_dx = x_or_dx * physical_mouse_speed_gain_;
      rel.rel_dy = y_or_dy * physical_mouse_speed_gain_;
      out.push_back(std::move(rel));
    } else {
      auto [u, v] = viewport.MoveCursorByScreenDelta(x_or_dx, y_or_dy);
      EmitAbsoluteMove(u, v, out);
      OutboundCommand vp_cmd;
      vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
      vp_cmd.viewport = viewport.Snapshot();
      out.push_back(std::move(vp_cmd));
    }
  } else if (auto norm = viewport.ScreenToNormalizedDesktop(x_or_dx, y_or_dy)) {
    viewport.SetCursorNormalized(norm->first, norm->second);
    EmitAbsoluteMove(norm->first, norm->second, out);
    OutboundCommand vp_cmd;
    vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
    vp_cmd.viewport = viewport.Snapshot();
    out.push_back(std::move(vp_cmd));
  }
}

void UuGestureArbiter::OnPhysicalMouseButton(int32_t device_id, LedgerMouseButton button,
                                             bool is_down, UuViewport& viewport,
                                             ReleaseLedger& ledger,
                                             std::vector<OutboundCommand>& out) {
  // UU Spec §3.1: Physical mouse button press resets pending touch tap to avoid double firing
  physical_mouse_intervened_ = true;
  long_press_armed_ = false;
  const auto snap = viewport.Snapshot();
  const int32_t slot = static_cast<int32_t>(button);
  if (is_down) {
    if (mode_ == SessionControlMode::ViewOnly) return;
    const bool send_relative =
        (physical_mouse_locked_ || !snap.cursor_visible) && host_relative_mouse_;
    if (auto cmd = ledger.AcquireMouseButton(InputSourceKind::PhysicalMouse, device_id, slot,
                                             button, snap.cursor_norm_u, snap.cursor_norm_v,
                                             send_relative)) {
      out.push_back(std::move(*cmd));
    }
  } else {
    // UU Spec §4.2: ViewOnly must NEVER block release of previously pressed physical mouse buttons!
    if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::PhysicalMouse, device_id, slot,
                                           snap.cursor_norm_u, snap.cursor_norm_v)) {
      out.push_back(std::move(*rel));
    }
  }
}

void UuGestureArbiter::OnPhysicalMouseScroll(float h_notches, float v_notches, UuViewport& viewport,
                                             std::vector<OutboundCommand>& out) {
  if (mode_ == SessionControlMode::ViewOnly) return;
  // UU Spec §4.2: Physical scroll multiplies axis10/axis9 by 120, never uses touch piecewise curve
  const int dx = static_cast<int>(std::lround(h_notches * 120.0f));
  const int dy = static_cast<int>(std::lround(v_notches * 120.0f));
  if (dx != 0 || dy != 0) {
    const auto snap = viewport.Snapshot();
    EmitWheel(snap.cursor_norm_u, snap.cursor_norm_v, dx, dy, out);
  }
}

}  // namespace crossdesk::uu
