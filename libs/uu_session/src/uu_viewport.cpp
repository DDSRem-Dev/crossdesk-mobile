#include "uu_session/uu_viewport.h"

#include <algorithm>
#include <cmath>

namespace crossdesk::uu {

namespace {
constexpr float kMinPinchScale = 0.8f;
constexpr float kMaxPinchScale = 6.0f;
constexpr float kNearOneEpsilon = 0.001f;
constexpr float kCursorInnerMarginDp = 8.0f;
constexpr float kOverscrollSafetyRatio = 0.10f;
}  // namespace

void UuViewport::SetDeviceMetrics(const DeviceMetrics& metrics) {
  if (metrics.container_width_px <= 0 || metrics.container_height_px <= 0) {
    return;
  }
  const int prev_cw = metrics_.container_width_px;
  const int prev_ch = metrics_.container_height_px;
  const int prev_remote_w = metrics_.remote_frame_width;
  const int prev_remote_h = metrics_.remote_frame_height;
  const bool had_prev = has_device_metrics_ && (prev_cw > 0 && prev_ch > 0);
  const bool orientation_changed =
      had_prev &&
      ((prev_cw >= prev_ch) != (metrics.container_width_px >= metrics.container_height_px));

  metrics_ = metrics;
  has_device_metrics_ = true;
  if (awaiting_new_geometry_ || metrics.remote_frame_width <= 0 ||
      metrics.remote_frame_height <= 0) {
    metrics_.remote_frame_width = prev_remote_w > 0 ? prev_remote_w : 1920;
    metrics_.remote_frame_height = prev_remote_h > 0 ? prev_remote_h : 1080;
  } else if (!has_remote_frame_size_) {
    has_remote_frame_size_ = true;
  }
  RecomputeBaseFitSize();

  if (!had_prev || orientation_changed) {
    scale_ = 1.0f;
    quick_zoom_active_ = false;
    tx_px_ = 0.0f;
    ty_px_ = 0.0f;
    keyboard_lift_ty_px_ = 0.0f;
    if (metrics_.keyboard_occluded_top_px > 0) {
      SetKeyboardOcclusionTop(metrics_.keyboard_occluded_top_px, adaptive_anti_occlusion_);
    }
    return;
  }

  if (metrics_.keyboard_occluded_top_px > 0) {
    SetKeyboardOcclusionTop(metrics_.keyboard_occluded_top_px, adaptive_anti_occlusion_);
  } else if (keyboard_lift_ty_px_ != 0.0f) {
    SetKeyboardOcclusionTop(0, adaptive_anti_occlusion_);
  } else {
    ClampTranslationToBounds(false);
  }
}

void UuViewport::NotifyPendingDisplayOrResolutionChange() {
  awaiting_new_geometry_ = true;
}

void UuViewport::OnRemoteVideoSizeChanged(int width, int height) {
  if (width <= 0 || height <= 0) return;
  const bool was_awaiting = awaiting_new_geometry_;
  const bool had_remote = has_remote_frame_size_;
  const int prev_w = metrics_.remote_frame_width;
  const int prev_h = metrics_.remote_frame_height;
  awaiting_new_geometry_ = false;
  has_remote_frame_size_ = true;
  metrics_.remote_frame_width = width;
  metrics_.remote_frame_height = height;
  RecomputeBaseFitSize();

  // Adaptive bitrate/resolution scaling (e.g. 720p <-> 900p <-> 1080p <-> 1440p)
  // frequently changes encoded pixel dimensions every ~10-20s while preserving the
  // remote desktop's aspect ratio (within macroblock alignment tolerance). Never
  // discard the user's pinch zoom/pan on same-aspect adaptive resizes; only reset
  // zoom on an explicit display/resolution switch or a genuine aspect/orientation change.
  bool aspect_changed = false;
  if (had_remote && prev_w > 0 && prev_h > 0) {
    const bool orientation_flipped = (prev_w >= prev_h) != (width >= height);
    const float old_aspect = static_cast<float>(prev_w) / static_cast<float>(prev_h);
    const float new_aspect = static_cast<float>(width) / static_cast<float>(height);
    const float rel_diff = std::abs(new_aspect - old_aspect) / std::max(old_aspect, 1e-4f);
    aspect_changed = orientation_flipped || (rel_diff > 0.08f);
  }

  if (was_awaiting || aspect_changed) {
    ResetZoom();
  } else {
    ClampTranslationToBounds(metrics_.keyboard_occluded_top_px > 0);
  }
}

void UuViewport::RecomputeBaseFitSize() {
  const float cw = static_cast<float>(std::max(1, metrics_.container_width_px));
  const float ch = static_cast<float>(std::max(1, metrics_.container_height_px));
  const float rw = static_cast<float>(std::max(1, metrics_.remote_frame_width));
  const float rh = static_cast<float>(std::max(1, metrics_.remote_frame_height));

  const float container_aspect = cw / ch;
  const float remote_aspect = rw / rh;
  if (remote_aspect >= container_aspect) {
    base_fit_width_px_ = cw;
    base_fit_height_px_ = cw / remote_aspect;
  } else {
    base_fit_height_px_ = ch;
    base_fit_width_px_ = ch * remote_aspect;
  }
}

bool UuViewport::ApplyPinchScaleFactor(float factor, float focus_x_px, float focus_y_px) {
  if (!std::isfinite(factor) || factor <= 0.0f) return false;
  const float candidate = scale_ * factor;
  // UU Spec §2.3: Accepted range [0.8, 6.0]; out-of-range steps are discarded, not clamped.
  if (candidate < kMinPinchScale || candidate > kMaxPinchScale) {
    return false;
  }
  const float cw = static_cast<float>(std::max(1, metrics_.container_width_px));
  const float ch = static_cast<float>(std::max(1, metrics_.container_height_px));
  const float center_x = cw * 0.5f + tx_px_;
  const float center_y = ch * 0.5f + ty_px_;
  const float ratio = candidate / scale_;
  tx_px_ = focus_x_px - (focus_x_px - center_x) * ratio - cw * 0.5f;
  ty_px_ = focus_y_px - (focus_y_px - center_y) * ratio - ch * 0.5f;
  scale_ = candidate;
  return true;
}

void UuViewport::ApplyPanDelta(float dx_px, float dy_px, bool clamp_bounds) {
  if (!std::isfinite(dx_px) || !std::isfinite(dy_px)) return;
  tx_px_ += dx_px;
  ty_px_ += dy_px;
  if (clamp_bounds) {
    ClampTranslationToBounds(metrics_.keyboard_occluded_top_px > 0);
  }
}

void UuViewport::FinishScaleOrPanGesture() {
  if (scale_ < 1.0f - kNearOneEpsilon) {
    scale_ = 1.0f;
    quick_zoom_active_ = false;
    tx_px_ = 0.0f;
    ty_px_ = -keyboard_lift_ty_px_;
    return;
  }
  if (scale_ < 1.0f) {
    scale_ = 1.0f;
  }
  if (metrics_.keyboard_occluded_top_px > 0) {
    ClampTranslationToBounds(true);
    return;
  }
  ClampTranslationToBounds(false);
}

void UuViewport::ToggleQuickZoom(float zoom_factor) {
  const float target = std::clamp(zoom_factor, 1.1f, 2.5f);
  if (quick_zoom_active_ || scale_ > 1.0f + kNearOneEpsilon) {
    ResetZoom();
  } else {
    quick_zoom_active_ = true;
    const auto [sx, sy] = NormalizedDesktopToScreen(cursor_u_, cursor_v_);
    ApplyPinchScaleFactor(target / scale_, sx, sy);
    ClampTranslationToBounds(metrics_.keyboard_occluded_top_px > 0);
  }
}

void UuViewport::ResetZoom() {
  scale_ = 1.0f;
  quick_zoom_active_ = false;
  tx_px_ = 0.0f;
  ty_px_ = -keyboard_lift_ty_px_;
}

void UuViewport::SetKeyboardOcclusionTop(int keyboard_top_px, bool adaptive_enabled) {
  const int next_top_px = std::max(0, keyboard_top_px);
  if (adaptive_enabled == adaptive_anti_occlusion_ &&
      metrics_.keyboard_occluded_top_px > 0 && next_top_px > 0 &&
      std::abs(next_top_px - metrics_.keyboard_occluded_top_px) <= 2) {
    // Ignore <=2px inset rounding jitter while the keyboard is already open.
    return;
  }
  adaptive_anti_occlusion_ = adaptive_enabled;
  metrics_.keyboard_occluded_top_px = next_top_px;

  // Restore any previous keyboard lift before computing the new lift.
  if (keyboard_lift_ty_px_ != 0.0f) {
    ty_px_ += keyboard_lift_ty_px_;
    keyboard_lift_ty_px_ = 0.0f;
  }

  if (!adaptive_enabled || metrics_.keyboard_occluded_top_px <= 0) {
    ClampTranslationToBounds(false);
    return;
  }

  const float ch = static_cast<float>(std::max(1, metrics_.container_height_px));
  const float fh = std::max(1.0f, base_fit_height_px_ * scale_);
  const float margin = 8.0f * std::max(1.0f, metrics_.density);
  const float top_bound = static_cast<float>(metrics_.safe_inset_top) + margin;
  const float visible_bottom =
      std::max(top_bound, static_cast<float>(metrics_.keyboard_occluded_top_px) - margin);
  const float visible_h = std::max(1.0f, visible_bottom - top_bound);

  // When unzoomed and the entire desktop fits above the keyboard (e.g., phone portrait),
  // place the desktop cleanly in the visible space above the keyboard so the keyboard
  // occupies the bottom safety area without covering any desktop content.
  if (scale_ <= 1.0f + kNearOneEpsilon && fh <= visible_h) {
    const float current_top = ty_px_ + (ch - fh) * 0.5f;
    const float target_top = top_bound + (visible_h - fh) * 0.5f;
    keyboard_lift_ty_px_ = current_top - target_top;
    ty_px_ -= keyboard_lift_ty_px_;
    return;
  }

  // Otherwise (landscape or zoomed in), keep the last focused desktop point visible above the keyboard.
  const auto [fx, fy] = NormalizedDesktopToScreen(last_focus_u_, last_focus_v_);
  (void)fx;
  const float focus_margin = 12.0f * std::max(1.0f, metrics_.density);
  const float focus_bottom = static_cast<float>(metrics_.keyboard_occluded_top_px) - focus_margin;
  if (fy > focus_bottom) {
    keyboard_lift_ty_px_ = fy - focus_bottom;
    ty_px_ -= keyboard_lift_ty_px_;
  }
  ClampTranslationToBounds(true);
}

void UuViewport::ClampTranslationToBounds(bool allow_keyboard_bottom_slack) {
  const float cw = static_cast<float>(std::max(1, metrics_.container_width_px));
  const float ch = static_cast<float>(std::max(1, metrics_.container_height_px));
  const float fw = base_fit_width_px_ * scale_;
  const float fh = base_fit_height_px_ * scale_;

  // 10% outside-canvas overscroll safety zone on all 4 sides (UU-style safety ring).
  const float safety_x = cw * kOverscrollSafetyRatio;
  const float safety_y = ch * kOverscrollSafetyRatio;

  const float max_tx = std::max(0.0f, (fw - cw) * 0.5f + safety_x);
  tx_px_ = std::clamp(tx_px_, -max_tx, max_tx);

  const float extra_bottom =
      (allow_keyboard_bottom_slack && metrics_.keyboard_occluded_top_px > 0)
          ? std::max(0.0f, ch - static_cast<float>(metrics_.keyboard_occluded_top_px))
          : 0.0f;
  const float max_ty_down = std::max(0.0f, (fh - ch) * 0.5f + safety_y);
  const float max_ty_up = std::max(0.0f, (fh - ch) * 0.5f + safety_y + extra_bottom);
  ty_px_ = std::clamp(ty_px_, -max_ty_up, max_ty_down);
}

std::optional<std::pair<float, float>> UuViewport::ScreenToNormalizedDesktop(
    float screen_x_px, float screen_y_px) const {
  if (!std::isfinite(screen_x_px) || !std::isfinite(screen_y_px)) {
    return std::nullopt;
  }
  const float cw = static_cast<float>(std::max(1, metrics_.container_width_px));
  const float ch = static_cast<float>(std::max(1, metrics_.container_height_px));
  const float fw = std::max(1.0f, base_fit_width_px_ * scale_);
  const float fh = std::max(1.0f, base_fit_height_px_ * scale_);
  const float frame_left = tx_px_ + (cw - fw) * 0.5f;
  const float frame_top = ty_px_ + (ch - fh) * 0.5f;

  const float u = (screen_x_px - frame_left) / fw;
  const float v = (screen_y_px - frame_top) / fh;
  // UU Spec §2.2B: strict [0, 1] check; taps in letterbox black margins are rejected!
  if (u < 0.0f || u > 1.0f || v < 0.0f || v > 1.0f) {
    return std::nullopt;
  }
  return std::make_pair(u, v);
}

std::pair<float, float> UuViewport::NormalizedDesktopToScreen(float u, float v) const {
  const float cw = static_cast<float>(std::max(1, metrics_.container_width_px));
  const float ch = static_cast<float>(std::max(1, metrics_.container_height_px));
  const float fw = std::max(1.0f, base_fit_width_px_ * scale_);
  const float fh = std::max(1.0f, base_fit_height_px_ * scale_);
  const float frame_left = tx_px_ + (cw - fw) * 0.5f;
  const float frame_top = ty_px_ + (ch - fh) * 0.5f;
  return {frame_left + u * fw, frame_top + v * fh};
}

std::pair<float, float> UuViewport::MoveCursorByScreenDelta(float dx_px, float dy_px) {
  const float cw = static_cast<float>(std::max(1, metrics_.container_width_px));
  const float ch = static_cast<float>(std::max(1, metrics_.container_height_px));
  const float fw = std::max(1.0f, base_fit_width_px_ * scale_);
  const float fh = std::max(1.0f, base_fit_height_px_ * scale_);

  auto [sx, sy] = NormalizedDesktopToScreen(cursor_u_, cursor_v_);
  if (fixed_mouse_pointer_) {
    const float old_tx = tx_px_;
    const float old_ty = ty_px_;
    ApplyPanDelta(-dx_px, -dy_px, true);
    const float actual_pan_x = tx_px_ - old_tx;
    const float actual_pan_y = ty_px_ - old_ty;
    sx += dx_px + actual_pan_x;
    sy += dy_px + actual_pan_y;
  } else {
    sx += dx_px;
    sy += dy_px;

    if (!fixed_picture_) {
      // Edge panning into the 10% outside-canvas safety zone (works at 1x, zoomed, or keyboard-open).
      const float margin = kCursorInnerMarginDp * std::max(1.0f, metrics_.density);
      const float safety_x = cw * kOverscrollSafetyRatio;
      const float safety_y = ch * kOverscrollSafetyRatio;
      const float edge_left =
          std::min(cw * 0.35f, std::max(static_cast<float>(metrics_.safe_inset_left) + margin, safety_x));
      const float edge_right =
          std::min(cw * 0.35f, std::max(static_cast<float>(metrics_.safe_inset_right) + margin, safety_x));
      const float edge_top =
          std::min(ch * 0.35f, std::max(static_cast<float>(metrics_.safe_inset_top) + margin, safety_y));
      const float edge_bottom =
          std::min(ch * 0.35f, std::max(static_cast<float>(metrics_.safe_inset_bottom) + margin, safety_y));

      const float min_vis_x = edge_left;
      const float max_vis_x = std::max(min_vis_x, cw - edge_right);
      const float min_vis_y = edge_top;
      const float bottom_bound =
          (metrics_.keyboard_occluded_top_px > 0)
              ? std::min(ch - edge_bottom, static_cast<float>(metrics_.keyboard_occluded_top_px) - margin)
              : (ch - edge_bottom);
      const float max_vis_y = std::max(min_vis_y, bottom_bound);

      float pan_x = 0.0f;
      float pan_y = 0.0f;
      if (sx < min_vis_x && dx_px < 0.0f) {
        pan_x = min_vis_x - sx;
      } else if (sx > max_vis_x && dx_px > 0.0f) {
        pan_x = max_vis_x - sx;
      }
      if (sy < min_vis_y && dy_px < 0.0f) {
        pan_y = min_vis_y - sy;
      } else if (sy > max_vis_y && dy_px > 0.0f) {
        pan_y = max_vis_y - sy;
      }
      if (pan_x != 0.0f || pan_y != 0.0f) {
        const float old_tx = tx_px_;
        const float old_ty = ty_px_;
        ApplyPanDelta(pan_x, pan_y, true);
        sx += (tx_px_ - old_tx);
        sy += (ty_px_ - old_ty);
      }
    }
  }

  const float frame_left = tx_px_ + (cw - fw) * 0.5f;
  const float frame_top = ty_px_ + (ch - fh) * 0.5f;
  cursor_u_ = std::clamp((sx - frame_left) / fw, 0.0f, 1.0f);
  cursor_v_ = std::clamp((sy - frame_top) / fh, 0.0f, 1.0f);
  last_focus_u_ = cursor_u_;
  last_focus_v_ = cursor_v_;
  return {cursor_u_, cursor_v_};
}

void UuViewport::SetCursorNormalized(float u, float v) {
  cursor_u_ = std::clamp(u, 0.0f, 1.0f);
  cursor_v_ = std::clamp(v, 0.0f, 1.0f);
  last_focus_u_ = cursor_u_;
  last_focus_v_ = cursor_v_;
}

std::pair<float, float> UuViewport::VkPercentToTopLeftPx(
    float rel_x_pct, float rel_y_pct, float widget_width_px, float widget_height_px,
    float parent_width_px, float parent_height_px) {
  const float pw = std::max(1.0f, parent_width_px);
  const float ph = std::max(1.0f, parent_height_px);
  const float rate_x = std::clamp(rel_x_pct / 100.0f, 0.0f, 1.0f);
  const float rate_y = std::clamp(rel_y_pct / 100.0f, 0.0f, 1.0f);
  const float raw_left = pw * rate_x - widget_width_px * 0.5f;
  const float raw_top = ph * rate_y - widget_height_px * 0.5f;
  const float max_left = std::max(0.0f, pw - widget_width_px);
  const float max_top = std::max(0.0f, ph - widget_height_px);
  return {std::clamp(raw_left, 0.0f, max_left), std::clamp(raw_top, 0.0f, max_top)};
}

std::pair<float, float> UuViewport::VkTopLeftPxToPercent(
    float left_px, float top_px, float widget_width_px, float widget_height_px,
    float parent_width_px, float parent_height_px) {
  const float pw = std::max(1.0f, parent_width_px);
  const float ph = std::max(1.0f, parent_height_px);
  const float cx = left_px + widget_width_px * 0.5f;
  const float cy = top_px + widget_height_px * 0.5f;
  return {std::clamp((cx / pw) * 100.0f, 0.0f, 100.0f),
          std::clamp((cy / ph) * 100.0f, 0.0f, 100.0f)};
}

ViewportSnapshot UuViewport::Snapshot() const {
  const float cw = static_cast<float>(std::max(1, metrics_.container_width_px));
  const float ch = static_cast<float>(std::max(1, metrics_.container_height_px));
  const float fw = std::max(1.0f, base_fit_width_px_ * scale_);
  const float fh = std::max(1.0f, base_fit_height_px_ * scale_);
  const float fl = tx_px_ + (cw - fw) * 0.5f;
  const float ft = ty_px_ + (ch - fh) * 0.5f;
  ViewportSnapshot snap;
  snap.scale = scale_;
  snap.translation_x_px = tx_px_;
  snap.translation_y_px = ty_px_;
  snap.frame_left_px = fl;
  snap.frame_top_px = ft;
  snap.frame_width_px = fw;
  snap.frame_height_px = fh;
  snap.cursor_norm_u = cursor_u_;
  snap.cursor_norm_v = cursor_v_;
  snap.cursor_screen_x_px = fl + cursor_u_ * fw;
  snap.cursor_screen_y_px = ft + cursor_v_ * fh;
  snap.cursor_visible = cursor_visible_;
  snap. awaiting_new_frame_geometry = awaiting_new_geometry_;
  return snap;
}

}  // namespace crossdesk::uu
