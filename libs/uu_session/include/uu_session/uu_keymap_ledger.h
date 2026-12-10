#pragma once

#include <cstdint>
#include <map>
#include <optional>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

#include <nlohmann/json.hpp>

#include "uu_session/uu_types.h"

namespace crossdesk::uu {

// Wire mouse button identifiers stored inside ReleaseLedger:
// 1 = Left, 2 = Right, 3 = Middle.
enum class LedgerMouseButton : int32_t {
  Left = 1,
  Right = 2,
  Middle = 3,
};

class ReleaseLedger {
 public:
  struct HeldEntry {
    InputSourceKind source = InputSourceKind::TouchGesture;
    int32_t device_id = 0;
    int32_t local_slot = 0;
    bool is_mouse_button = false;
    int32_t wire_code = 0;
    float mouse_u = 0.5f;
    float mouse_v = 0.5f;
    bool mouse_relative = false;
    uint64_t sequence = 0;
  };

  ReleaseLedger() = default;

  std::optional<OutboundCommand> AcquireKey(InputSourceKind source, int32_t device_id,
                                            int32_t local_slot, int32_t windows_vk);
  std::optional<OutboundCommand> ReleaseKeySlot(InputSourceKind source, int32_t device_id,
                                                int32_t local_slot);

  std::optional<OutboundCommand> AcquireMouseButton(InputSourceKind source, int32_t device_id,
                                                    int32_t local_slot, LedgerMouseButton button,
                                                    float norm_u, float norm_v, bool relative);
  std::optional<OutboundCommand> ReleaseMouseSlot(InputSourceKind source, int32_t device_id,
                                                  int32_t local_slot, float norm_u, float norm_v);

  bool IsWireKeyHeld(int32_t windows_vk) const;
  bool IsMouseButtonHeld(LedgerMouseButton button) const;
  bool HasAnyHeld() const { return !entries_.empty(); }
  std::size_t HeldCount() const { return entries_.size(); }

  std::vector<OutboundCommand> FlushSource(InputSourceKind source);
  std::vector<OutboundCommand> FlushDevice(InputSourceKind source, int32_t device_id);
  std::vector<OutboundCommand> FlushAll();

 private:
  struct SlotKey {
    InputSourceKind source;
    int32_t device_id;
    int32_t local_slot;
    bool is_mouse;
    bool operator<(const SlotKey& other) const {
      if (source != other.source) return source < other.source;
      if (device_id != other.device_id) return device_id < other.device_id;
      if (local_slot != other.local_slot) return local_slot < other.local_slot;
      return is_mouse < other.is_mouse;
    }
  };

  int CountWireHolders(bool is_mouse, int32_t wire_code) const;
  static OutboundCommand BuildReleaseCommand(const HeldEntry& entry, float u, float v);

  uint64_t next_seq_ = 1;
  std::map<SlotKey, HeldEntry> entries_;
};

struct ShortcutItem {
  std::string key_name;    // Canonical ordered chord, e.g. "Ctrl+C" or "Win+Space"
  std::string key_alias;   // User-visible name, e.g. "复制" (may be empty on preset items)
  int32_t level = 0;       // Persisted priority: size - index
  std::string extra_json;
};

struct PhysicalKeyboardSettings {
  bool right_ctrl_to_win = true;
  bool right_alt_to_esc = false;
  bool left_alt_caps_to_tab = true;
  bool accessibility_service_active = false;
};

class UuKeyMapper {
 public:
  UuKeyMapper();

  int32_t UiKeyNameToWindowsVk(std::string_view ui_name) const;
  int32_t NativeLabelToWindowsVk(std::string_view label) const;
  int32_t AndroidKeyCodeToWindowsVk(int32_t android_code) const;
  int32_t IosHidUsageToWindowsVk(int32_t hid_usage) const;
  std::string AndroidKeyCodeToUiName(int32_t android_code) const;
  std::string IosHidUsageToUiName(int32_t hid_usage) const;

  // Formats canonical keyName ("Win+Alt+Esc") for display on target platform
  // (e.g. "Cmd+Opt+Esc" on MacOS, "Win+Alt+Esc" on Windows).
  static std::string FormatChordForPlatform(std::string_view canonical_key_name,
                                            crossdesk::HostPlatform platform);

  // Greedy longest-canonical-name shortcut parser (UU Spec §6.2: never bare split('+')).
  // Any unrecognized token invalidates the entire shortcut and returns empty vector.
  std::vector<std::string> ParseCanonicalShortcutTokens(std::string_view key_name) const;
  std::vector<int32_t> ParseShortcutToWindowsVks(std::string_view key_name) const;

