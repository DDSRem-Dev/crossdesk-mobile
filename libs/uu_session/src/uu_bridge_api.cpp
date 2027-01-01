#include "uu_session/uu_bridge_api.h"

#include <algorithm>
#include <mutex>
#include <utility>
#include <vector>

#include <nlohmann/json.hpp>
#include "uu_session/uu_embedded_data.h"
#include "uu_session/uu_folder_engine.h"
#include "uu_session/uu_macro_engine.h"
#include "uu_session/uu_session_facade.h"
#include "uu_session/uu_vk_presets.h"

namespace crossdesk::uu {
namespace {

using nlohmann::json;

std::string DumpJson(const json& j) {
  return j.dump(-1, ' ', false, json::error_handler_t::replace);
}

json SerializeWheelGeometry(int32_t rate, float view_scale, float density, int slot_count_n) {
  const auto wm = UuFolderGeometry::ComputeWheelMetrics(rate, view_scale, density, slot_count_n);
  json sectors = json::array();
  for (const auto& sec : wm.sectors) {
    sectors.push_back({
        {"index", sec.slot_index},
        {"startDeg", sec.start_angle_deg},
        {"sweepDeg", sec.sweep_angle_deg},
        {"centerDeg", sec.center_angle_deg},
        {"labelX", sec.label_center_x_px},
        {"labelY", sec.label_center_y_px},
    });
  }
  return {
      {"sizePx", wm.current_size_s_px},
      {"outerRadiusPx", wm.outer_radius_i_px},
      {"innerRadiusPx", wm.inner_radius_j_px},
      {"iconRadiusPx", wm.icon_radius_k_px},
      {"labelBoxWidthPx", wm.label_box_width_px},
      {"labelBoxHeightPx", wm.label_box_height_px},
      {"closeIconPx", wm.close_icon_size_px},
      {"titleIconPx", wm.title_icon_size_px},
      {"nominalTextSp", wm.nominal_text_sp},
      {"sectors", std::move(sectors)},
  };
}

json SerializeTableGeometry(int32_t rate, float view_scale, float density, int slot_count_n,
                            int non_empty_k) {
  const auto tm =
      UuFolderGeometry::ComputeTableMetrics(rate, view_scale, density, slot_count_n, non_empty_k);
  json cells = json::array();
  for (const auto& c : tm.cell_offsets) {
    cells.push_back({
        {"left", c.left_px},
        {"top", c.top_px},
        {"right", c.right_px},
        {"bottom", c.bottom_px},
        {"visualPadding", c.is_visual_padding_cell},
    });
  }
  return {
      {"rowCount", tm.row_count},
      {"dividerPx", tm.even_divider_g_px},
      {"cellWidthPx", tm.cell_width_px},
      {"cellHeightPx", tm.cell_height_px},
      {"anchorSizePx", tm.anchor_size_px},
      {"cells", std::move(cells)},
  };
}

json SerializeMacroDraftState(const MacroEditorDraft& draft) {
  json steps = json::array();
  for (std::size_t i = 0; i < draft.Steps().size(); ++i) {
    const auto& s = draft.Steps()[i];
    const char* act = (s.action == MacroStepAction::Delay)     ? "delay"
                      : (s.action == MacroStepAction::Press)   ? "press"
                      : (s.action == MacroStepAction::Release) ? "release"
                                                               : "click";
    steps.push_back({
        {"index", static_cast<int>(i)},
        {"action", act},
        {"key", s.virtual_key},
        {"displayName", s.display_name},
        {"delayMs", s.delay_ms},
        {"placeholder", s.is_placeholder},
    });
  }
  return {
      {"selectedIndex", static_cast<int>(draft.SelectedIndex())},
      {"canSave", draft.CanSave()},
      {"hasPlaceholder", draft.HasUnfilledPlaceholder()},
      {"steps", std::move(steps)},
      {"exported", draft.ExportToJson()},
  };
}

json SerializeFolderDraftState(const FolderEditorModel& model, int32_t rate, float view_scale,
                               float density) {
  json slots = json::array();
  for (std::size_t i = 0; i < model.Slots().size(); ++i) {
    const auto& s = model.Slots()[i];
    slots.push_back({
        {"index", static_cast<int>(i)},
        {"empty", s.is_empty},
        {"widgetId", s.child_widget_id},
        {"label", s.label},
        {"displayName", s.display_name},
    });
  }
  json res = {
      {"kind", model.Kind() == FolderKind::Wheel ? "wheel" : "table"},
      {"slotCountN", model.SlotCountN()},
      {"nonEmptyCountK", model.NonEmptyKeyCountK()},
      {"visualCellCountM", model.VisualCellCountM()},
      {"selectedSlot", model.SelectedSlot().has_value()
                           ? static_cast<int>(*model.SelectedSlot())
                           : -1},
      {"canAddSlot", model.CanAddSlot()},
      {"canDeleteSlot", model.CanDeleteSelectedSlot()},
      {"canRemoveKey", model.CanRemoveKeyFromSelectedSlot()},
      {"canEnterArrangement", model.CanEnterArrangementPage()},
      {"slots", std::move(slots)},
  };
  if (model.Kind() == FolderKind::Wheel) {
    res["wheelGeometry"] = SerializeWheelGeometry(rate, view_scale, density, model.SlotCountN());
  } else {
    res["tableGeometry"] = SerializeTableGeometry(rate, view_scale, density, model.SlotCountN(),
                                                  model.NonEmptyKeyCountK());
  }
  return res;
}

}  // namespace

struct UuBridgeContext::Impl {
  std::mutex mutex;
  UuSessionFacade facade;
  MacroEditorDraft macro_draft;
  FolderEditorModel wheel_folder_draft{FolderKind::Wheel};
  FolderEditorModel table_folder_draft{FolderKind::Table};

