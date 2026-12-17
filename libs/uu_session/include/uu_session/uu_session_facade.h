#pragma once

#include <cstdint>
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
#include "uu_session/uu_vk_engine.h"

namespace crossdesk::uu {

// Unified, deterministic C++17 session controller facade shared by Android JNI & iOS ObjC++.
// External callers synchronize access on the UI/Controller thread and pump OutboundCommands.
class UuSessionFacade {
 public:
  UuSessionFacade();

  void UpdateDeviceMetrics(const DeviceMetrics& metrics);
  void SetEnhancementSwitches(const EnhancementSwitches& switches);
  void SetPointerOptions(bool invert_wheel, bool fixed_mouse_pointer, bool fixed_picture);
  const EnhancementSwitches& Switches() const { return switches_; }
  void SyncRemoteCursorNormalized(float u, float v);
  void TriggerButtonClick(LedgerMouseButton button, float u, float v, bool use_current_cursor,
                          int64_t now_ms);

  void SetHostCapabilities(crossdesk::HostPlatform platform, bool supports_relative_mouse,
                           bool supports_precise_wheel, bool supports_native_touch,
                           bool supports_text_input, bool windows_service_available);

  void NotifyPendingDisplayOrResolutionChange() { viewport_.NotifyPendingDisplayOrResolutionChange(); }
  void OnRemoteVideoSizeChanged(int width, int height);
  void ResetViewportZoom();

  // Control mode transitions (NormalTouch, NormalPointer, RawMultiTouch, KeymappingVk, ViewOnly)
  void SetControlMode(SessionControlMode mode, int64_t now_ms);
  SessionControlMode ControlMode() const { return gesture_.Mode(); }

  // Toggles Keymapping (mode_vk) ON/OFF, restoring previous touch/pointer mode when turned OFF.
  void SetKeymappingEnabled(bool enabled, int64_t now_ms);
  bool KeymappingEnabled() const { return gesture_.Mode() == SessionControlMode::KeymappingVk; }

  void SetViewOnly(bool view_only, int64_t now_ms);
  bool IsViewOnly() const { return gesture_.Mode() == SessionControlMode::ViewOnly; }

  // Mandatory safety flush when entering PiP, background, losing focus, or disconnecting!
  void OnSessionPauseOrBackground(int64_t now_ms);

  // Touch, Virtual Mouse & Physical Peripheral Entry Points
  void OnTouchEvent(TouchEventAction action, int32_t changed_pointer_id,
                    const std::vector<TouchPointSample>& active_points, int64_t now_ms);
  void OnVirtualMouseMove(float dx_px, float dy_px);
  void OnVirtualMouseButton(LedgerMouseButton button, bool is_down);
  void OnVirtualMouseScroll(float dy_px);
  void OnVirtualMouseHidden();

  void OnPhysicalMouseMove(int32_t device_id, float x_or_dx, float y_or_dy, bool is_relative);
  void OnPhysicalMouseButton(int32_t device_id, LedgerMouseButton button, bool is_down);
  void OnPhysicalMouseScroll(float h_notches, float v_notches);
  void OnPhysicalKeyAndroid(int32_t device_id, int32_t android_key_code, bool is_down,
                            bool is_repeat);
  void OnPhysicalKeyIosHid(int32_t device_id, int32_t hid_usage, bool is_down);
  void OnPhysicalDeviceDisconnected(int32_t device_id);

  // Built-in PC Keyboard, IME & Shortcuts
  void SetKeyboardOcclusionTop(int keyboard_top_px);
  void SetComboModeEnabled(bool enabled);
  void OnScreenKeyTouchDown(std::string_view ui_key_name);
  void OnScreenKeyTouchUp(std::string_view ui_key_name, bool lock_gesture_triggered = false);
  bool ExecuteShortcut(std::string_view canonical_key_name);

  // Synthesized System Actions (Show Desktop, Show All Windows, Task Manager, Lock, Ctrl+Alt+Del)
  void TriggerSystemAction(SystemActionKind kind);

  // Gaming Virtual Controls (VKWidget)
  void SetActiveVkPlan(const VkPlanDocument& plan);
  void SetVkGlobalSettings(const VkGlobalSettings& settings);
  UuVkEngine& VkEngine() { return vk_; }
  const UuVkEngine& VkEngine() const { return vk_; }
  MacroSequenceRunner& MacroRunner() { return macro_runner_; }
  UuKeyMapper& KeyMapper() { return key_mapper_; }
  const UuKeyMapper& KeyMapper() const { return key_mapper_; }
  UuViewport& Viewport() { return viewport_; }
  const UuViewport& Viewport() const { return viewport_; }
  ReleaseLedger& Ledger() { return ledger_; }
  const ReleaseLedger& Ledger() const { return ledger_; }

  void OnVkWidgetTouchDown(int32_t widget_id, float x_px, float y_px, int64_t now_ms);
  void OnVkWidgetTouchMove(int32_t widget_id, float x_px, float y_px, float dx_px, float dy_px,
                           float wheel_radius_px);
  void OnVkWidgetTouchUpOrCancel(int32_t widget_id, bool is_cancel, int64_t now_ms);

  // Advances all pending timers (clicks, long-press, macros, continuous scroll);
  // returns earliest wakeup timestamp in ms, or 0 if idle.
  int64_t Tick(int64_t now_ms);

  // Drains queued outbound commands in exact causal order.
  std::vector<OutboundCommand> DrainOutboundCommands();

  // Serializes drained commands to a compact JSON array for low-overhead JNI / ObjC++ batching.
  nlohmann::json DrainOutboundCommandsJson();

 private:
  void PushViewportUpdate();

  EnhancementSwitches switches_{};
  crossdesk::HostPlatform host_platform_ = crossdesk::HostPlatform::Windows;
  bool supports_native_touch_ = false;
  bool supports_text_input_ = true;
  bool windows_service_available_ = false;

  SessionControlMode saved_non_vk_mode_ = SessionControlMode::NormalTouch;

  UuViewport viewport_;
  ReleaseLedger ledger_;
  UuKeyMapper key_mapper_;
  UuGestureArbiter gesture_;
  MacroSequenceRunner macro_runner_;
  UuVkEngine vk_;

  std::vector<OutboundCommand> pending_out_;
};

}  // namespace crossdesk::uu
