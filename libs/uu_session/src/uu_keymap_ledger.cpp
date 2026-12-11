#include "uu_session/uu_keymap_ledger.h"

#include <algorithm>
#include <set>

#include "uu_session/uu_embedded_data.h"

namespace crossdesk::uu {

namespace {

crossdesk::MouseFlag MouseButtonFlag(LedgerMouseButton btn, bool down) {
  switch (btn) {
    case LedgerMouseButton::Left:
      return down ? crossdesk::MouseFlag::left_down : crossdesk::MouseFlag::left_up;
    case LedgerMouseButton::Right:
      return down ? crossdesk::MouseFlag::right_down : crossdesk::MouseFlag::right_up;
    case LedgerMouseButton::Middle:
      return down ? crossdesk::MouseFlag::middle_down : crossdesk::MouseFlag::middle_up;
  }
  return down ? crossdesk::MouseFlag::left_down : crossdesk::MouseFlag::left_up;
}

OutboundCommand MakeKeyWireCommand(int32_t vk, bool down, bool bypass_view_only = false) {
  OutboundCommand cmd;
  cmd.kind = OutboundCommand::Kind::SendWireAction;
  cmd.bypass_view_only = bypass_view_only;
  cmd.wire_action.type = crossdesk::ControlType::keyboard;
  cmd.wire_action.k.key_value = static_cast<std::size_t>(vk);
  cmd.wire_action.k.scan_code = 0;
  cmd.wire_action.k.extended = false;
  cmd.wire_action.k.flag = down ? crossdesk::KeyFlag::key_down : crossdesk::KeyFlag::key_up;
  return cmd;
}

OutboundCommand MakeMouseWireCommand(LedgerMouseButton btn, bool down, float u, float v,
                                     bool relative, bool bypass_view_only = false) {
  OutboundCommand cmd;
  const auto flag = MouseButtonFlag(btn, down);
  cmd.bypass_view_only = bypass_view_only;
  if (relative) {
    cmd.kind = OutboundCommand::Kind::SendRelativeMouse;
    cmd.mouse_flag = static_cast<int>(flag);
  } else {
    cmd.kind = OutboundCommand::Kind::SendWireAction;
    cmd.wire_action.type = crossdesk::ControlType::mouse;
    cmd.wire_action.m = {std::clamp(u, 0.0f, 1.0f), std::clamp(v, 0.0f, 1.0f), 0, flag,
                         false, 0.0f, 0.0f, 0};
  }
  return cmd;
}

}  // namespace

// ============================================================================
// ReleaseLedger
// ============================================================================

int ReleaseLedger::CountWireHolders(bool is_mouse, int32_t wire_code) const {
  int count = 0;
  for (const auto& [k, entry] : entries_) {
    (void)k;
    if (entry.is_mouse_button == is_mouse && entry.wire_code == wire_code) {
      ++count;
    }
  }
  return count;
}

OutboundCommand ReleaseLedger::BuildReleaseCommand(const HeldEntry& entry, float u, float v) {
  if (entry.is_mouse_button) {
    return MakeMouseWireCommand(static_cast<LedgerMouseButton>(entry.wire_code), false, u, v,
                                entry.mouse_relative, true);
  }
  return MakeKeyWireCommand(entry.wire_code, false, true);
}

std::optional<OutboundCommand> ReleaseLedger::AcquireKey(InputSourceKind source, int32_t device_id,
                                                         int32_t local_slot, int32_t windows_vk) {
  if (windows_vk <= 0) return std::nullopt;
  const SlotKey sk{source, device_id, local_slot, false};
  auto existing = entries_.find(sk);
  if (existing != entries_.end()) {
    if (existing->second.wire_code == windows_vk) {
      return std::nullopt;  // Deduplicate repeated down on same slot
    }
    entries_.erase(existing);
  }
  const bool already_held_elsewhere = CountWireHolders(false, windows_vk) > 0;
  HeldEntry entry;
  entry.source = source;
  entry.device_id = device_id;
  entry.local_slot = local_slot;
  entry.is_mouse_button = false;
  entry.wire_code = windows_vk;
  entry.sequence = next_seq_++;
  entries_[sk] = entry;
  if (already_held_elsewhere) {
    return std::nullopt;
  }
  return MakeKeyWireCommand(windows_vk, true, false);
}

std::optional<OutboundCommand> ReleaseLedger::ReleaseKeySlot(InputSourceKind source,
                                                             int32_t device_id,
                                                             int32_t local_slot) {
  const SlotKey sk{source, device_id, local_slot, false};
  auto it = entries_.find(sk);
  if (it == entries_.end()) return std::nullopt;
  const HeldEntry removed = it->second;
  entries_.erase(it);
  if (CountWireHolders(false, removed.wire_code) > 0) {
    return std::nullopt;
  }
  return BuildReleaseCommand(removed, 0.5f, 0.5f);
}

std::optional<OutboundCommand> ReleaseLedger::AcquireMouseButton(
    InputSourceKind source, int32_t device_id, int32_t local_slot, LedgerMouseButton button,
    float norm_u, float norm_v, bool relative) {
  const int32_t code = static_cast<int32_t>(button);
  const SlotKey sk{source, device_id, local_slot, true};
  if (entries_.find(sk) != entries_.end()) {
    return std::nullopt;
  }
  const bool already_held = CountWireHolders(true, code) > 0;
  HeldEntry entry;
  entry.source = source;
  entry.device_id = device_id;
  entry.local_slot = local_slot;
  entry.is_mouse_button = true;
  entry.wire_code = code;
  entry.mouse_u = std::clamp(norm_u, 0.0f, 1.0f);
  entry.mouse_v = std::clamp(norm_v, 0.0f, 1.0f);
  entry.mouse_relative = relative;
  entry.sequence = next_seq_++;
  entries_[sk] = entry;
  if (already_held) {
    return std::nullopt;
  }
  return MakeMouseWireCommand(button, true, entry.mouse_u, entry.mouse_v, relative, false);
}

std::optional<OutboundCommand> ReleaseLedger::ReleaseMouseSlot(InputSourceKind source,
                                                               int32_t device_id,
                                                               int32_t local_slot, float norm_u,
                                                               float norm_v) {
  const SlotKey sk{source, device_id, local_slot, true};
  auto it = entries_.find(sk);
  if (it == entries_.end()) return std::nullopt;
  const HeldEntry removed = it->second;
  entries_.erase(it);
  if (CountWireHolders(true, removed.wire_code) > 0) {
    return std::nullopt;
  }
  return BuildReleaseCommand(removed, norm_u, norm_v);
}

bool ReleaseLedger::IsWireKeyHeld(int32_t windows_vk) const {
  return CountWireHolders(false, windows_vk) > 0;
}

bool ReleaseLedger::IsMouseButtonHeld(LedgerMouseButton button) const {
  return CountWireHolders(true, static_cast<int32_t>(button)) > 0;
}

std::vector<OutboundCommand> ReleaseLedger::FlushSource(InputSourceKind source) {
  std::vector<std::pair<SlotKey, HeldEntry>> matching;
  for (const auto& kv : entries_) {
    if (kv.second.source == source) matching.push_back(kv);
  }
  std::sort(matching.begin(), matching.end(),
            [](const auto& a, const auto& b) { return a.second.sequence > b.second.sequence; });
  std::vector<OutboundCommand> out;
  for (const auto& [sk, entry] : matching) {
    entries_.erase(sk);
    if (CountWireHolders(entry.is_mouse_button, entry.wire_code) == 0) {
      out.push_back(BuildReleaseCommand(entry, entry.mouse_u, entry.mouse_v));
    }
  }
  return out;
}

std::vector<OutboundCommand> ReleaseLedger::FlushDevice(InputSourceKind source, int32_t device_id) {
  std::vector<std::pair<SlotKey, HeldEntry>> matching;
  for (const auto& kv : entries_) {
    if (kv.second.source == source && kv.second.device_id == device_id) matching.push_back(kv);
  }
  std::sort(matching.begin(), matching.end(),
            [](const auto& a, const auto& b) { return a.second.sequence > b.second.sequence; });
  std::vector<OutboundCommand> out;
  for (const auto& [sk, entry] : matching) {
    entries_.erase(sk);
    if (CountWireHolders(entry.is_mouse_button, entry.wire_code) == 0) {
      out.push_back(BuildReleaseCommand(entry, entry.mouse_u, entry.mouse_v));
    }
  }
  return out;
}

std::vector<OutboundCommand> ReleaseLedger::FlushAll() {
  std::vector<HeldEntry> all;
  all.reserve(entries_.size());
  for (const auto& kv : entries_) all.push_back(kv.second);
  entries_.clear();
  std::sort(all.begin(), all.end(),
            [](const HeldEntry& a, const HeldEntry& b) { return a.sequence > b.sequence; });
  std::set<std::pair<bool, int32_t>> emitted;
  std::vector<OutboundCommand> out;
  for (const auto& entry : all) {
    if (emitted.insert({entry.is_mouse_button, entry.wire_code}).second) {
      out.push_back(BuildReleaseCommand(entry, entry.mouse_u, entry.mouse_v));
    }
  }
  return out;
}

// ============================================================================
// UuKeyMapper
// ============================================================================

UuKeyMapper::UuKeyMapper() {
  std::size_t count = 0;
  const auto* ui_dict = data::GetUiKeyDictionary(&count);
  for (std::size_t i = 0; i < count; ++i) {
    std::string name(ui_dict[i].ui_name);
    ui_name_to_vk_[name] = ui_dict[i].windows_vk;
    android_to_ui_name_[ui_dict[i].android_code] = name;
    if (ui_dict[i].windows_vk > 0 &&
        vk_to_ui_name_.find(ui_dict[i].windows_vk) == vk_to_ui_name_.end()) {
      vk_to_ui_name_[ui_dict[i].windows_vk] = name;
    }
    sorted_ui_names_desc_.push_back(name);
  }
  // Additional legacy/display aliases recognized by screen keyboard & VK labels
  const std::pair<const char*, int32_t> aliases[] = {
      {"Back", 0x08},     {"Backspace", 0x08}, {"⌫", 0x08},          {"Del", 0x2E},
      {"Delete", 0x2E},   {"Caps Lock", 0x14}, {"Caps", 0x14},       {"PrtScr", 0x2C},
      {"PrtSc", 0x2C},    {"ScrLK", 0x91},     {"Scrl", 0x91},       {"Pause", 0x13},
      {"Ins", 0x2D},      {"Insert", 0x2D},    {"PgUp", 0x21},       {"PgUP", 0x21},
      {"PageUp", 0x21},   {"PgDn", 0x22},      {"PageDown", 0x22},   {"Control", 0x11},
      {"Option", 0x12},   {"Command", 0x5B},   {"⌘", 0x5B},          {"⏎", 0x0D},
      {"~  `", 0xC0},     {"\" '", 0xDE},      {"`", 0xC0},          {"~", 0xC0},
      {"=", 0xBB},        {"[", 0xDB},         {"]", 0xDD},          {"\\", 0xDC},
      {";", 0xBA},        {"'", 0xDE},         {",", 0xBC},
      {"Num/", 0x6F},     {"Num*", 0x6A},      {"Num-", 0x6D},       {"Num+", 0x6B},
      {"Num.", 0x6E},     {"NumEnter", 0x0D},
  };
  for (const auto& [alias, vk] : aliases) {
    if (ui_name_to_vk_.find(alias) == ui_name_to_vk_.end()) {
      ui_name_to_vk_[alias] = vk;
      sorted_ui_names_desc_.emplace_back(alias);
    }
  }
  // Ensure main-keyboard punctuation '-', '.', '/' emit OEM VKs (so Shift produces '_', '>', '?'),
  // while keeping dedicated numpad Android keycodes mapped to their distinct Num* UI names.
  ui_name_to_vk_["-"] = 0xBD;
  ui_name_to_vk_["."] = 0xBE;
  ui_name_to_vk_["/"] = 0xBF;
  android_to_ui_name_[154] = "Num/";
  android_to_ui_name_[155] = "Num*";
  android_to_ui_name_[156] = "Num-";
  android_to_ui_name_[157] = "Num+";
  android_to_ui_name_[158] = "Num.";
  android_to_ui_name_[160] = "NumEnter";

  std::sort(sorted_ui_names_desc_.begin(), sorted_ui_names_desc_.end(),
            [](const std::string& a, const std::string& b) {
              if (a.size() != b.size()) return a.size() > b.size();
              return a < b;
            });

  const auto* lbl_tbl = data::GetLabelVkTable(&count);
  for (std::size_t i = 0; i < count; ++i) {
    label_to_vk_[lbl_tbl[i].label] = lbl_tbl[i].windows_vk;
  }
  label_to_vk_["DELETE"] = 0x2E;

  const auto* adr_tbl = data::GetAndroidKeyTable(&count);
  for (std::size_t i = 0; i < count; ++i) {
    android_to_vk_[adr_tbl[i].platform_code] = adr_tbl[i].windows_vk;
  }

  const auto* ios_tbl = data::GetIosHidKeyTable(&count);
  for (std::size_t i = 0; i < count; ++i) {
    ios_hid_to_vk_[ios_tbl[i].platform_code] = ios_tbl[i].windows_vk;
  }
}

int32_t UuKeyMapper::UiKeyNameToWindowsVk(std::string_view ui_name) const {
  auto it = ui_name_to_vk_.find(std::string(ui_name));
  if (it != ui_name_to_vk_.end()) return it->second;
  return NativeLabelToWindowsVk(ui_name);
}

int32_t UuKeyMapper::NativeLabelToWindowsVk(std::string_view label) const {
  auto it = label_to_vk_.find(std::string(label));
  return it != label_to_vk_.end() ? it->second : 0;
}

int32_t UuKeyMapper::AndroidKeyCodeToWindowsVk(int32_t android_code) const {
  auto it = android_to_vk_.find(android_code);
  return it != android_to_vk_.end() ? it->second : 0;
}

int32_t UuKeyMapper::IosHidUsageToWindowsVk(int32_t hid_usage) const {
  auto it = ios_hid_to_vk_.find(hid_usage);
  return it != ios_hid_to_vk_.end() ? it->second : 0;
}

std::string UuKeyMapper::AndroidKeyCodeToUiName(int32_t android_code) const {
  auto it = android_to_ui_name_.find(android_code);
  return it != android_to_ui_name_.end() ? it->second : "";
}

std::string UuKeyMapper::IosHidUsageToUiName(int32_t hid_usage) const {
  const int32_t vk = IosHidUsageToWindowsVk(hid_usage);
  if (vk <= 0) return "";
  auto it = vk_to_ui_name_.find(vk);
  return it != vk_to_ui_name_.end() ? it->second : "";
}

std::vector<std::string> UuKeyMapper::ParseCanonicalShortcutTokens(
    std::string_view key_name) const {
  std::vector<std::string> tokens;
  if (key_name.empty()) return tokens;

  std::size_t pos = 0;
  while (pos < key_name.size()) {
    std::string matched;
    for (const auto& candidate : sorted_ui_names_desc_) {
      if (key_name.substr(pos, candidate.size()) == candidate) {
        const std::size_t next = pos + candidate.size();
        if (next == key_name.size() || key_name[next] == '+') {
          matched = candidate;
          break;
        }
      }
    }
    if (matched.empty() || UiKeyNameToWindowsVk(matched) <= 0) {
      return {};  // UU Spec §6.2 & §6.3: any invalid token invalidates entire shortcut
    }
    tokens.push_back(matched);
    pos += matched.size();
    if (pos < key_name.size()) {
      if (key_name[pos] != '+' || pos + 1 >= key_name.size()) {
        return {};
      }
      ++pos;
    }
  }
  return tokens;
}

std::vector<int32_t> UuKeyMapper::ParseShortcutToWindowsVks(std::string_view key_name) const {
  const auto tokens = ParseCanonicalShortcutTokens(key_name);
  std::vector<int32_t> vks;
  vks.reserve(tokens.size());
  for (const auto& tok : tokens) {
    const int32_t vk = UiKeyNameToWindowsVk(tok);
    if (vk <= 0) return {};
    vks.push_back(vk);
  }
  return vks;
}

std::string UuKeyMapper::FormatChordForPlatform(std::string_view canonical_key_name,
                                                crossdesk::HostPlatform platform) {
  if (platform != crossdesk::HostPlatform::MacOS &&
      platform != crossdesk::HostPlatform::Linux) {
    return std::string(canonical_key_name);
  }
  // Replace standalone "Win" and "Alt" tokens while respecting "+ =" keys
  std::string result;
  std::size_t i = 0;
  while (i < canonical_key_name.size()) {
    const bool at_token_start = (i == 0 || canonical_key_name[i - 1] == '+');
    if (at_token_start && canonical_key_name.substr(i, 3) == "Win" &&
        (i + 3 == canonical_key_name.size() || canonical_key_name[i + 3] == '+')) {
      result += (platform == crossdesk::HostPlatform::MacOS) ? "Cmd" : "Super";
      i += 3;
      continue;
    }
    if (at_token_start && platform == crossdesk::HostPlatform::MacOS &&
        canonical_key_name.substr(i, 3) == "Alt" &&
        (i + 3 == canonical_key_name.size() || canonical_key_name[i + 3] == '+')) {
      result += "Opt";
      i += 3;
      continue;
    }
    result.push_back(canonical_key_name[i]);
    ++i;
  }
  return result;
}

std::vector<UuKeyMapper::ComboTokenTarget> UuKeyMapper::ParseVkCombinationTargets(
    std::string_view label) const {
  std::vector<ComboTokenTarget> out;
  std::size_t start = 0;
  while (start <= label.size()) {
    const std::size_t plus = label.find('+', start);
    const std::string_view part =
        (plus == std::string_view::npos) ? label.substr(start) : label.substr(start, plus - start);
    if (!part.empty()) {
      if (part == "MOUSE_PRIMARY") {
        out.push_back({true, static_cast<int32_t>(LedgerMouseButton::Left)});
      } else if (part == "MOUSE_SECONDARY") {
        out.push_back({true, static_cast<int32_t>(LedgerMouseButton::Right)});
      } else if (part == "MOUSE_TERTIARY") {
        out.push_back({true, static_cast<int32_t>(LedgerMouseButton::Middle)});
      } else {
        const int32_t vk = UiKeyNameToWindowsVk(part);
        if (vk > 0) {
          out.push_back({false, vk});
        }
        // UU Spec §6.3: single unknown label in virtual combination_key is skipped!
      }
    }
    if (plus == std::string_view::npos) break;
    start = plus + 1;
  }
  return out;
}

bool UuKeyMapper::IsScreenStickyModifier(std::string_view ui_name) {
  return ModifierSlotIndex(ui_name) >= 0;
}

int32_t UuKeyMapper::ModifierSlotIndex(std::string_view ui_name) {
  if (ui_name == "Ctrl" || ui_name == "Control" || ui_name == "CTRL_LEFT") return 0;
  if (ui_name == "Shift" || ui_name == "SHIFT_LEFT") return 1;
  if (ui_name == "Alt" || ui_name == "Opt" || ui_name == "Option" || ui_name == "ALT_LEFT")
    return 2;
  if (ui_name == "Win" || ui_name == "Cmd" || ui_name == "Command" || ui_name == "⌘" ||
      ui_name == "Super" || ui_name == "WINDOW")
    return 3;
  return -1;
}

void UuKeyMapper::SetComboModeEnabled(bool enabled, ReleaseLedger& ledger,
                                      std::vector<OutboundCommand>& out) {
  if (combo_mode_enabled_ == enabled) return;
  combo_mode_enabled_ = enabled;
  if (!enabled) {
    // UU Spec §5.2: Turning off Combo Mode immediately releases all remaining latched modifiers
    constexpr int32_t kModSlots[4] = {1000, 1001, 1002, 1003};
    for (int i = 3; i >= 0; --i) {
      mod_latched_[i] = false;
      mod_persistent_[i] = false;
      if (auto rel = ledger.ReleaseKeySlot(InputSourceKind::BuiltInPcKeyboard, 0, kModSlots[i])) {
        out.push_back(std::move(*rel));
      }
    }
  }
}

bool UuKeyMapper::IsModifierLatched(std::string_view mod_name) const {
  const int idx = ModifierSlotIndex(mod_name);
  return idx >= 0 && mod_latched_[idx];
}

bool UuKeyMapper::IsModifierPersistentLocked(std::string_view mod_name) const {
  const int idx = ModifierSlotIndex(mod_name);
  return idx >= 0 && mod_persistent_[idx];
}

void UuKeyMapper::OnScreenKeyTouchDown(std::string_view ui_key_name, ReleaseLedger& ledger,
                                       std::vector<OutboundCommand>& out) {
  if (combo_mode_enabled_ && IsScreenStickyModifier(ui_key_name)) {
    // UU Spec §5.2: In Combo Mode, modifiers toggle sticky state on TouchUp, not TouchDown!
    return;
  }
  const int32_t vk = UiKeyNameToWindowsVk(ui_key_name);
  if (vk <= 0) return;
  const int32_t slot = IsScreenStickyModifier(ui_key_name)
                           ? (1000 + ModifierSlotIndex(ui_key_name))
                           : vk;
  if (auto cmd = ledger.AcquireKey(InputSourceKind::BuiltInPcKeyboard, 0, slot, vk)) {
    out.push_back(std::move(*cmd));
  }
  OutboundCommand hap;
  hap.kind = OutboundCommand::Kind::TriggerHaptic;
  out.push_back(std::move(hap));
}

void UuKeyMapper::OnScreenKeyTouchUp(std::string_view ui_key_name, bool lock_gesture_triggered,
                                     const EnhancementSwitches& switches, ReleaseLedger& ledger,
                                     std::vector<OutboundCommand>& out) {
  constexpr int32_t kModVks[4] = {0x11, 0x10, 0x12, 0x5B};
  constexpr int32_t kModSlots[4] = {1000, 1001, 1002, 1003};

  if (combo_mode_enabled_ && IsScreenStickyModifier(ui_key_name)) {
    const int idx = ModifierSlotIndex(ui_key_name);
    if (idx < 0) return;
    if (switches.persistent_modifier_lock && lock_gesture_triggered) {
      mod_latched_[idx] = true;
      mod_persistent_[idx] = true;
      if (auto cmd =
              ledger.AcquireKey(InputSourceKind::BuiltInPcKeyboard, 0, kModSlots[idx], kModVks[idx])) {
        out.push_back(std::move(*cmd));
      }
    } else if (!mod_latched_[idx]) {
      mod_latched_[idx] = true;
      mod_persistent_[idx] = false;
      if (auto cmd =
              ledger.AcquireKey(InputSourceKind::BuiltInPcKeyboard, 0, kModSlots[idx], kModVks[idx])) {
        out.push_back(std::move(*cmd));
      }
    } else {
      mod_latched_[idx] = false;
      mod_persistent_[idx] = false;
      if (auto rel = ledger.ReleaseKeySlot(InputSourceKind::BuiltInPcKeyboard, 0, kModSlots[idx])) {
        out.push_back(std::move(*rel));
      }
    }
    OutboundCommand hap;
    hap.kind = OutboundCommand::Kind::TriggerHaptic;
    out.push_back(std::move(hap));
    return;
  }

  const int32_t vk = UiKeyNameToWindowsVk(ui_key_name);
  if (vk <= 0) return;
  const int32_t slot = IsScreenStickyModifier(ui_key_name)
                           ? (1000 + ModifierSlotIndex(ui_key_name))
                           : vk;
  if (auto rel = ledger.ReleaseKeySlot(InputSourceKind::BuiltInPcKeyboard, 0, slot)) {
    out.push_back(std::move(*rel));
  }

  // UU Spec §5.2 & §14.4: After normal key release in Combo Mode, release all non-persistent
  // latched modifiers in reverse order while keeping combo_mode_enabled_ == true!
  if (combo_mode_enabled_ && !IsScreenStickyModifier(ui_key_name)) {
    for (int i = 3; i >= 0; --i) {
      if (mod_latched_[i] && !(switches.persistent_modifier_lock && mod_persistent_[i])) {
        mod_latched_[i] = false;
        if (auto rel =
                ledger.ReleaseKeySlot(InputSourceKind::BuiltInPcKeyboard, 0, kModSlots[i])) {
          out.push_back(std::move(*rel));
        }
      }
    }
  }
}

bool UuKeyMapper::ExecuteShortcut(std::string_view canonical_key_name,
                                  crossdesk::HostPlatform platform,
                                  bool windows_service_available, ReleaseLedger& ledger,
                                  std::vector<OutboundCommand>& out) const {
  const auto vks = ParseShortcutToWindowsVks(canonical_key_name);
  if (vks.empty()) return false;

  // Special case: Windows Ctrl+Alt+Del via privileged service SAS command
  if (platform == crossdesk::HostPlatform::Windows && windows_service_available &&
      vks.size() == 3 &&
      std::find(vks.begin(), vks.end(), 0x11) != vks.end() &&
      std::find(vks.begin(), vks.end(), 0x12) != vks.end() &&
      std::find(vks.begin(), vks.end(), 0x2E) != vks.end()) {
    OutboundCommand sas;
    sas.kind = OutboundCommand::Kind::SendWireAction;
    sas.wire_action.type = crossdesk::ControlType::service_command;
    sas.wire_action.c.flag = crossdesk::ServiceCommandFlag::send_sas;
    out.push_back(std::move(sas));
    return true;
  }

  // Forward press, strict reverse release
  for (std::size_t i = 0; i < vks.size(); ++i) {
    if (auto cmd = ledger.AcquireKey(InputSourceKind::ShortcutRunner, 0,
                                     static_cast<int32_t>(i), vks[i])) {
      out.push_back(std::move(*cmd));
    }
  }
  for (std::size_t i = vks.size(); i > 0; --i) {
    if (auto rel = ledger.ReleaseKeySlot(InputSourceKind::ShortcutRunner, 0,
                                         static_cast<int32_t>(i - 1))) {
      out.push_back(std::move(*rel));
    }
  }
  return true;
}

std::vector<ShortcutItem> UuKeyMapper::DefaultShortcutsForPlatform(
    crossdesk::HostPlatform platform) {
  std::size_t count = 0;
  const auto* seeds = (platform == crossdesk::HostPlatform::MacOS)
                          ? data::GetMacDefaultShortcuts(&count)
                          : data::GetWindowsDefaultShortcuts(&count);
  std::vector<ShortcutItem> items;
  items.reserve(count);
  for (std::size_t i = 0; i < count; ++i) {
    items.push_back({seeds[i].key_name, seeds[i].key_alias, seeds[i].level, ""});
  }
  return items;
}

nlohmann::json UuKeyMapper::SerializeShortcuts(const std::vector<ShortcutItem>& items) {
  nlohmann::json arr = nlohmann::json::array();
  const int32_t total = static_cast<int32_t>(items.size());
  for (int32_t i = 0; i < total; ++i) {
    arr.push_back({
        {"keyName", items[i].key_name},
        {"keyAlias", items[i].key_alias},
        {"level", total - i},
        {"extraJson", items[i].extra_json},
    });
  }
  return arr;
}

std::vector<ShortcutItem> UuKeyMapper::DeserializeShortcuts(
    const nlohmann::json& arr, crossdesk::HostPlatform fallback_platform) {
  if (!arr.is_array() || arr.empty()) {
    return DefaultShortcutsForPlatform(fallback_platform);
  }
  std::vector<ShortcutItem> items;
  for (const auto& obj : arr) {
    if (!obj.is_object()) continue;
    const std::string kn = obj.value("keyName", "");
    if (kn.empty()) continue;
    items.push_back({kn, obj.value("keyAlias", ""), obj.value("level", 0),
                     obj.value("extraJson", "")});
  }
  return items.empty() ? DefaultShortcutsForPlatform(fallback_platform) : items;
}

bool UuKeyMapper::ValidateDraftShortcut(const std::vector<std::string>& draft_tokens,
                                        std::string_view alias) const {
  if (draft_tokens.empty() || draft_tokens.size() > 4) return false;
  bool non_ws = false;
  for (char c : alias) {
    if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
      non_ws = true;
      break;
    }
  }
  if (!non_ws) return false;
  std::set<std::string> seen;
  for (const auto& t : draft_tokens) {
    if (UiKeyNameToWindowsVk(t) <= 0 || !seen.insert(t).second) return false;
  }
  return true;
}