  // Parses VK combination_key label: unlike shortcuts, individual unknown tokens are skipped!
  struct ComboTokenTarget {
    bool is_mouse = false;
    int32_t code = 0;  // Windows VK if !is_mouse, else LedgerMouseButton (1/2/3)
  };
  std::vector<ComboTokenTarget> ParseVkCombinationTargets(std::string_view label) const;

  // Built-in PC Keyboard state machine (Legacy Combo Mode + D5 persistent lock)
  void SetComboModeEnabled(bool enabled, ReleaseLedger& ledger,
                           std::vector<OutboundCommand>& out);
  bool ComboModeEnabled() const { return combo_mode_enabled_; }

  bool IsModifierLatched(std::string_view mod_name) const;
  bool IsModifierPersistentLocked(std::string_view mod_name) const;

  void OnScreenKeyTouchDown(std::string_view ui_key_name, ReleaseLedger& ledger,
                            std::vector<OutboundCommand>& out);
  void OnScreenKeyTouchUp(std::string_view ui_key_name, bool lock_gesture_triggered,
                          const EnhancementSwitches& switches, ReleaseLedger& ledger,
                          std::vector<OutboundCommand>& out);

  // Executes a shortcut chord (presses in forward order, releases in strict reverse order;
  // routes Windows Ctrl+Alt+Del to ServiceCommandFlag::send_sas when service_available).
  bool ExecuteShortcut(std::string_view canonical_key_name, crossdesk::HostPlatform platform,
                       bool windows_service_available, ReleaseLedger& ledger,
                       std::vector<OutboundCommand>& out) const;

  // Shortcut list management & persistence (per-platform)
  static std::vector<ShortcutItem> DefaultShortcutsForPlatform(crossdesk::HostPlatform platform);
  static nlohmann::json SerializeShortcuts(const std::vector<ShortcutItem>& items);
  static std::vector<ShortcutItem> DeserializeShortcuts(const nlohmann::json& arr,
                                                        crossdesk::HostPlatform fallback_platform);

  // Applies add/replace rules (max 4 unique keys in draft, non-empty alias, dedupe same keyName,
  // recompute level = size - index).
  bool ValidateDraftShortcut(const std::vector<std::string>& draft_tokens,
                             std::string_view alias) const;
  static std::string JoinDraftTokens(const std::vector<std::string>& draft_tokens);
  static void UpsertShortcutList(std::vector<ShortcutItem>& list,
                                 std::optional<std::size_t> editing_index,
                                 const std::string& key_name, const std::string& key_alias);

  // Physical keyboard dispatch (Android keyCode or iOS HID usage)
  void SetPhysicalSettings(const PhysicalKeyboardSettings& settings) {
    physical_settings_ = settings;
  }
  const PhysicalKeyboardSettings& PhysicalSettings() const { return physical_settings_; }

  void OnPhysicalKeyAndroid(int32_t device_id, int32_t android_key_code, bool is_down,
                            bool is_repeat, crossdesk::HostPlatform host_platform,
                            ReleaseLedger& ledger, std::vector<OutboundCommand>& out);
  void OnPhysicalKeyIosHid(int32_t device_id, int32_t hid_usage, bool is_down,
                           crossdesk::HostPlatform host_platform, ReleaseLedger& ledger,
                           std::vector<OutboundCommand>& out);

 private:
  static bool IsScreenStickyModifier(std::string_view ui_name);
  static int32_t ModifierSlotIndex(std::string_view ui_name);

  std::vector<std::string> sorted_ui_names_desc_;
  std::unordered_map<std::string, int32_t> ui_name_to_vk_;
  std::unordered_map<std::string, int32_t> label_to_vk_;
  std::unordered_map<int32_t, int32_t> android_to_vk_;
  std::unordered_map<int32_t, std::string> android_to_ui_name_;
  std::unordered_map<int32_t, std::string> vk_to_ui_name_;
  std::unordered_map<int32_t, int32_t> ios_hid_to_vk_;

  bool combo_mode_enabled_ = false;
  // 0=Ctrl, 1=Shift, 2=Alt, 3=Win
  bool mod_latched_[4] = {false, false, false, false};
  bool mod_persistent_[4] = {false, false, false, false};

  PhysicalKeyboardSettings physical_settings_{};
  // Tracks physical Left Alt (Android keyCode 57) per deviceId for LeftAlt+Caps->Tab rule
  std::map<int32_t, bool> physical_left_alt_held_;
};

}  // namespace crossdesk::uu
