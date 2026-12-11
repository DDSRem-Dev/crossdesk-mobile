#pragma once

#include <cstdint>
#include <map>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

#include <nlohmann/json.hpp>

#include "uu_session/uu_folder_engine.h"
#include "uu_session/uu_gesture_arbiter.h"
#include "uu_session/uu_keymap_ledger.h"
#include "uu_session/uu_macro_engine.h"
#include "uu_session/uu_types.h"
#include "uu_session/uu_viewport.h"

namespace crossdesk::uu {

struct VkGlobalSettings {
  int32_t opacity_pct = 100;           // 0..100, default 100
  float display_scale = 1.0f;          // 1.0..3.0, default 1.0
  int32_t camera_sensitivity = 50;     // 0..100, default 50
  bool pinch_zoom_enabled = false;     // default false
  bool click_vibrate_enabled = true;   // default true
};

struct VkWidgetConfig {
  int32_t id = 0;
  std::string type;          // single_key, combination_key, direction_swipehold, letter_wheel,
                             // directional_mouse_scroll, oneway_mouse_scroll, macro_key,
                             // collection_round, collection_table
  std::string label;         // Canonical key, W+A+S+D, MOUSE_PRIMARY, visibility_switch, etc.
  std::string display_name;
  std::string description;   // Title for combination / folder / macro

  float rel_x_pct = 50.0f;   // [0, 100] center percentage
  float rel_y_pct = 50.0f;   // [0, 100] center percentage
  float radius_dp = 18.0f;
  int32_t size_rate = 5;     // 1..20, default 5
  std::optional<int32_t> idle_alpha_pct;  // null -> runtime 1.0 (100%)
  bool visible = true;

  // Extra attributes
  bool press_can_be_dragged = false;
  bool press_and_lock = false;
  float movable_x_sens = 1.0f;
  float movable_y_sens = 1.0f;
  float quick_zoom_factor = 1.5f;
  float deadzone_percent = 0.0f;
  int32_t bind_quadrant = 0;         // 3 = bottom-left dynamic joystick proxy
  int32_t scroll_sensitivity = 50;   // 1..100
  std::string scroll_direction;      // "up" or "down" for oneway_mouse_scroll
  int32_t round_part_slots = 4;      // Slot count N for collection_round / collection_table

  // Folder membership (child keys belonging to a collection_round / collection_table)
  std::optional<int32_t> owner_folder_id;
  int32_t folder_slot_index = -1;

  // Macro timeline steps (for macro_key)
  std::vector<MacroTimelineStep> macro_steps;
};

struct VkGameViewControl {
  bool is_open = false;
  bool game_touch_forbidden = false;
  bool auto_hide_open = false;
  float sensitivity_x = 4.0f;
  float sensitivity_y = 3.0f;
  std::string zone = "full";  // "full" or "right_half"
  bool drag_enable = true;
  std::string drag_type = "mouse";           // "mouse", "right", "left", "middle"
  std::string drag_mouse_move = "relative";  // "relative", "absolute", ""
  bool drag_move_to_click = false;
};

struct VkPlanDocument {
  std::string plan_id = "default_pc";
  std::string name = "默认方案";
  std::string source = "builtin";
  std::string category = "通用";
  float viewport_x_sens = 1.0f;
  float viewport_y_sens = 1.0f;
  std::optional<VkGameViewControl> game_view_control;
  std::vector<VkWidgetConfig> widgets;
};

class UuVkEngine {
 public:
  UuVkEngine();

  static VkPlanDocument LoadDefaultPlan();
  static std::optional<VkPlanDocument> ParsePlanJson(std::string_view json_text,
                                                     std::string_view fallback_id = "custom");
  static nlohmann::json SerializePlanJson(const VkPlanDocument& plan);