std::string UuKeyMapper::JoinDraftTokens(const std::vector<std::string>& draft_tokens) {
  std::string out;
  for (std::size_t i = 0; i < draft_tokens.size(); ++i) {
    if (i > 0) out.push_back('+');
    out += draft_tokens[i];
  }
  return out;
}

void UuKeyMapper::UpsertShortcutList(std::vector<ShortcutItem>& list,
                                     std::optional<std::size_t> editing_index,
                                     const std::string& key_name, const std::string& key_alias) {
  if (editing_index.has_value() && *editing_index < list.size()) {
    const std::size_t target = *editing_index;
    list[target].key_name = key_name;
    list[target].key_alias = key_alias;
    // Remove other items with identical ordered keyName while preserving target's slot
    for (std::size_t i = list.size(); i > 0; --i) {
      const std::size_t idx = i - 1;
      if (idx != target && list[idx].key_name == key_name) {
        list.erase(list.begin() + static_cast<std::ptrdiff_t>(idx));
      }
    }
  } else {
    // UU Spec §6.2: Adding duplicate keyName places new item at front and removes old duplicate
    list.erase(std::remove_if(list.begin(), list.end(),
                              [&](const ShortcutItem& item) { return item.key_name == key_name; }),
               list.end());
    list.insert(list.begin(), ShortcutItem{key_name, key_alias, 0, ""});
  }
  const int32_t total = static_cast<int32_t>(list.size());
  for (int32_t i = 0; i < total; ++i) {
    list[i].level = total - i;
  }
}

