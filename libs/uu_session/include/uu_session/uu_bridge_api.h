#pragma once

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace crossdesk::uu {

// Thread-safe C++17 bridge context shared identically by Android JNI and iOS Objective-C++.
// Exposes zero third-party headers so Xcode and NDK translation units include it directly.
class UuBridgeContext {
 public:
  UuBridgeContext();
  ~UuBridgeContext();

  std::string UpdateMetrics(float density, float slop, int cw, int ch, int rw, int rh, int in_l,
                            int in_t, int in_r, int in_b, int kb_top);
  void SetEnhancements(bool long_press_right, bool floating_kb, bool persistent_mod,
                       bool mouse_follows, bool anti_occlusion);
  void SetPointerOptions(bool invert_wheel, bool fixed_mouse_pointer, bool fixed_picture);
  void SetVirtualMouseStyle(int style);
  std::string SyncRemoteCursor(float u, float v);
  std::string TriggerButtonClick(int button, float u, float v, bool use_current_cursor,
                                 int64_t now_ms);
  void SetHostCapabilities(const std::string& platform_str, bool rel_mouse, bool precise_wheel,
                           bool native_touch, bool text_input, bool win_service,
                           bool cursor_capture_control = false);

  // Unified Smart Mouse API for external physical mice
  std::string SetUserMouseMode(int mode, int64_t now_ms);
  int GetUserMouseMode();
  int GetSmartMouseLockState();
  std::string SetPhysicalMouseConnected(bool connected, int64_t now_ms);
  void SetGameMouseSpeedPercent(int percent);
  std::string OnRemoteCursorState(bool visible, int render_mode, int hidden_reason,
                                  bool position_valid, bool position_update, float x, float y,
                                  int display_id, int selected_display, int64_t now_ms);
  std::string OnPhysicalMouseLockChanged(bool actually_locked, int64_t now_ms);
  std::string OnToggleMouseLockShortcut(int64_t now_ms);
  std::string SetUiBlockingForMouseLock(bool blocking, int64_t now_ms);
  std::string OnVideoAreaTappedForMouseLock(int64_t now_ms);
  void NotifyPendingDisplayChange();
  std::string OnRemoteVideoSize(int width, int height);
  std::string ResetViewportZoom();

  std::string SetControlMode(int mode, int64_t now_ms);
  int GetControlMode();
  std::string SetKeymappingEnabled(bool enabled, int64_t now_ms);
  bool IsKeymappingEnabled();
  std::string SetViewOnly(bool view_only, int64_t now_ms);
  std::string OnPauseOrBackground(int64_t now_ms);

  // packed_points has 4 floats per point: [pointer_id, x_px, y_px, pressure]
  std::string OnTouchEvent(int action, int changed_id, const float* packed_points, int point_count,
                           int64_t now_ms);
  std::string OnVirtualMouseMove(float dx, float dy);
  std::string OnVirtualMouseButton(int button, bool down);
  std::string OnVirtualMouseScroll(float dy);
  std::string OnVirtualMouseHidden();

  // kind: 0 = move (a=x/dx, b=y/dy, flag=is_relative), 1 = button (a=button 1..3, flag=down),
  //       2 = scroll (a=h_notches, b=v_notches)
  std::string OnPhysicalMouse(int kind, int device_id, float a, float b, bool flag);
  std::string OnPhysicalKeyAndroid(int device_id, int key_code, bool down, bool repeat);
  std::string OnPhysicalKeyIosHid(int device_id, int hid_usage, bool down);
  void SetPhysicalKeySettings(bool rctrl_win, bool ralt_esc, bool alt_caps_tab);
  std::string OnDeviceDisconnected(int device_id);

  std::string SetKeyboardOcclusion(int top_px);
  std::string SetComboMode(bool enabled);
  std::string GetKeyboardModifierStateJson();
  std::string OnScreenKey(const std::string& key_name, bool down, bool lock_gesture);
  std::string ExecuteShortcut(const std::string& canonical_chord);
  std::string TriggerSystemAction(int kind);

  std::string LoadVkPlan(const std::string& plan_json);
  std::string GetActiveVkPlanJson();
  void SetVkGlobalSettings(int opacity, float scale, int cam_sens, bool pinch, bool vibrate);
  std::string OnVkTouch(int action, int widget_id, float x, float y, float dx, float dy,
                        float wheel_radius, int64_t now_ms);
  std::string GetVkRuntimeStatusJson(int64_t now_ms);
  void SetAllVkWidgetsVisible(bool visible);
  void CollapseAllVkFolders();

  std::string Tick(int64_t now_ms, int64_t* out_next_wake_ms);

  std::string AndroidKeyCodeToUiName(int android_code);
  std::string IosHidUsageToUiName(int hid_usage);

  std::string MacroDraftCommand(const std::string& cmd_json);
  std::string FolderDraftCommand(const std::string& cmd_json);

  // Static catalog & Report 26 float32 folder geometry helpers
  static std::string GetStaticCatalogJson(const std::string& platform_str);
  static std::string GetBuiltinVkPlanCatalogJson();
  static std::string GetBuiltinVkPlanJson(const std::string& plan_id);
  static std::string FormatChord(const std::string& canonical_chord,
                                 const std::string& platform_str);
  static std::string ComputeWheelGeometryJson(int rate, float view_scale, float density,
                                              int slot_count_n);
  static std::string ComputeTableGeometryJson(int rate, float view_scale, float density,
                                              int slot_count_n, int non_empty_k);
  static uint8_t Compute8WayDirectionMask(float dx, float dy, float outer_radius_px,
                                          float deadzone_ratio);

 private:
  struct Impl;
  std::unique_ptr<Impl> impl_;
};

}  // namespace crossdesk::uu
