#pragma once

#include <cstddef>
#include <cstdint>
#include <string_view>

namespace crossdesk::uu::data {

struct UiKeyDictEntry {
  const char* ui_name;
  int32_t android_code;
  const char* native_label;
  int32_t windows_vk;
};

struct PlatformCodeEntry {
  int32_t platform_code;
  const char* native_label;
  int32_t windows_vk;
};

struct LabelVkEntry {
  const char* label;
  int32_t windows_vk;
};

struct DefaultShortcutSeed {
  int32_t order;
  const char* key_name;
  const char* key_alias;
  int32_t level;
};

struct NamedJsonAsset {
  const char* name;
  const char* json;
};

const UiKeyDictEntry* GetUiKeyDictionary(std::size_t* out_count);
const PlatformCodeEntry* GetAndroidKeyTable(std::size_t* out_count);
const PlatformCodeEntry* GetIosHidKeyTable(std::size_t* out_count);
const LabelVkEntry* GetLabelVkTable(std::size_t* out_count);

const DefaultShortcutSeed* GetWindowsDefaultShortcuts(std::size_t* out_count);
const DefaultShortcutSeed* GetMacDefaultShortcuts(std::size_t* out_count);

const char* const* GetLegacyKeyboardLetters(std::size_t* out_count);
const char* const* GetLegacyKeyboardFunctional(std::size_t* out_count);
const char* const* GetLegacyKeyboardPunctuation(std::size_t* out_count);

std::string_view GetDefaultVkPlanJson();
std::string_view GetFloatingKeyboardLayoutJson(std::string_view layout_name);

}  // namespace crossdesk::uu::data