void UuKeyMapper::OnPhysicalKeyAndroid(int32_t device_id, int32_t android_key_code, bool is_down,
                                       bool is_repeat, crossdesk::HostPlatform host_platform,
                                       ReleaseLedger& ledger, std::vector<OutboundCommand>& out) {
  // Android KeyEvent constants: BACK=4, ALT_LEFT=57, ALT_RIGHT=58, TAB=61, ESCAPE=111,
  // CTRL_RIGHT=114, CAPS_LOCK=115, META_LEFT=117
  if (!is_down) {
    if (android_key_code == 57) {
      physical_left_alt_held_[device_id] = false;
    }
    // ReleaseLedger guarantees releasing the exact mapped VK stored at keyDown!
    if (auto rel = ledger.ReleaseKeySlot(InputSourceKind::PhysicalKeyboard, device_id,
                                         android_key_code)) {
      out.push_back(std::move(*rel));
    }
    return;
  }

  if (is_repeat) {
    return;  // Deduplicate repeat ACTION_DOWN per UU Spec §6.3
  }

  if (android_key_code == 57) {
    physical_left_alt_held_[device_id] = true;
  }

  int32_t effective_adr = android_key_code;
  if (effective_adr == 4) {
    effective_adr = 111;  // Physical Back -> Escape
  } else if (!physical_settings_.accessibility_service_active) {
    if (physical_settings_.right_ctrl_to_win && effective_adr == 114) {
      effective_adr = 117;  // Right Ctrl -> Win
    } else if (physical_settings_.right_alt_to_esc && effective_adr == 58) {
      effective_adr = 111;  // Right Alt -> Esc
    } else if (physical_settings_.left_alt_caps_to_tab && effective_adr == 115 &&
               physical_left_alt_held_[device_id] &&
               host_platform != crossdesk::HostPlatform::MacOS) {
      effective_adr = 61;  // Left Alt + Caps -> Tab on Win/Linux
    }
  }

  const int32_t vk = AndroidKeyCodeToWindowsVk(effective_adr);
  if (vk <= 0) return;
  if (auto cmd =
          ledger.AcquireKey(InputSourceKind::PhysicalKeyboard, device_id, android_key_code, vk)) {
    out.push_back(std::move(*cmd));
  }
}

