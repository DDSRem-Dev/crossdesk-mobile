#include "uu_session/uu_session_facade.h"

#include <algorithm>
#include <utility>

namespace crossdesk::uu {

UuSessionFacade::UuSessionFacade() = default;

void UuSessionFacade::PushViewportUpdate() {
  OutboundCommand cmd;
  cmd.kind = OutboundCommand::Kind::ViewportUpdated;
  cmd.viewport = viewport_.Snapshot();
  pending_out_.push_back(std::move(cmd));
}

void UuSessionFacade::UpdateDeviceMetrics(const DeviceMetrics& metrics) {
  const bool size_changed = (metrics.container_width_px != viewport_.Metrics().container_width_px ||
                             metrics.container_height_px != viewport_.Metrics().container_height_px);
  viewport_.SetDeviceMetrics(metrics);
  if (size_changed) {
    vk_.OnContainerResized();
  }
  PushViewportUpdate();
}

void UuSessionFacade::SetEnhancementSwitches(const EnhancementSwitches& switches) {
  switches_ = switches;
  gesture_.SetInvertWheel(switches_.invert_wheel);
  viewport_.SetFixedMousePointer(switches_.fixed_mouse_pointer);
  viewport_.SetFixedPicture(switches_.fixed_picture);
}

void UuSessionFacade::SetPointerOptions(bool invert_wheel, bool fixed_mouse_pointer,
                                        bool fixed_picture) {
  switches_.invert_wheel = invert_wheel;
  switches_.fixed_mouse_pointer = fixed_mouse_pointer;
  switches_.fixed_picture = fixed_picture;
  switches_.virtual_mouse_style =
      fixed_mouse_pointer ? VirtualMouseStyle::CenteredPan : VirtualMouseStyle::FreeCursor;
  gesture_.SetInvertWheel(invert_wheel);
  viewport_.SetFixedMousePointer(fixed_mouse_pointer);
  viewport_.SetFixedPicture(fixed_picture);
}

void UuSessionFacade::SetVirtualMouseStyle(VirtualMouseStyle style) {
  switches_.virtual_mouse_style = style;
  switches_.fixed_mouse_pointer = (style == VirtualMouseStyle::CenteredPan);
  switches_.fixed_picture = false;
  switches_.virtual_mouse_follows_pointer = false;
  viewport_.SetFixedMousePointer(switches_.fixed_mouse_pointer);
  viewport_.SetFixedPicture(false);
}

crossdesk::SmartMouseGuards UuSessionFacade::BuildSmartMouseGuards() const {
  crossdesk::SmartMouseGuards g{};
  g.connected = physical_mouse_connected_;
  g.relative_mouse_supported = host_supports_relative_mouse_;
  g.control_enabled = !IsViewOnly();
  g.window_active = session_active_for_mouse_lock_;
  g.pointer_in_video = physical_mouse_connected_;
  g.ui_blocking = ui_blocking_for_mouse_lock_;
  return g;
}

void UuSessionFacade::ApplySmartMouseDecision(const crossdesk::SmartMouseDecision& decision) {
  const bool want_lock = decision.want_relative_capture;
  gesture_.SetPhysicalMouseLocked(want_lock);
  viewport_.SetCursorVisible(!want_lock);

  if (decision.should_warp_to_remote) {
    viewport_.SetCursorNormalized(decision.warp_remote_x, decision.warp_remote_y);
    PushViewportUpdate();
  }

  const auto lock_state = decision.lock_state;
  const auto user_mode = smart_mouse_.user_mode();
  if (want_lock != physical_pointer_lock_emitted_ ||
      lock_state != emitted_lock_state_ ||
      user_mode != emitted_user_mode_ ||
      decision.emit_lock_toast || decision.emit_unlock_toast) {
    physical_pointer_lock_emitted_ = want_lock;
    emitted_lock_state_ = lock_state;
    emitted_user_mode_ = user_mode;
    OutboundCommand lock_cmd;
    lock_cmd.kind = OutboundCommand::Kind::SetPhysicalPointerLock;
    lock_cmd.bool_flag = want_lock;
    lock_cmd.smart_mouse_lock_state = static_cast<int>(lock_state);
    lock_cmd.user_mouse_mode = static_cast<int>(user_mode);
    lock_cmd.emit_lock_toast = decision.emit_lock_toast;
    lock_cmd.emit_unlock_toast = decision.emit_unlock_toast;
    pending_out_.push_back(std::move(lock_cmd));
    PushViewportUpdate();
  }

  if (host_supports_cursor_capture_control_) {
    const bool want_embed = want_lock && decision.want_host_embed_cursor;
    if (want_embed != host_cursor_capture_sent_) {
      host_cursor_capture_sent_ = want_embed;
      OutboundCommand cap_cmd;
      cap_cmd.kind = OutboundCommand::Kind::SetHostCursorCapture;
      cap_cmd.bool_flag = want_embed;
      pending_out_.push_back(std::move(cap_cmd));
    }
  }
}

void UuSessionFacade::SetUserMouseMode(crossdesk::UserMouseMode mode, int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  session_active_for_mouse_lock_ = true;
  smart_mouse_.SetGuards(BuildSmartMouseGuards(), now_ms);
  const auto decision = smart_mouse_.SetUserMode(mode, now_ms);
  ApplySmartMouseDecision(decision);
}

void UuSessionFacade::SetPhysicalMouseConnected(bool connected, int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  physical_mouse_connected_ = connected;
  if (connected) session_active_for_mouse_lock_ = true;
  const auto decision = smart_mouse_.SetGuards(BuildSmartMouseGuards(), now_ms);
  ApplySmartMouseDecision(decision);
}

void UuSessionFacade::SetGameMouseSpeedPercent(int percent) {
  game_mouse_speed_percent_ = std::clamp(percent, 20, 300);
  gesture_.SetPhysicalMouseSpeedGain(game_mouse_speed_percent_ / 100.0f);
}

void UuSessionFacade::OnRemoteCursorState(const crossdesk::CursorState& state,
                                          int selected_display, int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  if (state.position_valid && state.position_update &&
      (selected_display < 0 || state.display_id == selected_display)) {
    viewport_.SetCursorNormalized(state.x, state.y);
  }
  const auto decision = smart_mouse_.OnRemoteCursorState(state, selected_display, now_ms);
  ApplySmartMouseDecision(decision);
}

void UuSessionFacade::OnPhysicalMouseLockChanged(bool actually_locked, int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  if (!actually_locked && smart_mouse_.is_locked()) {
    const auto decision = smart_mouse_.OnExternalLockLost(now_ms);
    ApplySmartMouseDecision(decision);
  }
}

void UuSessionFacade::OnToggleMouseLockShortcut(int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  session_active_for_mouse_lock_ = true;
  smart_mouse_.SetGuards(BuildSmartMouseGuards(), now_ms);
  const auto decision = smart_mouse_.OnToggleShortcut(now_ms);
  ApplySmartMouseDecision(decision);
}

void UuSessionFacade::SetUiBlockingForMouseLock(bool blocking, int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  ui_blocking_for_mouse_lock_ = blocking;
  if (!blocking) session_active_for_mouse_lock_ = true;
  const auto decision = smart_mouse_.SetGuards(BuildSmartMouseGuards(), now_ms);
  ApplySmartMouseDecision(decision);
}

void UuSessionFacade::OnVideoAreaTappedForMouseLock(int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  session_active_for_mouse_lock_ = true;
  smart_mouse_.SetGuards(BuildSmartMouseGuards(), now_ms);
  const auto decision = smart_mouse_.OnVideoClick(now_ms);
  ApplySmartMouseDecision(decision);
}

void UuSessionFacade::SyncRemoteCursorNormalized(float u, float v) {
  viewport_.SetCursorNormalized(u, v);
  PushViewportUpdate();
}

void UuSessionFacade::TriggerButtonClick(LedgerMouseButton button, float u, float v,
                                         bool use_current_cursor, int64_t now_ms) {
  gesture_.TriggerButtonClick(button, u, v, use_current_cursor, now_ms, viewport_, ledger_,
                              pending_out_);
}

void UuSessionFacade::SetHostCapabilities(crossdesk::HostPlatform platform,
                                          bool supports_relative_mouse,
                                          bool supports_precise_wheel, bool supports_native_touch,
                                          bool supports_text_input,
                                          bool windows_service_available,
                                          bool supports_cursor_capture_control) {
  host_platform_ = platform;
  supports_native_touch_ = supports_native_touch;
  supports_text_input_ = supports_text_input;
  windows_service_available_ = windows_service_available;
  host_supports_relative_mouse_ = supports_relative_mouse;
  host_supports_cursor_capture_control_ = supports_cursor_capture_control;
  gesture_.SetHostSupportsRelativeMouse(supports_relative_mouse);
  gesture_.SetHostSupportsPreciseWheel(supports_precise_wheel);
  const auto decision = smart_mouse_.SetGuards(BuildSmartMouseGuards(), last_known_now_ms_);
  ApplySmartMouseDecision(decision);
}

void UuSessionFacade::OnRemoteVideoSizeChanged(int width, int height) {
  viewport_.OnRemoteVideoSizeChanged(width, height);
  PushViewportUpdate();
}

void UuSessionFacade::ResetViewportZoom() {
  viewport_.ResetZoom();
  PushViewportUpdate();
}

void UuSessionFacade::SetControlMode(SessionControlMode mode, int64_t now_ms) {
  if (mode == SessionControlMode::RawMultiTouch && !supports_native_touch_) {
    mode = SessionControlMode::NormalTouch;
  }
  if (mode != SessionControlMode::KeymappingVk && mode != SessionControlMode::ViewOnly) {
    saved_non_vk_mode_ = mode;
  }
  if (gesture_.Mode() == SessionControlMode::KeymappingVk &&
      mode != SessionControlMode::KeymappingVk) {
    vk_.StopAllRuntimeInputs(macro_runner_, ledger_, pending_out_);
  }
  gesture_.SetVkPinchZoomAllowed(vk_.GlobalSettings().pinch_zoom_enabled);
  gesture_.SetMode(mode, now_ms, ledger_, pending_out_);
  if (mode == SessionControlMode::ViewOnly) {
    auto flushed = ledger_.FlushAll();
    for (auto& c : flushed) pending_out_.push_back(std::move(c));
  }
}

void UuSessionFacade::SetKeymappingEnabled(bool enabled, int64_t now_ms) {
  if (IsViewOnly()) return;
  if (enabled) {
    if (gesture_.Mode() != SessionControlMode::KeymappingVk) {
      saved_non_vk_mode_ = gesture_.Mode();
      SetControlMode(SessionControlMode::KeymappingVk, now_ms);
    }
  } else if (gesture_.Mode() == SessionControlMode::KeymappingVk) {
    SetControlMode(saved_non_vk_mode_, now_ms);
  }
}

void UuSessionFacade::SetViewOnly(bool view_only, int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  if (view_only) {
    vk_.StopAllRuntimeInputs(macro_runner_, ledger_, pending_out_);
    key_mapper_.SetComboModeEnabled(false, ledger_, pending_out_);
    gesture_.SetMode(SessionControlMode::ViewOnly, now_ms, ledger_, pending_out_);
    auto flushed = ledger_.FlushAll();
    for (auto& c : flushed) pending_out_.push_back(std::move(c));
  } else if (gesture_.Mode() == SessionControlMode::ViewOnly) {
    gesture_.SetMode(saved_non_vk_mode_, now_ms, ledger_, pending_out_);
  }
  const auto decision = smart_mouse_.SetGuards(BuildSmartMouseGuards(), now_ms);
  ApplySmartMouseDecision(decision);
}

void UuSessionFacade::OnSessionPauseOrBackground(int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  session_active_for_mouse_lock_ = false;
  const auto decision = smart_mouse_.SetGuards(BuildSmartMouseGuards(), now_ms);
  ApplySmartMouseDecision(decision);
  gesture_.CancelAll(now_ms, ledger_, pending_out_);
  vk_.StopAllRuntimeInputs(macro_runner_, ledger_, pending_out_);
  key_mapper_.SetComboModeEnabled(false, ledger_, pending_out_);
  auto flushed = ledger_.FlushAll();
  for (auto& c : flushed) pending_out_.push_back(std::move(c));
}

void UuSessionFacade::OnTouchEvent(TouchEventAction action, int32_t changed_pointer_id,
                                   const std::vector<TouchPointSample>& active_points,
                                   int64_t now_ms) {
  gesture_.SetVkPinchZoomAllowed(vk_.GlobalSettings().pinch_zoom_enabled);
  gesture_.OnTouchEvent(action, changed_pointer_id, active_points, now_ms, switches_, viewport_,
                        ledger_, pending_out_);
}

void UuSessionFacade::OnVirtualMouseMove(float dx_px, float dy_px) {
  gesture_.OnVirtualMouseMoveDelta(dx_px, dy_px, viewport_, pending_out_);
}

void UuSessionFacade::OnVirtualMouseButton(LedgerMouseButton button, bool is_down) {
  gesture_.OnVirtualMouseButton(button, is_down, viewport_, ledger_, pending_out_);
}

void UuSessionFacade::OnVirtualMouseScroll(float dy_px) {
  gesture_.OnVirtualMouseWheelDelta(dy_px, viewport_, pending_out_);
}

void UuSessionFacade::OnVirtualMouseHidden() {
  auto flushed = ledger_.FlushSource(InputSourceKind::VirtualMousePanel);
  for (auto& c : flushed) pending_out_.push_back(std::move(c));
}

void UuSessionFacade::OnPhysicalMouseMove(int32_t device_id, float x_or_dx, float y_or_dy,
                                          bool is_relative) {
  if (!physical_mouse_connected_) {
    SetPhysicalMouseConnected(true, last_known_now_ms_);
  }
  if (!smart_mouse_.is_locked()) {
    const auto d = smart_mouse_.OnPointerActivity(last_known_now_ms_);
    ApplySmartMouseDecision(d);
  }
  gesture_.OnPhysicalMouseMove(device_id, x_or_dx, y_or_dy, is_relative, viewport_, pending_out_);
}

void UuSessionFacade::OnPhysicalMouseButton(int32_t device_id, LedgerMouseButton button,
                                            bool is_down) {
  if (!physical_mouse_connected_) {
    SetPhysicalMouseConnected(true, last_known_now_ms_);
  }
  if (is_down &&
      smart_mouse_.lock_state() == crossdesk::SmartMouseLockState::SuspendedWaitingClick) {
    OnVideoAreaTappedForMouseLock(last_known_now_ms_);
    if (smart_mouse_.is_locked()) {
      // Swallow wake-up click that resumed locked game mouse.
      return;
    }
  }
  gesture_.OnPhysicalMouseButton(device_id, button, is_down, viewport_, ledger_, pending_out_);
}

void UuSessionFacade::OnPhysicalMouseScroll(float h_notches, float v_notches) {
  gesture_.OnPhysicalMouseScroll(h_notches, v_notches, viewport_, pending_out_);
}

void UuSessionFacade::OnPhysicalKeyAndroid(int32_t device_id, int32_t android_key_code,
                                           bool is_down, bool is_repeat) {
  if (IsViewOnly() && is_down) return;
  if (is_down) smart_mouse_.OnKeyboardActivity(last_known_now_ms_);
  key_mapper_.OnPhysicalKeyAndroid(device_id, android_key_code, is_down, is_repeat, host_platform_,
                                   ledger_, pending_out_);
}

void UuSessionFacade::OnPhysicalKeyIosHid(int32_t device_id, int32_t hid_usage, bool is_down) {
  if (IsViewOnly() && is_down) return;
  if (is_down) smart_mouse_.OnKeyboardActivity(last_known_now_ms_);
  key_mapper_.OnPhysicalKeyIosHid(device_id, hid_usage, is_down, host_platform_, ledger_,
                                  pending_out_);
}

void UuSessionFacade::OnPhysicalDeviceDisconnected(int32_t device_id) {
  for (auto src : {InputSourceKind::PhysicalKeyboard, InputSourceKind::PhysicalMouse}) {
    auto flushed = ledger_.FlushDevice(src, device_id);
    for (auto& c : flushed) pending_out_.push_back(std::move(c));
  }
}

void UuSessionFacade::SetKeyboardOcclusionTop(int keyboard_top_px) {
  viewport_.SetKeyboardOcclusionTop(keyboard_top_px, switches_.adaptive_anti_occlusion);
  PushViewportUpdate();
}

void UuSessionFacade::SetComboModeEnabled(bool enabled) {
  key_mapper_.SetComboModeEnabled(enabled, ledger_, pending_out_);
}

void UuSessionFacade::OnScreenKeyTouchDown(std::string_view ui_key_name) {
  if (IsViewOnly()) return;
  key_mapper_.OnScreenKeyTouchDown(ui_key_name, ledger_, pending_out_);
}

void UuSessionFacade::OnScreenKeyTouchUp(std::string_view ui_key_name,
                                         bool lock_gesture_triggered) {
  if (IsViewOnly() && !ledger_.HasAnyHeld()) return;
  key_mapper_.OnScreenKeyTouchUp(ui_key_name, lock_gesture_triggered, switches_, ledger_,
                                 pending_out_);
}

bool UuSessionFacade::ExecuteShortcut(std::string_view canonical_key_name) {
  if (IsViewOnly()) return false;
  return key_mapper_.ExecuteShortcut(canonical_key_name, host_platform_, windows_service_available_,
                                     ledger_, pending_out_);
}

void UuSessionFacade::TriggerSystemAction(SystemActionKind kind) {
  if (IsViewOnly()) return;
  switch (kind) {
    case SystemActionKind::ShowDesktop:
      if (host_platform_ == crossdesk::HostPlatform::MacOS) {
        // Send standard VK_F11 (0x7A) tagged with extended=true so our macOS desktop
        // host triggers native Mission Control Show Desktop (sliding all windows aside
        // and toggling back on a second tap), while remaining wire-compatible with F11.
        auto make_f11 = [](bool down) {
          OutboundCommand cmd;
          cmd.kind = OutboundCommand::Kind::SendWireAction;
          cmd.wire_action.type = crossdesk::ControlType::keyboard;
          cmd.wire_action.k.key_value = 0x7A;
          cmd.wire_action.k.scan_code = 0x57;
          cmd.wire_action.k.extended = true;
          cmd.wire_action.k.flag =
              down ? crossdesk::KeyFlag::key_down : crossdesk::KeyFlag::key_up;
          return cmd;
        };
        pending_out_.push_back(make_f11(true));
        pending_out_.push_back(make_f11(false));
      } else {
        ExecuteShortcut("Win+D");
      }
      break;
    case SystemActionKind::ShowAllWindows:
      if (host_platform_ == crossdesk::HostPlatform::MacOS) {
        ExecuteShortcut("Ctrl+Up");
      } else if (host_platform_ == crossdesk::HostPlatform::Linux) {
        ExecuteShortcut("Win");
      } else {
        ExecuteShortcut("Win+Tab");
      }
      break;
    case SystemActionKind::TaskManagerOrForceQuit:
      if (host_platform_ == crossdesk::HostPlatform::MacOS) {
        ExecuteShortcut("Win+Alt+Esc");
      } else {
        ExecuteShortcut("Ctrl+Shift+Esc");
      }
      break;
    case SystemActionKind::LockWorkstation:
      if (windows_service_available_ || host_platform_ == crossdesk::HostPlatform::Windows) {
        OutboundCommand lock_cmd;
        lock_cmd.kind = OutboundCommand::Kind::SendWireAction;
        lock_cmd.wire_action.type = crossdesk::ControlType::service_command;
        lock_cmd.wire_action.c.flag = crossdesk::ServiceCommandFlag::lock_workstation;
        pending_out_.push_back(std::move(lock_cmd));
        if (!windows_service_available_) {
          ExecuteShortcut("Win+L");
        }
      } else if (host_platform_ == crossdesk::HostPlatform::MacOS) {
        ExecuteShortcut("Ctrl+Win+Q");
      } else {
        ExecuteShortcut("Win+L");
      }
      break;
    case SystemActionKind::SecureAttentionCtrlAltDel: {
      OutboundCommand sas;
      sas.kind = OutboundCommand::Kind::SendWireAction;
      sas.wire_action.type = crossdesk::ControlType::service_command;
      sas.wire_action.c.flag = crossdesk::ServiceCommandFlag::send_sas;
      pending_out_.push_back(std::move(sas));
      break;
    }
  }
}

void UuSessionFacade::SetActiveVkPlan(const VkPlanDocument& plan) {
  vk_.StopAllRuntimeInputs(macro_runner_, ledger_, pending_out_);
  vk_.SetActivePlan(plan, ledger_, pending_out_);

  UuGestureArbiter::VkViewControlConfig cfg;
  if (plan.game_view_control.has_value()) {
    const auto& g = *plan.game_view_control;
    cfg.has_config = true;
    cfg.is_open = g.is_open && g.drag_enable;
    cfg.game_touch_forbidden = g.game_touch_forbidden;
    cfg.right_half_only = (g.zone == "right_half");
    cfg.sens_x = std::clamp(g.sensitivity_x / 4.0f, 0.25f, 3.0f);
    cfg.sens_y = std::clamp(g.sensitivity_y / 3.0f, 0.25f, 3.0f);
    if (g.drag_type == "right") {
      cfg.drag_button = 2;
    } else if (g.drag_type == "left") {
      cfg.drag_button = 1;
    } else if (g.drag_type == "middle") {
      cfg.drag_button = 3;
    } else {
      cfg.drag_button = 0;
    }
    cfg.move_to_click = g.drag_move_to_click;
  } else {
    cfg.has_config = false;
    cfg.is_open = true;
    cfg.sens_x = std::clamp(plan.viewport_x_sens, 0.25f, 3.0f);
    cfg.sens_y = std::clamp(plan.viewport_y_sens, 0.25f, 3.0f);
  }
  gesture_.SetVkViewControl(cfg);
  gesture_.SetVkCameraSensitivity(vk_.GlobalSettings().camera_sensitivity);
}

void UuSessionFacade::SetVkGlobalSettings(const VkGlobalSettings& settings) {
  vk_.SetGlobalSettings(settings);
  gesture_.SetVkPinchZoomAllowed(settings.pinch_zoom_enabled);
  gesture_.SetVkCameraSensitivity(settings.camera_sensitivity);
}

void UuSessionFacade::OnVkWidgetTouchDown(int32_t widget_id, float x_px, float y_px,
                                          int64_t now_ms) {
  if (IsViewOnly()) return;
  vk_.OnWidgetTouchDown(widget_id, x_px, y_px, now_ms, key_mapper_, viewport_, gesture_,
                        macro_runner_, ledger_, pending_out_);
}

void UuSessionFacade::OnVkWidgetTouchMove(int32_t widget_id, float x_px, float y_px, float dx_px,
                                          float dy_px, float wheel_radius_px) {
  if (IsViewOnly()) return;
  vk_.OnWidgetTouchMove(widget_id, x_px, y_px, dx_px, dy_px, wheel_radius_px, key_mapper_,
                        viewport_, ledger_, pending_out_);
}

void UuSessionFacade::OnVkWidgetTouchUpOrCancel(int32_t widget_id, bool is_cancel, int64_t now_ms) {
  vk_.OnWidgetTouchUpOrCancel(widget_id, is_cancel, now_ms, key_mapper_, viewport_, gesture_,
                              macro_runner_, ledger_, pending_out_);
}

int64_t UuSessionFacade::Tick(int64_t now_ms) {
  last_known_now_ms_ = std::max(last_known_now_ms_, now_ms);
  const auto sm_decision = smart_mouse_.Tick(now_ms);
  ApplySmartMouseDecision(sm_decision);
  const int64_t t1 = gesture_.Tick(now_ms, switches_, viewport_, ledger_, pending_out_);
  const int64_t t2 = macro_runner_.Tick(now_ms, key_mapper_, viewport_, ledger_, pending_out_);
  const int64_t t3 = vk_.Tick(now_ms, viewport_, pending_out_);
  const int64_t t4 = sm_decision.next_tick_ms;
  int64_t earliest = 0;
  for (int64_t t : {t1, t2, t3, t4}) {
    if (t > 0) earliest = (earliest == 0) ? t : std::min(earliest, t);
  }
  return earliest;
}

std::vector<OutboundCommand> UuSessionFacade::DrainOutboundCommands() {
  std::vector<OutboundCommand> result;
  result.swap(pending_out_);
  return result;
}

nlohmann::json UuSessionFacade::DrainOutboundCommandsJson() {
  const auto cmds = DrainOutboundCommands();
  nlohmann::json arr = nlohmann::json::array();
  for (const auto& c : cmds) {
    switch (c.kind) {
      case OutboundCommand::Kind::SendWireAction: {
        nlohmann::json item = {
            {"kind", "wire"},
            {"bypassViewOnly", c.bypass_view_only},
            {"actionType", static_cast<int>(c.wire_action.type)},
            {"payload", c.wire_action.to_json()},
        };
        if (c.wire_action.type == crossdesk::ControlType::mouse) {
          item["mouse"] = {
              {"x", c.wire_action.m.x},
              {"y", c.wire_action.m.y},
              {"flag", static_cast<int>(c.wire_action.m.flag)},
              {"s", c.wire_action.m.s},
              {"wheelDelta", c.wire_action.m.wheel_delta},
          };
        } else if (c.wire_action.type == crossdesk::ControlType::touch_frame) {
          const bool single_up =
              c.wire_action.contacts.size() == 1 &&
              c.wire_action.contacts[0].phase == crossdesk::TouchPhase::up &&
              !c.wire_action.contacts[0].pen.has_value();
          item["touchRelease"] = single_up;
        } else if (c.wire_action.type == crossdesk::ControlType::keyboard) {
          item["key"] = {
              {"vk", static_cast<int>(c.wire_action.k.key_value)},
              {"down", c.wire_action.k.flag == crossdesk::KeyFlag::key_down},
          };
        }
        arr.push_back(std::move(item));
        break;
      }
      case OutboundCommand::Kind::SendRelativeMouse:
        arr.push_back({
            {"kind", "rel_mouse"},
            {"bypassViewOnly", c.bypass_view_only},
            {"flag", c.mouse_flag},
            {"dx", c.rel_dx},
            {"dy", c.rel_dy},
            {"wheel", c.wheel_delta},
        });
        break;
      case OutboundCommand::Kind::ViewportUpdated:
        arr.push_back({
            {"kind", "viewport"},
            {"scale", c.viewport.scale},
            {"tx", c.viewport.translation_x_px},
            {"ty", c.viewport.translation_y_px},
            {"frameLeft", c.viewport.frame_left_px},
            {"frameTop", c.viewport.frame_top_px},
            {"frameWidth", c.viewport.frame_width_px},
            {"frameHeight", c.viewport.frame_height_px},
            {"cursorU", c.viewport.cursor_norm_u},
            {"cursorV", c.viewport.cursor_norm_v},
            {"cursorX", c.viewport.cursor_screen_x_px},
            {"cursorY", c.viewport.cursor_screen_y_px},
            {"cursorVisible", c.viewport.cursor_visible},
        });
        break;
      case OutboundCommand::Kind::TriggerHaptic:
        arr.push_back({{"kind", "haptic"}});
        break;
      case OutboundCommand::Kind::ToggleKeyboardPanel:
        arr.push_back({{"kind", "toggle_keyboard"}});
        break;
      case OutboundCommand::Kind::ToggleVkVisibility:
        arr.push_back({{"kind", "toggle_vk_visibility"}});
        break;
      case OutboundCommand::Kind::ToastMessage:
        arr.push_back({{"kind", "toast"}, {"message", c.message}});
        break;
      case OutboundCommand::Kind::SetPhysicalPointerLock:
        arr.push_back({
            {"kind", "physical_pointer_lock"},
            {"locked", c.bool_flag},
            {"lockState", c.smart_mouse_lock_state},
            {"userMode", c.user_mouse_mode},
            {"emitLockToast", c.emit_lock_toast},
            {"emitUnlockToast", c.emit_unlock_toast},
        });
        break;
      case OutboundCommand::Kind::SetHostCursorCapture:
        arr.push_back({
            {"kind", "host_cursor_capture"},
            {"embedCursor", c.bool_flag},
        });
        break;
    }
  }
  return arr;
}

}  // namespace crossdesk::uu
