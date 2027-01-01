#pragma once

#include <cstdint>
#include <map>
#include <optional>
#include <vector>

#include "uu_session/uu_keymap_ledger.h"
#include "uu_session/uu_types.h"
#include "uu_session/uu_viewport.h"

namespace crossdesk::uu {

// Implements UU Spec §3 & §4:
// - 5-boolean mutual exclusion arbiter (pointer, touch, long, scale, scroll)
// - Mandatory CancelAll + ReleaseLedger flush on mode switch
// - Single tap (<300ms, <=slop, [70,100)ms hold), Double tap (<300ms, <=slop, reuse 1st coord)
// - Pointer mode 1-finger relative movement; Touch mode 1-finger drag (or local pan if zoomed)
// - 300ms Chebyshev half-slop long-press drag + D5 single-finger long-press right-click switch
// - 5 right-click sources with mandatory pre-release of active left drag
// - Two-finger 60-degree vector angle classifier (SCALE vs SCROLL) & scaleActive-gated PAN
// - Piecewise touch wheel acceleration ceil(a)/ceil(2a)/ceil(4a) vs physical wheel x120
// - Raw multi-touch contact normalization & framing
class UuGestureArbiter {
 public:
  struct ArbiterFlags {
    bool pointer_active = false;
    bool touch_active = false;
    bool long_active = false;
    bool scale_active = false;
    bool scroll_active = false;
  };

  UuGestureArbiter() = default;

  void SetMode(SessionControlMode new_mode, int64_t now_ms, ReleaseLedger& ledger,
               std::vector<OutboundCommand>& out);
  SessionControlMode Mode() const { return mode_; }

  void SetRightMouseModeOverride(bool right_mouse_default) {
    right_mouse_default_ = right_mouse_default;
  }
  bool RightMouseModeOverride() const { return right_mouse_default_; }

  struct VkViewControlConfig {
    bool has_config = false;
    bool is_open = true;
    bool game_touch_forbidden = false;
    bool right_half_only = false;
    float sens_x = 1.0f;
    float sens_y = 1.0f;
    int drag_button = 0;  // 0 = pure relative mouse look, 1 = left, 2 = right, 3 = middle
    bool move_to_click = false;
  };

  void SetVkPinchZoomAllowed(bool allowed) { vk_pinch_zoom_allowed_ = allowed; }
  void SetVkViewControl(const VkViewControlConfig& cfg) { vk_view_ = cfg; }
  void SetVkCameraSensitivity(int32_t sens_0_to_100) {
    vk_camera_sens_ = (sens_0_to_100 < 5) ? 5 : (sens_0_to_100 > 100 ? 100 : sens_0_to_100);
  }
  void SetHostSupportsRelativeMouse(bool supported) { host_relative_mouse_ = supported; }
  void SetHostSupportsPreciseWheel(bool supported) { host_precise_wheel_ = supported; }
  void SetPhysicalMouseLocked(bool locked) { physical_mouse_locked_ = locked; }
  void SetPhysicalMouseSpeedGain(float gain) {
    physical_mouse_speed_gain_ = gain > 0.05f ? gain : 1.0f;
  }
  void SetInvertWheel(bool invert) { invert_wheel_ = invert; }
  void SetPointerSensitivity(float speed_factor) {
    pointer_speed_ = (speed_factor > 0.1f) ? speed_factor : 1.0f;
  }

  void CancelAll(int64_t now_ms, ReleaseLedger& ledger, std::vector<OutboundCommand>& out);

  // Main touch stream entry point (handles multi-pointer TouchEventAction frames).
  void OnTouchEvent(TouchEventAction action, int32_t changed_pointer_id,
                    const std::vector<TouchPointSample>& all_active_points, int64_t now_ms,
                    const EnhancementSwitches& switches, UuViewport& viewport,
                    ReleaseLedger& ledger, std::vector<OutboundCommand>& out);

  // Timer tick for 300ms long-press trigger & [70, 100)ms pending click releases.
  // Returns next desired wakeup timestamp in ms, or 0 if idle.
  int64_t Tick(int64_t now_ms, const EnhancementSwitches& switches, UuViewport& viewport,
               ReleaseLedger& ledger, std::vector<OutboundCommand>& out);

  // Virtual Mouse / Touchpad panel actions
  void OnVirtualMouseMoveDelta(float dx_px, float dy_px, UuViewport& viewport,
                               std::vector<OutboundCommand>& out);
  void OnVirtualMouseButton(LedgerMouseButton button, bool is_down, UuViewport& viewport,
                            ReleaseLedger& ledger, std::vector<OutboundCommand>& out);
  void OnVirtualMouseWheelDelta(float dy_px, UuViewport& viewport,
                                std::vector<OutboundCommand>& out);
  void TriggerButtonClick(LedgerMouseButton button, float u, float v, bool use_current_cursor,
                          int64_t now_ms, UuViewport& viewport, ReleaseLedger& ledger,
                          std::vector<OutboundCommand>& out);

