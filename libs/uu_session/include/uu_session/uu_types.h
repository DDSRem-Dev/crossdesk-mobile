#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <vector>

#include <remote_action.h>

namespace crossdesk::uu {

enum class SessionControlMode : uint8_t {
  NormalTouch = 0,
  NormalPointer = 1,
  RawMultiTouch = 2,
  KeymappingVk = 3,
  ViewOnly = 4,
};

enum class KeyboardPanelState : uint8_t {
  Gone = 0,
  Ime = 1,
  Shortcut = 2,
  Combined = 3,
};

enum class AutoHideToolbarPolicy : uint8_t {
  WhenVk = 0,
  Always = 1,
  Never = 2,
};

enum class VirtualMouseStyle : uint8_t {
  FreeCursor = 0,   // Free-moving cursor with smooth edge panning when zoomed
  CenteredPan = 1,  // Centered cursor; drag pans the zoomed screen underneath
};

struct EnhancementSwitches {
  bool single_finger_long_press_right_click = false;
  bool floating_resizable_keyboard = false;
  bool persistent_modifier_lock = false;
  bool virtual_mouse_follows_pointer = false;
  bool adaptive_anti_occlusion = true;
  bool invert_wheel = false;
  bool fixed_mouse_pointer = false;
  bool fixed_picture = false;
  VirtualMouseStyle virtual_mouse_style = VirtualMouseStyle::FreeCursor;
};

struct DeviceMetrics {
  float density = 2.5f;
  float scaled_touch_slop_px = 24.0f;
  int container_width_px = 1920;
  int container_height_px = 1080;
  int remote_frame_width = 1920;
  int remote_frame_height = 1080;
  int safe_inset_left = 0;
  int safe_inset_top = 0;
  int safe_inset_right = 0;
  int safe_inset_bottom = 0;
  int keyboard_occluded_top_px = 0;
};

enum class InputSourceKind : uint8_t {
  TouchGesture = 0,
  VirtualMousePanel = 1,
  BuiltInPcKeyboard = 2,
  ShortcutRunner = 3,
  PhysicalKeyboard = 4,
  PhysicalMouse = 5,
  VkSingleOrMouse = 6,
  VkCombination = 7,
  VkWheel8Way = 8,
  VkMacroRunner = 9,
};

enum class TouchEventAction : uint8_t {
  Down = 0,
  Move = 1,
  Up = 2,
  Cancel = 3,
};

struct TouchPointSample {
  int32_t pointer_id = 0;
  float x_px = 0.0f;
  float y_px = 0.0f;
  float pressure = 1.0f;
  bool is_pen = false;
  int tilt_x = 0;
  int tilt_y = 0;
  int pen_flags = 0;
};

struct ViewportSnapshot {
  float scale = 1.0f;
  float translation_x_px = 0.0f;
  float translation_y_px = 0.0f;
  float frame_left_px = 0.0f;
  float frame_top_px = 0.0f;
  float frame_width_px = 1920.0f;
  float frame_height_px = 1080.0f;
  float cursor_norm_u = 0.5f;
  float cursor_norm_v = 0.5f;
  float cursor_screen_x_px = 960.0f;
  float cursor_screen_y_px = 540.0f;
  bool cursor_visible = true;
  bool awaiting_new_frame_geometry = false;
};

struct OutboundCommand {
  enum class Kind : uint8_t {
    SendWireAction = 0,
    SendRelativeMouse = 1,
    ViewportUpdated = 2,
    TriggerHaptic = 3,
    ToggleKeyboardPanel = 4,
    ToggleVkVisibility = 5,
    ToastMessage = 6,
    SetPhysicalPointerLock = 7,
    SetHostCursorCapture = 8,
  };

  Kind kind = Kind::SendWireAction;
  crossdesk::RemoteAction wire_action{};
  int mouse_flag = 0;
  float rel_dx = 0.0f;
  float rel_dy = 0.0f;
  int wheel_delta = 0;
  bool bypass_view_only = false;
  bool bool_flag = false;
  int smart_mouse_lock_state = 0;
  int user_mouse_mode = 0;
  bool emit_lock_toast = false;
  bool emit_unlock_toast = false;
  ViewportSnapshot viewport{};
  std::string message;
};

enum class SystemActionKind : uint8_t {
  ShowDesktop = 0,
  ShowAllWindows = 1,
  TaskManagerOrForceQuit = 2,
  LockWorkstation = 3,
  SecureAttentionCtrlAltDel = 4,
};

}  // namespace crossdesk::uu