void UuKeyMapper::OnPhysicalKeyIosHid(int32_t device_id, int32_t hid_usage, bool is_down,
                                      crossdesk::HostPlatform host_platform, ReleaseLedger& ledger,
                                      std::vector<OutboundCommand>& out) {
  if (!is_down) {
    if (hid_usage == 226) {
      physical_left_alt_held_[device_id] = false;
    }
    if (auto rel =
            ledger.ReleaseKeySlot(InputSourceKind::PhysicalKeyboard, device_id, hid_usage)) {
      out.push_back(std::move(*rel));
    }
    return;
  }
  if (hid_usage == 226) {
    physical_left_alt_held_[device_id] = true;
  }
  int32_t effective_hid = hid_usage;
  // USB HID Right Control = 228 -> Left GUI/Win = 227; Right Alt = 230 -> Esc = 41;
  // Left Alt (226) + Caps Lock (57) -> Tab (43) on Windows/Linux
  if (physical_settings_.right_ctrl_to_win && effective_hid == 228) {
    effective_hid = 227;
  } else if (physical_settings_.right_alt_to_esc && effective_hid == 230) {
    effective_hid = 41;
  } else if (physical_settings_.left_alt_caps_to_tab && effective_hid == 57 &&
             physical_left_alt_held_[device_id] &&
             host_platform != crossdesk::HostPlatform::MacOS) {
    effective_hid = 43;
  }
  const int32_t vk = IosHidUsageToWindowsVk(effective_hid);
  if (vk <= 0) return;
  if (auto cmd = ledger.AcquireKey(InputSourceKind::PhysicalKeyboard, device_id, hid_usage, vk)) {
    out.push_back(std::move(*cmd));
  }
}

}  // namespace crossdesk::uu