  std::string Drain() { return DumpJson(facade.DrainOutboundCommandsJson()); }
};

UuBridgeContext::UuBridgeContext() : impl_(std::make_unique<Impl>()) {}
UuBridgeContext::~UuBridgeContext() = default;

std::string UuBridgeContext::UpdateMetrics(float density, float slop, int cw, int ch, int rw,
                                           int rh, int in_l, int in_t, int in_r, int in_b,
                                           int kb_top) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  DeviceMetrics dm{density, slop, cw, ch, rw, rh, in_l, in_t, in_r, in_b, kb_top};
  impl_->facade.UpdateDeviceMetrics(dm);
  return impl_->Drain();
}

void UuBridgeContext::SetEnhancements(bool long_press_right, bool floating_kb, bool persistent_mod,
                                      bool mouse_follows, bool anti_occlusion) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  EnhancementSwitches next = impl_->facade.Switches();
  next.single_finger_long_press_right_click = long_press_right;
  next.floating_resizable_keyboard = floating_kb;
  next.persistent_modifier_lock = persistent_mod;
  next.virtual_mouse_follows_pointer = mouse_follows;
  next.adaptive_anti_occlusion = anti_occlusion;
  impl_->facade.SetEnhancementSwitches(next);
}

void UuBridgeContext::SetPointerOptions(bool invert_wheel, bool fixed_mouse_pointer,
                                        bool fixed_picture) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetPointerOptions(invert_wheel, fixed_mouse_pointer, fixed_picture);
}

void UuBridgeContext::SetVirtualMouseStyle(int style) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetVirtualMouseStyle(
      style == 1 ? VirtualMouseStyle::CenteredPan : VirtualMouseStyle::FreeCursor);
}

std::string UuBridgeContext::SyncRemoteCursor(float u, float v) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SyncRemoteCursorNormalized(u, v);
  return impl_->Drain();
}

std::string UuBridgeContext::TriggerButtonClick(int button, float u, float v,
                                                bool use_current_cursor, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  LedgerMouseButton btn = LedgerMouseButton::Left;
  if (button == 2) {
    btn = LedgerMouseButton::Right;
  } else if (button == 3) {
    btn = LedgerMouseButton::Middle;
  }
  impl_->facade.TriggerButtonClick(btn, u, v, use_current_cursor, now_ms);
  return impl_->Drain();
}

