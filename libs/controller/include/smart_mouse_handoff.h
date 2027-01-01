#ifndef CROSSDESK_CONTROLLER_SMART_MOUSE_HANDOFF_H_
#define CROSSDESK_CONTROLLER_SMART_MOUSE_HANDOFF_H_

#include <remote_action.h>

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace crossdesk {

// Host-side 20-packet / 50ms absolute->relative handoff filter.
// When the host cursor transitions from visible -> hidden (e.g., entering an
// FPS camera), in-flight absolute move packets from the controller during the
// 1-RTT detection window are converted to relative deltas to prevent jumps.
class SmartMouseHandoffFilter {
 public:
  static constexpr int kMaxTransitionPackets = 20;
  static constexpr int64_t kMaxPacketGapMs = 50;

  void Reset() {
    cursor_hidden_ = false;
    remain_abs_count_ = 0;
    has_last_abs_ = false;
    last_abs_px_ = 0.0f;
    last_abs_py_ = 0.0f;
    last_abs_display_ = -1;
    last_abs_ms_ = 0;
  }

  void OnCursorHiddenChanged(bool hidden) {
    if (hidden && !cursor_hidden_) {
      remain_abs_count_ = kMaxTransitionPackets;
    } else if (!hidden) {
      remain_abs_count_ = 0;
    }
    cursor_hidden_ = hidden;
  }

  bool cursor_hidden() const { return cursor_hidden_; }
  int remaining_transition_packets() const { return remain_abs_count_; }

  // Returns true if an in-flight absolute move was rewritten to relative.
  bool FilterMouse(Mouse& mouse,
                   int display_id,
                   int display_width,
                   int display_height,
                   int64_t now_ms) {
    if (mouse.relative) {
      // Controller has switched to native relative packets; transition complete.
      remain_abs_count_ = 0;
      has_last_abs_ = false;
      return false;
    }

    if (display_width <= 0 || display_height <= 0 ||
        !std::isfinite(mouse.x) || !std::isfinite(mouse.y)) {
      return false;
    }

    const float px = std::clamp(mouse.x, 0.0f, 1.0f) * static_cast<float>(display_width);
    const float py = std::clamp(mouse.y, 0.0f, 1.0f) * static_cast<float>(display_height);

    const bool can_convert =
        mouse.flag == MouseFlag::move &&
        cursor_hidden_ &&
        remain_abs_count_ > 0 &&
        has_last_abs_ &&
        last_abs_display_ == display_id &&
        now_ms >= last_abs_ms_ &&
        (now_ms - last_abs_ms_) < kMaxPacketGapMs;

    if (can_convert) {
      const float dx = std::clamp(px - last_abs_px_, -kMaxRelativeMouseDelta, kMaxRelativeMouseDelta);
      const float dy = std::clamp(py - last_abs_py_, -kMaxRelativeMouseDelta, kMaxRelativeMouseDelta);
      last_abs_px_ = px;
      last_abs_py_ = py;
      last_abs_ms_ = now_ms;
      --remain_abs_count_;
      mouse.relative = true;
      mouse.dx = dx;
      mouse.dy = dy;
      return true;
    }

    if (mouse.flag == MouseFlag::move && cursor_hidden_ && remain_abs_count_ > 0 &&
        has_last_abs_ &&
        (last_abs_display_ != display_id || now_ms < last_abs_ms_ ||
         (now_ms - last_abs_ms_) >= kMaxPacketGapMs)) {
      // Stale gap or display switch ends the smooth transition window.
      remain_abs_count_ = 0;
    }

    has_last_abs_ = true;
    last_abs_px_ = px;
    last_abs_py_ = py;
    last_abs_display_ = display_id;
    last_abs_ms_ = now_ms;
    return false;
  }

 private:
  bool cursor_hidden_ = false;
  int remain_abs_count_ = 0;
  bool has_last_abs_ = false;
  float last_abs_px_ = 0.0f;
  float last_abs_py_ = 0.0f;
  int last_abs_display_ = -1;
  int64_t last_abs_ms_ = 0;
};

}  // namespace crossdesk

#endif  // CROSSDESK_CONTROLLER_SMART_MOUSE_HANDOFF_H_
