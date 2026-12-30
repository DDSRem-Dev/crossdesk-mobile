#pragma once

#include <optional>
#include <utility>

#include "uu_session/uu_types.h"

namespace crossdesk::uu {

class UuViewport {
 public:
  UuViewport() = default;

  void SetDeviceMetrics(const DeviceMetrics& metrics);
  const DeviceMetrics& Metrics() const { return metrics_; }

  // Called when requesting a monitor or resolution change; blocks coordinate
  // frame dimension updates until OnRemoteVideoSizeChanged arrives.
  void NotifyPendingDisplayOrResolutionChange();

  // Called when actual decoded video frame resolution changes.
  void OnRemoteVideoSizeChanged(int width, int height);

  // Local pinch zoom step around screen focal point (focus_x_px, focus_y_px).
  // Accepted scale range: [0.8, 6.0]. Out-of-range steps are discarded (not clamped).
  bool ApplyPinchScaleFactor(float factor, float focus_x_px, float focus_y_px);

  // Local viewport pan in screen pixels.
  void ApplyPanDelta(float dx_px, float dy_px, bool clamp_bounds = true);

  // Called when pinch or pan gesture finishes:
  // If scale < 1.0 (or |scale - 1.0| < 0.001), springs back to scale=1.0 and resets translation.
  // If scale > 1.0, clamps translation against frame/insets (skipping bottom clamp if keyboard open).
  void FinishScaleOrPanGesture();

  // Quick-zoom toggle for VK functional key (default 1.5x).
  void ToggleQuickZoom(float zoom_factor = 1.5f);
  void ResetZoom();

  // Adaptive anti-occlusion: lifts viewport temporarily so the last interacted
  // desktop point stays above keyboard_top_px when keyboard opens.
  void SetKeyboardOcclusionTop(int keyboard_top_px, bool adaptive_enabled);

  // Space A: Desktop frame normalized coordinate transform.
  // Returns std::nullopt if (screen_x_px, screen_y_px) falls in letterbox black bars!
  std::optional<std::pair<float, float>> ScreenToNormalizedDesktop(
      float screen_x_px, float screen_y_px) const;

  std::pair<float, float> NormalizedDesktopToScreen(float u, float v) const;

  // Moves local cursor by screen pixel delta (dx_px, dy_px), clamping inside
  // desktop frame and 8dp inner safe margin, panning zoomed video when hitting edges.
  std::pair<float, float> MoveCursorByScreenDelta(float dx_px, float dy_px);

  // Warps local cursor to normalized [0, 1] desktop coordinates.
  void SetCursorNormalized(float u, float v);
  void SetCursorVisible(bool visible) { cursor_visible_ = visible; }
  bool CursorVisible() const { return cursor_visible_; }
  void SetFixedMousePointer(bool pinned) { fixed_mouse_pointer_ = pinned; }
  void SetFixedPicture(bool fixed) { fixed_picture_ = fixed; }

  // Space B: VKWidget parent-percentage coordinate transform [0, 100] <-> top-left px.
  static std::pair<float, float> VkPercentToTopLeftPx(
      float rel_x_pct, float rel_y_pct, float widget_width_px, float widget_height_px,
      float parent_width_px, float parent_height_px);

  static std::pair<float, float> VkTopLeftPxToPercent(
      float left_px, float top_px, float widget_width_px, float widget_height_px,
      float parent_width_px, float parent_height_px);

  ViewportSnapshot Snapshot() const;

 private:
  void RecomputeBaseFitSize();
  void ClampTranslationToBounds(bool allow_keyboard_bottom_slack);

  DeviceMetrics metrics_{};
  bool has_device_metrics_ = false;
  bool has_remote_frame_size_ = false;
  float base_fit_width_px_ = 1920.0f;
  float base_fit_height_px_ = 1080.0f;
  float scale_ = 1.0f;
  float tx_px_ = 0.0f;
  float ty_px_ = 0.0f;
  float keyboard_lift_ty_px_ = 0.0f;
  bool adaptive_anti_occlusion_ = true;
  bool quick_zoom_active_ = false;
  bool awaiting_new_geometry_ = false;
  bool cursor_visible_ = true;
  bool fixed_mouse_pointer_ = false;
  bool fixed_picture_ = false;
  float cursor_u_ = 0.5f;
  float cursor_v_ = 0.5f;
  float last_focus_u_ = 0.5f;
  float last_focus_v_ = 0.5f;
};

}  // namespace crossdesk::uu