void UuBridgeContext::SetHostCapabilities(const std::string& platform_str, bool rel_mouse,
                                          bool precise_wheel, bool native_touch, bool text_input,
                                          bool win_service, bool cursor_capture_control) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetHostCapabilities(ParseHostPlatform(platform_str), rel_mouse, precise_wheel,
                                    native_touch, text_input, win_service,
                                    cursor_capture_control);
}

std::string UuBridgeContext::SetUserMouseMode(int mode, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetUserMouseMode(crossdesk::UserMouseModeFromInt(mode), now_ms);
  return impl_->Drain();
}

int UuBridgeContext::GetUserMouseMode() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  return static_cast<int>(impl_->facade.UserMouseMode());
}

int UuBridgeContext::GetSmartMouseLockState() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  return static_cast<int>(impl_->facade.SmartMouseLockState());
}

std::string UuBridgeContext::SetPhysicalMouseConnected(bool connected, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetPhysicalMouseConnected(connected, now_ms);
  return impl_->Drain();
}

void UuBridgeContext::SetGameMouseSpeedPercent(int percent) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetGameMouseSpeedPercent(percent);
}

std::string UuBridgeContext::OnRemoteCursorState(bool visible, int render_mode, int hidden_reason,
                                                 bool position_valid, bool position_update,
                                                 float x, float y, int display_id,
                                                 int selected_display, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  crossdesk::CursorState state{};
  state.visible = visible;
  state.render_mode =
      (render_mode >= 0 && render_mode <= static_cast<int>(crossdesk::CursorRenderMode::unknown))
          ? static_cast<crossdesk::CursorRenderMode>(render_mode)
          : crossdesk::CursorRenderMode::legacy;
  state.hidden_reason =
      (hidden_reason >= 0 &&
       hidden_reason <= static_cast<int>(crossdesk::CursorHiddenReason::confined_by_app))
          ? static_cast<crossdesk::CursorHiddenReason>(hidden_reason)
          : crossdesk::CursorHiddenReason::unspecified;
  state.position_valid = position_valid;
  state.position_update = position_update;
  state.x = x;
  state.y = y;
  state.display_id = display_id;
  impl_->facade.OnRemoteCursorState(state, selected_display, now_ms);
  return impl_->Drain();
}

std::string UuBridgeContext::OnPhysicalMouseLockChanged(bool actually_locked, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnPhysicalMouseLockChanged(actually_locked, now_ms);
  return impl_->Drain();
}

std::string UuBridgeContext::OnToggleMouseLockShortcut(int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnToggleMouseLockShortcut(now_ms);
  return impl_->Drain();
}

std::string UuBridgeContext::SetUiBlockingForMouseLock(bool blocking, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetUiBlockingForMouseLock(blocking, now_ms);
  return impl_->Drain();
}

std::string UuBridgeContext::OnVideoAreaTappedForMouseLock(int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnVideoAreaTappedForMouseLock(now_ms);
  return impl_->Drain();
}

void UuBridgeContext::NotifyPendingDisplayChange() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.NotifyPendingDisplayOrResolutionChange();
}

std::string UuBridgeContext::OnRemoteVideoSize(int width, int height) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnRemoteVideoSizeChanged(width, height);
  return impl_->Drain();
}

std::string UuBridgeContext::ResetViewportZoom() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.ResetViewportZoom();
  return impl_->Drain();
}

std::string UuBridgeContext::SetControlMode(int mode, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetControlMode(static_cast<SessionControlMode>(std::clamp<int>(mode, 0, 4)),
                               now_ms);
  return impl_->Drain();
}

int UuBridgeContext::GetControlMode() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  return static_cast<int>(impl_->facade.ControlMode());
}

std::string UuBridgeContext::SetKeymappingEnabled(bool enabled, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetKeymappingEnabled(enabled, now_ms);
  return impl_->Drain();
}

bool UuBridgeContext::IsKeymappingEnabled() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  return impl_->facade.KeymappingEnabled();
}

std::string UuBridgeContext::SetViewOnly(bool view_only, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetViewOnly(view_only, now_ms);
  return impl_->Drain();
}