  // Physical mouse / trackpad actions (UU Spec §4.2: physical wheel multiplies by 120)
  void OnPhysicalMouseMove(int32_t device_id, float x_or_dx, float y_or_dy, bool is_relative,
                           UuViewport& viewport, std::vector<OutboundCommand>& out);
  void OnPhysicalMouseButton(int32_t device_id, LedgerMouseButton button, bool is_down,
                             UuViewport& viewport, ReleaseLedger& ledger,
                             std::vector<OutboundCommand>& out);
  void OnPhysicalMouseScroll(float h_notches, float v_notches, UuViewport& viewport,
                             std::vector<OutboundCommand>& out);

  // Pure static math helper exposed for deterministic unit testing (UU Spec §3.2)
  static int ComputeTouchPiecewiseWheelDelta(float raw_delta_px, bool is_horizontal);

  const ArbiterFlags& Flags() const { return flags_; }

 private:
  enum class TwoFingerKind : uint8_t {
    Unclassified = 0,
    Scale = 1,
    Scroll = 2,
  };

  struct TrackedPointer {
    int32_t id = 0;
    float start_x = 0.0f;
    float start_y = 0.0f;
    float prev_x = 0.0f;
    float prev_y = 0.0f;
    float curr_x = 0.0f;
    float curr_y = 0.0f;
    float max_axis_drift = 0.0f;
    float last_vel_px_per_sec = 0.0f;
    int64_t down_time_ms = 0;
    int64_t last_move_time_ms = 0;
  };

  struct PendingClickRelease {
    int32_t slot = 0;
    LedgerMouseButton button = LedgerMouseButton::Left;
    float u = 0.5f;
    float v = 0.5f;
    bool relative = false;
    int64_t release_at_ms = 0;
  };

  int64_t NextClickHoldDurationMs();
  LedgerMouseButton DefaultTapButton() const {
    return right_mouse_default_ ? LedgerMouseButton::Right : LedgerMouseButton::Left;
  }

  void EmitAbsoluteMove(float u, float v, std::vector<OutboundCommand>& out) const;
  void EmitWheel(float u, float v, int dx_units, int dy_units,
                 std::vector<OutboundCommand>& out) const;
  void ScheduleTapClick(LedgerMouseButton button, float u, float v, bool relative, int64_t now_ms,
                        ReleaseLedger& ledger, std::vector<OutboundCommand>& out);
  void ReleaseActiveLeftDragBeforeRightClick(UuViewport& viewport, ReleaseLedger& ledger,
                                             std::vector<OutboundCommand>& out);
  void HandleRawMultiTouch(TouchEventAction action, int32_t changed_pointer_id,
                           const std::vector<TouchPointSample>& points, UuViewport& viewport,
                           std::vector<OutboundCommand>& out);
  TwoFingerKind ClassifyTwoFingers(const TrackedPointer& p1, const TrackedPointer& p2,
                                   int64_t now_ms, const DeviceMetrics& m);

  SessionControlMode mode_ = SessionControlMode::NormalTouch;
  ArbiterFlags flags_{};
  bool right_mouse_default_ = false;
  bool vk_pinch_zoom_allowed_ = false;
  VkViewControlConfig vk_view_{};
  int32_t vk_camera_sens_ = 50;
  bool vk_view_drag_active_ = false;
  bool vk_view_drag_btn_held_ = false;
  bool host_relative_mouse_ = true;
  bool host_precise_wheel_ = true;
  bool physical_mouse_locked_ = false;
  float physical_mouse_speed_gain_ = 1.0f;
  bool invert_wheel_ = false;
  float pointer_speed_ = 1.0f;

  std::map<int32_t, TrackedPointer> pointers_;
  int32_t primary_pointer_id_ = -1;
  int32_t secondary_pointer_id_ = -1;
  bool long_press_armed_ = false;
  bool long_press_consumed_as_right_click_ = false;
  bool physical_mouse_intervened_ = false;
  bool two_finger_ever_armed_ = false;
  bool right_click_fired_in_gesture_ = false;
  bool local_pan_only_drag_ = false;

  TwoFingerKind two_finger_kind_ = TwoFingerKind::Unclassified;
  int64_t two_finger_start_ms_ = 0;
  float prev_pinch_dist_ = 0.0f;
  float prev_pinch_focus_x_ = 0.0f;
  float prev_pinch_focus_y_ = 0.0f;
  bool has_prev_pinch_focus_ = false;
  bool single_finger_pan_after_scale_ = false;
  bool single_finger_scroll_continuation_ = false;

  // Double-tap coordinate reuse state (<300ms and <=slop)
  int64_t last_tap_time_ms_ = -10000;
  float last_tap_screen_x_ = 0.0f;
  float last_tap_screen_y_ = 0.0f;
  float last_tap_norm_u_ = 0.5f;
  float last_tap_norm_v_ = 0.5f;

  uint32_t prng_state_ = 0x9E3779B9u;
  int32_t next_click_slot_ = 100;
  std::vector<PendingClickRelease> pending_clicks_;
};

}  // namespace crossdesk::uu