  void SetActivePlan(const VkPlanDocument& plan, ReleaseLedger& ledger,
                     std::vector<OutboundCommand>& out);
  const VkPlanDocument& ActivePlan() const { return active_plan_; }
  VkPlanDocument& MutableActivePlan() { return active_plan_; }

  void SetGlobalSettings(const VkGlobalSettings& settings) { global_settings_ = settings; }
  const VkGlobalSettings& GlobalSettings() const { return global_settings_; }

  bool AllWidgetsVisible() const { return runtime_widgets_visible_; }
  void SetAllWidgetsVisible(bool visible) { runtime_widgets_visible_ = visible; }
  bool IsWidgetTapLocked(int32_t widget_id) const;
  bool IsFolderExpanded(int32_t folder_widget_id) const;
  void CollapseAllFolders() { expanded_folders_.clear(); }

  // Collapses any expanded collection_table on container size/orientation change (UU Spec §2.2C)
  void OnContainerResized();

  // Pure static 8-way wheel mask classifier (UU Spec §9.1: L=1, U=2, R=4, D=8, 22.5 deg boundaries)
  static uint8_t Compute8WayDirectionMask(float dx, float dy, float outer_radius_px,
                                          float deadzone_ratio);

  // Runtime widget touch dispatch
  void OnWidgetTouchDown(int32_t widget_id, float touch_x_px, float touch_y_px, int64_t now_ms,
                         const UuKeyMapper& mapper, UuViewport& viewport,
                         UuGestureArbiter& gesture_arbiter, MacroSequenceRunner& macro_runner,
                         ReleaseLedger& ledger, std::vector<OutboundCommand>& out);

  void OnWidgetTouchMove(int32_t widget_id, float touch_x_px, float touch_y_px, float dx_px,
                         float dy_px, float wheel_radius_px, const UuKeyMapper& mapper,
                         UuViewport& viewport, ReleaseLedger& ledger,
                         std::vector<OutboundCommand>& out);

  void OnWidgetTouchUpOrCancel(int32_t widget_id, bool is_cancel, int64_t now_ms,
                               const UuKeyMapper& mapper, UuViewport& viewport,
                               UuGestureArbiter& gesture_arbiter,
                               MacroSequenceRunner& macro_runner, ReleaseLedger& ledger,
                               std::vector<OutboundCommand>& out);

  // Advances 160ms continuous one-way scroll queues; returns earliest wakeup timestamp or 0.
  int64_t Tick(int64_t now_ms, const UuViewport& viewport, std::vector<OutboundCommand>& out);

  void StopAllRuntimeInputs(MacroSequenceRunner& macro_runner, ReleaseLedger& ledger,
                            std::vector<OutboundCommand>& out);

 private:
  struct OneWayScrollJob {
    int32_t widget_id = 0;
    int signed_rate = 0;
    int64_t next_fire_ms = 0;
  };

  const VkWidgetConfig* FindWidget(int32_t widget_id) const;
  void EmitSingleTargetEdge(int32_t widget_id, std::string_view label, bool down,
                            const UuKeyMapper& mapper, const UuViewport& viewport,
                            ReleaseLedger& ledger, std::vector<OutboundCommand>& out);
  void ApplyWheelMaskDiff(int32_t widget_id, std::string_view wheel_label, uint8_t old_mask,
                          uint8_t new_mask, const UuKeyMapper& mapper, ReleaseLedger& ledger,
                          std::vector<OutboundCommand>& out);

  VkPlanDocument active_plan_;
  VkGlobalSettings global_settings_{};
  bool runtime_widgets_visible_ = true;

  std::map<int32_t, bool> tap_locked_widgets_;
  std::map<int32_t, bool> expanded_folders_;
  std::map<int32_t, uint8_t> active_wheel_masks_;
  std::map<int32_t, std::pair<float, float>> wheel_centers_;
  std::map<int32_t, float> two_way_scroll_accum_y_;
  std::vector<OneWayScrollJob> oneway_scroll_jobs_;
};

}  // namespace crossdesk::uu