std::string UuBridgeContext::OnPauseOrBackground(int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnSessionPauseOrBackground(now_ms);
  return impl_->Drain();
}

std::string UuBridgeContext::OnTouchEvent(int action, int changed_id, const float* packed_points,
                                          int point_count, int64_t now_ms) {
  std::vector<TouchPointSample> pts;
  if (packed_points && point_count > 0) {
    const int n = std::min<int>(point_count, 10);
    pts.reserve(static_cast<std::size_t>(n));
    for (int i = 0; i < n; ++i) {
      TouchPointSample s;
      s.pointer_id = static_cast<int32_t>(packed_points[i * 4 + 0]);
      s.x_px = packed_points[i * 4 + 1];
      s.y_px = packed_points[i * 4 + 2];
      s.pressure = packed_points[i * 4 + 3];
      pts.push_back(s);
    }
  }
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnTouchEvent(static_cast<TouchEventAction>(std::clamp<int>(action, 0, 3)),
                             changed_id, pts, now_ms);
  return impl_->Drain();
}

std::string UuBridgeContext::OnVirtualMouseMove(float dx, float dy) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnVirtualMouseMove(dx, dy);
  return impl_->Drain();
}

std::string UuBridgeContext::OnVirtualMouseButton(int button, bool down) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnVirtualMouseButton(static_cast<LedgerMouseButton>(std::clamp<int>(button, 1, 3)),
                                     down);
  return impl_->Drain();
}

std::string UuBridgeContext::OnVirtualMouseScroll(float dy) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnVirtualMouseScroll(dy);
  return impl_->Drain();
}

std::string UuBridgeContext::OnVirtualMouseHidden() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnVirtualMouseHidden();
  return impl_->Drain();
}

std::string UuBridgeContext::OnPhysicalMouse(int kind, int device_id, float a, float b, bool flag) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  if (kind == 0) {
    impl_->facade.OnPhysicalMouseMove(device_id, a, b, flag);
  } else if (kind == 1) {
    impl_->facade.OnPhysicalMouseButton(
        device_id, static_cast<LedgerMouseButton>(std::clamp<int>(static_cast<int>(a), 1, 3)),
        flag);
  } else if (kind == 2) {
    impl_->facade.OnPhysicalMouseScroll(a, b);
  }
  return impl_->Drain();
}

std::string UuBridgeContext::OnPhysicalKeyAndroid(int device_id, int key_code, bool down,
                                                  bool repeat) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnPhysicalKeyAndroid(device_id, key_code, down, repeat);
  return impl_->Drain();
}

std::string UuBridgeContext::OnPhysicalKeyIosHid(int device_id, int hid_usage, bool down) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnPhysicalKeyIosHid(device_id, hid_usage, down);
  return impl_->Drain();
}

void UuBridgeContext::SetPhysicalKeySettings(bool rctrl_win, bool ralt_esc, bool alt_caps_tab) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.KeyMapper().SetPhysicalSettings({rctrl_win, ralt_esc, alt_caps_tab, false});
}

std::string UuBridgeContext::OnDeviceDisconnected(int device_id) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.OnPhysicalDeviceDisconnected(device_id);
  return impl_->Drain();
}

std::string UuBridgeContext::SetKeyboardOcclusion(int top_px) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetKeyboardOcclusionTop(top_px);
  return impl_->Drain();
}

std::string UuBridgeContext::SetComboMode(bool enabled) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetComboModeEnabled(enabled);
  return impl_->Drain();
}

std::string UuBridgeContext::GetKeyboardModifierStateJson() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  const auto& km = impl_->facade.KeyMapper();
  return DumpJson({
      {"combo", km.ComboModeEnabled()},
      {"ctrl", km.IsModifierLatched("Ctrl")},
      {"shift", km.IsModifierLatched("Shift")},
      {"alt", km.IsModifierLatched("Alt")},
      {"win", km.IsModifierLatched("Win")},
      {"ctrlLocked", km.IsModifierPersistentLocked("Ctrl")},
      {"shiftLocked", km.IsModifierPersistentLocked("Shift")},
      {"altLocked", km.IsModifierPersistentLocked("Alt")},
      {"winLocked", km.IsModifierPersistentLocked("Win")},
  });
}

