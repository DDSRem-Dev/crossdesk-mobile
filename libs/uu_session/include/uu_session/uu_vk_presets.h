#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <string_view>

namespace crossdesk::uu::presets {

struct BuiltinVkPresetMeta {
  const char* plan_id;
  const char* name;
  const char* category;
  const char* search_tags;
  uint16_t widget_count;
  bool has_3d_view;
  uint16_t block_index;
  uint16_t entry_in_block;
};

// Returns lightweight static table of all built-in keyboard+mouse VK presets
// (default_pc, single_joystick, plus all official keyboard+mouse presets).
const BuiltinVkPresetMeta* GetBuiltinVkPresetTable(std::size_t* out_count);

// Returns a lightweight JSON array describing all built-in VK presets for fast listing/search.
std::string GetBuiltinVkPresetCatalogJson();

// Decompresses only the target preset's 16-plan block and returns its normalized JSON document,
// or empty string if plan_id is not found.
std::string GetBuiltinVkPresetJson(std::string_view plan_id);

}  // namespace crossdesk::uu::presets