std::string UuBridgeContext::OnScreenKey(const std::string& key_name, bool down,
                                         bool lock_gesture) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  if (down) {
    impl_->facade.OnScreenKeyTouchDown(key_name);
  } else {
    impl_->facade.OnScreenKeyTouchUp(key_name, lock_gesture);
  }
  return impl_->Drain();
}

std::string UuBridgeContext::ExecuteShortcut(const std::string& canonical_chord) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.ExecuteShortcut(canonical_chord);
  return impl_->Drain();
}

std::string UuBridgeContext::TriggerSystemAction(int kind) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.TriggerSystemAction(static_cast<SystemActionKind>(std::clamp<int>(kind, 0, 4)));
  return impl_->Drain();
}

std::string UuBridgeContext::LoadVkPlan(const std::string& plan_json) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  auto doc = plan_json.empty() ? std::optional<VkPlanDocument>(UuVkEngine::LoadDefaultPlan())
                               : UuVkEngine::ParsePlanJson(plan_json);
  if (doc.has_value()) {
    impl_->facade.SetActiveVkPlan(*doc);
  }
  return impl_->Drain();
}

std::string UuBridgeContext::GetActiveVkPlanJson() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  return DumpJson(UuVkEngine::SerializePlanJson(impl_->facade.VkEngine().ActivePlan()));
}

void UuBridgeContext::SetVkGlobalSettings(int opacity, float scale, int cam_sens, bool pinch,
                                          bool vibrate) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.SetVkGlobalSettings({opacity, scale, cam_sens, pinch, vibrate});
}

std::string UuBridgeContext::OnVkTouch(int action, int widget_id, float x, float y, float dx,
                                       float dy, float wheel_radius, int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  if (action == 0) {
    impl_->facade.OnVkWidgetTouchDown(widget_id, x, y, now_ms);
  } else if (action == 1) {
    impl_->facade.OnVkWidgetTouchMove(widget_id, x, y, dx, dy, wheel_radius);
  } else {
    impl_->facade.OnVkWidgetTouchUpOrCancel(widget_id, action == 3, now_ms);
  }
  return impl_->Drain();
}

std::string UuBridgeContext::GetVkRuntimeStatusJson(int64_t now_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  const auto& vk = impl_->facade.VkEngine();
  json widgets = json::array();
  for (const auto& w : vk.ActivePlan().widgets) {
    const auto ms = impl_->facade.MacroRunner().Status(w.id, now_ms);
    widgets.push_back({
        {"id", w.id},
        {"locked", vk.IsWidgetTapLocked(w.id)},
        {"expanded", vk.IsFolderExpanded(w.id)},
        {"macroRunning", ms.running},
        {"macroProgress", ms.progress_ratio},
    });
  }
  return DumpJson({{"allVisible", vk.AllWidgetsVisible()}, {"widgets", std::move(widgets)}});
}

void UuBridgeContext::SetAllVkWidgetsVisible(bool visible) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.VkEngine().SetAllWidgetsVisible(visible);
}

void UuBridgeContext::CollapseAllVkFolders() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->facade.VkEngine().CollapseAllFolders();
}

std::string UuBridgeContext::Tick(int64_t now_ms, int64_t* out_next_wake_ms) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  const int64_t next_ms = impl_->facade.Tick(now_ms);
  if (out_next_wake_ms) *out_next_wake_ms = next_ms;
  return impl_->Drain();
}

std::string UuBridgeContext::AndroidKeyCodeToUiName(int android_code) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  return impl_->facade.KeyMapper().AndroidKeyCodeToUiName(android_code);
}

std::string UuBridgeContext::IosHidUsageToUiName(int hid_usage) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  return impl_->facade.KeyMapper().IosHidUsageToUiName(hid_usage);
}

std::string UuBridgeContext::MacroDraftCommand(const std::string& cmd_json) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  auto req = json::parse(cmd_json, nullptr, false);
  std::string toast;
  std::string delay_text;
  if (req.is_object()) {
    const std::string op = req.value("op", "");
    if (op == "load") {
      impl_->macro_draft.LoadFromJson(req.value("sequence", json::array()));
    } else if (op == "clear") {
      impl_->macro_draft.ClearAll();
    } else if (op == "select") {
      impl_->macro_draft.SelectStep(static_cast<std::size_t>(std::max(0, req.value("index", 0))),
                                    &toast);
    } else if (op == "assign_key") {
      impl_->macro_draft.AssignKeyToSelected(req.value("key", ""), req.value("displayName", ""));
    } else if (op == "set_action") {
      const std::string a = req.value("action", "click");
      impl_->macro_draft.SetSelectedAction(a == "press"     ? MacroStepAction::Press
                                           : a == "release" ? MacroStepAction::Release
                                                            : MacroStepAction::Click);
    } else if (op == "add_next") {
      impl_->macro_draft.InsertSuccessorAfterSelected(&toast);
    } else if (op == "delete") {
      impl_->macro_draft.DeleteKeyStepAt(
          static_cast<std::size_t>(std::max(0, req.value("index", 0))));
    } else if (op == "edit_delay") {
      delay_text = impl_->macro_draft.EditDelayStepText(
          static_cast<std::size_t>(std::max(0, req.value("index", 0))), req.value("text", ""),
          req.value("blur", false));
    }
  }
  auto res = SerializeMacroDraftState(impl_->macro_draft);
  res["toast"] = toast;
  if (!delay_text.empty() || (req.is_object() && req.value("op", "") == "edit_delay")) {
    res["delayText"] = delay_text;
  }
  return DumpJson(res);
}

std::string UuBridgeContext::FolderDraftCommand(const std::string& cmd_json) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  auto req = json::parse(cmd_json, nullptr, false);
  const bool is_wheel = !req.is_object() || req.value("kind", "wheel") == "wheel";
  auto& model = is_wheel ? impl_->wheel_folder_draft : impl_->table_folder_draft;
  std::string toast;
  bool accepted = true;

  if (req.is_object()) {
    const std::string op = req.value("op", "");
    if (op == "reset") {
      model = FolderEditorModel(is_wheel ? FolderKind::Wheel : FolderKind::Table);
    } else if (op == "toggle_candidate") {
      accepted = model.ToggleInitialCandidate(req.value("widgetId", -1), req.value("label", ""),
                                              req.value("displayName", ""));
    } else if (op == "enter_arrange") {
      model.EnterArrangementFromInitialSelection();
    } else if (op == "load_slots") {
      std::vector<FolderSlotEntry> slots;
      if (req.contains("slots") && req["slots"].is_array()) {
        for (const auto& s : req["slots"]) {
          slots.push_back({s.value("empty", true), s.value("widgetId", -1), s.value("label", ""),
                           s.value("displayName", "")});
        }
      }
      model.LoadExistingSlots(slots);
    } else if (op == "select_slot") {
      const int idx = req.value("index", -1);
      model.SelectSlot(idx >= 0 ? std::optional<std::size_t>(static_cast<std::size_t>(idx))
                                : std::nullopt);
    } else if (op == "add_slot") {
      accepted = model.AddEmptySlotAfterSelected(&toast);
    } else if (op == "delete_slot") {
      accepted = model.DeleteSelectedSlot(&toast);
    } else if (op == "remove_key") {
      accepted = model.RemoveKeyInSelectedSlot();
    } else if (op == "assign_key") {
      accepted = model.AssignOrReplaceKeyInSelectedSlot(
          req.value("widgetId", -1), req.value("label", ""), req.value("displayName", ""));
    }
  }

  const int32_t rate = req.is_object() ? std::clamp(req.value("rate", 5), 1, 20) : 5;
  const float scale = req.is_object() ? req.value("scale", 1.0f) : 1.0f;
  const float density = req.is_object() ? req.value("density", 2.5f) : 2.5f;

  auto res = SerializeFolderDraftState(model, rate, scale, density);
  res["accepted"] = accepted;
  res["toast"] = toast;
  return DumpJson(res);
}

std::string UuBridgeContext::GetStaticCatalogJson(const std::string& platform_str) {
  const auto plat = ParseHostPlatform(platform_str);
  std::size_t cnt = 0;
  json letters = json::array();
  const auto* l_arr = data::GetLegacyKeyboardLetters(&cnt);
  for (std::size_t i = 0; i < cnt; ++i) letters.push_back(l_arr[i]);

  json funcs = json::array();
  const auto* f_arr = data::GetLegacyKeyboardFunctional(&cnt);
  for (std::size_t i = 0; i < cnt; ++i) funcs.push_back(f_arr[i]);

  json punct = json::array();
  const auto* p_arr = data::GetLegacyKeyboardPunctuation(&cnt);
  for (std::size_t i = 0; i < cnt; ++i) punct.push_back(p_arr[i]);

  json ui_keys = json::array();
  const auto* kd = data::GetUiKeyDictionary(&cnt);
  for (std::size_t i = 0; i < cnt; ++i) {
    if (kd[i].windows_vk > 0) ui_keys.push_back(kd[i].ui_name);
  }

  const auto defaults = UuKeyMapper::DefaultShortcutsForPlatform(plat);
  json shortcuts = UuKeyMapper::SerializeShortcuts(defaults);
  for (auto& item : shortcuts) {
    item["displayChord"] = UuKeyMapper::FormatChordForPlatform(item.value("keyName", ""), plat);
  }

  const std::string main_kb =
      (plat == HostPlatform::MacOS) ? "remote_keyboard_main_mac" : "remote_keyboard_main_win";
  const std::string sym_kb =
      (plat == HostPlatform::MacOS) ? "remote_keyboard_symbol_mac" : "remote_keyboard_symbol_win";
  const std::string land_kb = (plat == HostPlatform::MacOS) ? "remote_keyboard_landscape_mac"
                                                            : "remote_keyboard_landscape_win";

  return DumpJson({
      {"legacyLetters", std::move(letters)},
      {"legacyFunctional", std::move(funcs)},
      {"legacyPunctuation", std::move(punct)},
      {"uiKeyNames", std::move(ui_keys)},
      {"defaultShortcuts", std::move(shortcuts)},
      {"defaultVkPlan", json::parse(data::GetDefaultVkPlanJson(), nullptr, false)},
      {"floatingLayouts",
       {
           {"main", json::parse(data::GetFloatingKeyboardLayoutJson(main_kb), nullptr, false)},
           {"symbol", json::parse(data::GetFloatingKeyboardLayoutJson(sym_kb), nullptr, false)},
           {"fn", json::parse(data::GetFloatingKeyboardLayoutJson("remote_keyboard_fn"), nullptr,
                              false)},
           {"landscape", json::parse(data::GetFloatingKeyboardLayoutJson(land_kb), nullptr, false)},
       }},
  });
}

std::string UuBridgeContext::GetBuiltinVkPlanCatalogJson() {
  return presets::GetBuiltinVkPresetCatalogJson();
}

std::string UuBridgeContext::GetBuiltinVkPlanJson(const std::string& plan_id) {
  return presets::GetBuiltinVkPresetJson(plan_id);
}

std::string UuBridgeContext::FormatChord(const std::string& canonical_chord,
                                         const std::string& platform_str) {
  return UuKeyMapper::FormatChordForPlatform(canonical_chord, ParseHostPlatform(platform_str));
}

std::string UuBridgeContext::ComputeWheelGeometryJson(int rate, float view_scale, float density,
                                                      int slot_count_n) {
  return DumpJson(SerializeWheelGeometry(rate, view_scale, density, slot_count_n));
}

std::string UuBridgeContext::ComputeTableGeometryJson(int rate, float view_scale, float density,
                                                      int slot_count_n, int non_empty_k) {
  return DumpJson(SerializeTableGeometry(rate, view_scale, density, slot_count_n, non_empty_k));
}

uint8_t UuBridgeContext::Compute8WayDirectionMask(float dx, float dy, float outer_radius_px,
                                                  float deadzone_ratio) {
  return UuVkEngine::Compute8WayDirectionMask(dx, dy, outer_radius_px, deadzone_ratio);
}

}  // namespace crossdesk::uu
