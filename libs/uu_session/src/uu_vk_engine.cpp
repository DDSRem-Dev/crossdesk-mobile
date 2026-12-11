#include "uu_session/uu_vk_engine.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <unordered_map>

#include "uu_session/uu_embedded_data.h"

namespace crossdesk::uu {

namespace {
constexpr int64_t kOneWayScrollIntervalMs = 160;
constexpr float kRadToDeg = 180.0f / 3.14159265358979323846f;

bool JsonBool(const nlohmann::json& obj, const char* key, bool fallback) {
  auto it = obj.find(key);
  if (it == obj.end() || it->is_null()) return fallback;
  if (it->is_boolean()) return it->get<bool>();
  if (it->is_number_integer()) return it->get<int64_t>() != 0;
  return fallback;
}

int32_t JsonInt(const nlohmann::json& obj, const char* key, int32_t fallback) {
  auto it = obj.find(key);
  if (it == obj.end() || it->is_null()) return fallback;
  if (it->is_number_integer()) return static_cast<int32_t>(it->get<int64_t>());
  if (it->is_number_float()) return static_cast<int32_t>(std::lround(it->get<double>()));
  return fallback;
}

float JsonFloat(const nlohmann::json& obj, const char* key, float fallback) {
  auto it = obj.find(key);
  if (it == obj.end() || it->is_null()) return fallback;
  if (it->is_number()) return static_cast<float>(it->get<double>());
  return fallback;
}

std::string JsonStr(const nlohmann::json& obj, const char* key, const std::string& fallback = "") {
  auto it = obj.find(key);
  if (it == obj.end() || it->is_null()) return fallback;
  if (it->is_string()) return it->get<std::string>();
  return fallback;
}

std::string JsonIdToKey(const nlohmann::json& val) {
  if (val.is_string()) return val.get<std::string>();
  if (val.is_number_integer()) return std::to_string(val.get<int64_t>());
  return {};
}

bool IsFunctionalWidget(const VkWidgetConfig& w) {
  if (w.type != "single_key" && w.type != "function_key") return false;
  return w.label == "visibility_switch" || w.label == "keyboard_switch" ||
         w.label == "right_mouse_mode" || w.label == "quick_zoom";
}

std::array<std::string, 4> SplitWheelDirections(std::string_view label) {
  // UU format: "W+A+S+D" or "DPAD_UP+DPAD_LEFT+DPAD_DOWN+DPAD_RIGHT" -> [0]=Up, [1]=Left, [2]=Down, [3]=Right
  std::array<std::string, 4> dirs = {"W", "A", "S", "D"};
  std::size_t start = 0;
  std::size_t idx = 0;
  while (start <= label.size() && idx < 4) {
    const std::size_t plus = label.find('+', start);
    const std::string_view tok =
        (plus == std::string_view::npos) ? label.substr(start) : label.substr(start, plus - start);
    if (!tok.empty()) dirs[idx++] = std::string(tok);
    if (plus == std::string_view::npos) break;
    start = plus + 1;
  }
  return dirs;
}
}  // namespace

UuVkEngine::UuVkEngine() {
  active_plan_ = LoadDefaultPlan();
}

VkPlanDocument UuVkEngine::LoadDefaultPlan() {
  auto parsed = ParsePlanJson(data::GetDefaultVkPlanJson(), "default_pc");
  if (parsed.has_value()) return *parsed;
  return VkPlanDocument{};
}

std::optional<VkPlanDocument> UuVkEngine::ParsePlanJson(std::string_view json_text,
                                                        std::string_view fallback_id) {
  if (json_text.size() >= 3 && static_cast<unsigned char>(json_text[0]) == 0xEF &&
      static_cast<unsigned char>(json_text[1]) == 0xBB &&
      static_cast<unsigned char>(json_text[2]) == 0xBF) {
    json_text.remove_prefix(3);
  }
  nlohmann::json root = nlohmann::json::parse(json_text, nullptr, false);
  if (root.is_discarded()) return std::nullopt;
  if (root.is_array() && !root.empty()) root = root[0];
  if (!root.is_object()) return std::nullopt;

  VkPlanDocument doc;
  doc.plan_id = JsonStr(root, "plan_id", std::string(fallback_id));
  if (root.contains("config_info") && root["config_info"].is_object()) {
    const auto& ci = root["config_info"];
    doc.name = JsonStr(ci, "name", "默认方案");
    doc.source = JsonStr(ci, "source", "custom");
    doc.category = JsonStr(ci, "category", "通用");
    doc.viewport_x_sens = JsonFloat(ci, "viewport_x_sens", 1.0f);
    doc.viewport_y_sens = JsonFloat(ci, "viewport_y_sens", 1.0f);
  }

  if (root.contains("game_view_control") && root["game_view_control"].is_object()) {
    const auto& gvc_j = root["game_view_control"];
    VkGameViewControl gvc;
    gvc.is_open = JsonBool(gvc_j, "is_open", false);
    gvc.game_touch_forbidden = JsonBool(gvc_j, "game_touch_forbidden", false);
    gvc.auto_hide_open = JsonBool(gvc_j, "auto_hide_open", false);
    if (gvc_j.contains("config") && gvc_j["config"].is_object()) {
      const auto& cfg = gvc_j["config"];
      gvc.sensitivity_x = JsonFloat(cfg, "sensitivity_x", 4.0f);
      gvc.sensitivity_y = JsonFloat(cfg, "sensitivity_y", 3.0f);
      gvc.zone = JsonStr(cfg, "zone", "full");
    }
    if (gvc_j.contains("in_scene") && gvc_j["in_scene"].is_object() &&
        gvc_j["in_scene"].contains("drag") && gvc_j["in_scene"]["drag"].is_object()) {
      const auto& dr = gvc_j["in_scene"]["drag"];
      gvc.drag_enable = JsonBool(dr, "enable", true);
      gvc.drag_type = JsonStr(dr, "type", "mouse");
      gvc.drag_mouse_move = JsonStr(dr, "mouse_move", "relative");
      gvc.drag_move_to_click = JsonBool(dr, "move_to_click", false);
    }
    doc.game_view_control = std::move(gvc);
  }

  // Two-pass widget ID normalization supporting integer, string (UU official JSONs), and missing IDs,
  // while preserving collection_info.owner_id parent-child links losslessly.
  if (root.contains("virtual_keys") && root["virtual_keys"].is_array()) {
    const auto& vk_arr = root["virtual_keys"];
    std::unordered_map<std::string, int32_t> orig_to_int_id;
    std::vector<int32_t> assigned_ids;
    std::vector<const nlohmann::json*> kept_items;
    kept_items.reserve(vk_arr.size());
    assigned_ids.reserve(vk_arr.size());

    std::unordered_map<int32_t, bool> used_int_ids;
    int32_t next_auto_id = 1;
    for (const auto& item : vk_arr) {
      if (!item.is_object()) continue;
      const std::string wt = JsonStr(item, "type", "single_key");
      const std::string lb = JsonStr(item, "label", "");
      if (wt == "single_key" && (lb == "MOUSE_BACK" || lb == "MOUSE_FORWARD")) {
        continue;
      }
      int32_t id = 0;
      auto id_it = item.find("id");
      if (id_it != item.end() && id_it->is_number_integer()) {
        const int32_t cand = static_cast<int32_t>(id_it->get<int64_t>());
        if (cand > 0 && !used_int_ids[cand]) {
          id = cand;
        }
      }
      if (id <= 0) {
        while (used_int_ids[next_auto_id]) ++next_auto_id;
        id = next_auto_id++;
      }
      used_int_ids[id] = true;
      next_auto_id = std::max(next_auto_id, id + 1);
      if (id_it != item.end()) {
        const std::string orig_key = JsonIdToKey(*id_it);
        if (!orig_key.empty()) {
          orig_to_int_id[orig_key] = id;
        }
      }
      kept_items.push_back(&item);
      assigned_ids.push_back(id);
    }

    for (std::size_t idx = 0; idx < kept_items.size(); ++idx) {
      const auto& item = *kept_items[idx];
      VkWidgetConfig w;
      w.id = assigned_ids[idx];
      w.type = JsonStr(item, "type", "single_key");
      w.label = JsonStr(item, "label", "");
      if (w.type == "direction_swipehold" && w.label.empty()) {
        w.label = "W+A+S+D";
      }
      if (w.label == "DELETE") {
        w.label = "FORWARD_DEL";
      }
      w.display_name = JsonStr(item, "display_name", w.label);
      w.description = JsonStr(item, "description", "");

      if (item.contains("icon") && item["icon"].is_object()) {
        const auto& ic = item["icon"];
        w.visible = JsonBool(ic, "visibility", true);
        w.radius_dp = JsonFloat(ic, "radius", 18.0f);
        w.size_rate = std::clamp(JsonInt(ic, "rate", 5), 1, 20);
        if (ic.contains("alpha") && ic["alpha"].is_number()) {
          w.idle_alpha_pct = std::clamp(JsonInt(ic, "alpha", 100), 0, 100);
        }
        if (ic.contains("position") && ic["position"].is_object()) {
          w.rel_x_pct = JsonFloat(ic["position"], "rel_x", 50.0f);
          w.rel_y_pct = JsonFloat(ic["position"], "rel_y", 50.0f);
        }
      }

      if (item.contains("extra") && item["extra"].is_object()) {
        const auto& ex = item["extra"];
        w.press_can_be_dragged = JsonBool(ex, "press_can_be_dragged", false);
        w.press_and_lock = JsonBool(ex, "press_and_lock", false);
        w.movable_x_sens = JsonFloat(ex, "movable_x_sens", 1.0f);
        w.movable_y_sens = JsonFloat(ex, "movable_y_sens", 1.0f);
        w.quick_zoom_factor = JsonFloat(ex, "zoom_factor", 1.5f);
        w.deadzone_percent = JsonFloat(ex, "deadzone_percent", 0.0f);
        w.bind_quadrant = JsonInt(ex, "bind_quadrant", 0);
        w.scroll_sensitivity = std::clamp(JsonInt(ex, "sensitivity", 50), 1, 100);
        w.scroll_direction = JsonStr(ex, "direction", "up");
        w.round_part_slots = JsonInt(ex, "round_part", 4);
      }

      if (item.contains("collection_info") && item["collection_info"].is_object()) {
        const auto& col = item["collection_info"];
        auto oit = col.find("owner_id");
        if (oit != col.end() && !oit->is_null()) {
          const std::string okey = JsonIdToKey(*oit);
          auto mit = orig_to_int_id.find(okey);
          if (mit != orig_to_int_id.end()) {
            w.owner_folder_id = mit->second;
            w.folder_slot_index = JsonInt(col, "index", -1);
          } else if (oit->is_number_integer()) {
            w.owner_folder_id = static_cast<int32_t>(oit->get<int64_t>());
            w.folder_slot_index = JsonInt(col, "index", -1);
          }
        }
      }

      if (item.contains("macro_sequence") && item["macro_sequence"].is_array()) {
        MacroEditorDraft draft;
        draft.LoadFromJson(item["macro_sequence"]);
        for (const auto& st : draft.Steps()) {
          if (!st.is_placeholder) w.macro_steps.push_back(st);
        }
      }

      doc.widgets.push_back(std::move(w));
    }
  }
  return doc;
}

nlohmann::json UuVkEngine::SerializePlanJson(const VkPlanDocument& plan) {
  nlohmann::json vk_arr = nlohmann::json::array();
  for (const auto& w : plan.widgets) {
    nlohmann::json icon = {
        {"visibility", w.visible},
        {"radius", w.radius_dp},
        {"rate", w.size_rate},
        {"position", {{"layout", "global"}, {"rel_x", w.rel_x_pct}, {"rel_y", w.rel_y_pct}}},
    };
    if (w.idle_alpha_pct.has_value()) {
      icon["alpha"] = *w.idle_alpha_pct;
    }

    nlohmann::json extra = {
        {"press_can_be_dragged", w.press_can_be_dragged},
        {"press_and_lock", w.press_and_lock},
        {"movable_x_sens", w.movable_x_sens},
        {"movable_y_sens", w.movable_y_sens},
        {"zoom_factor", w.quick_zoom_factor},
        {"deadzone_percent", w.deadzone_percent},
        {"bind_quadrant", w.bind_quadrant},
        {"sensitivity", w.scroll_sensitivity},
        {"direction", w.scroll_direction},
        {"round_part", w.round_part_slots},
    };

    nlohmann::json obj = {
        {"id", w.id},
        {"type", w.type},
        {"label", w.label},
        {"display_name", w.display_name},
        {"description", w.description},
        {"icon", std::move(icon)},
        {"extra", std::move(extra)},
    };

    if (w.owner_folder_id.has_value()) {
      obj["collection_info"] = {
          {"owner_id", *w.owner_folder_id},
          {"index", w.folder_slot_index},
      };
    }

    if (w.type == "macro_key") {
      nlohmann::json m_arr = nlohmann::json::array();
      for (const auto& s : w.macro_steps) {
        if (s.is_placeholder) continue;
        if (s.action == MacroStepAction::Delay) {
          m_arr.push_back({{"action", "delay"}, {"delay", s.delay_ms}});
        } else {
          const char* act = (s.action == MacroStepAction::Press)     ? "press"
                            : (s.action == MacroStepAction::Release) ? "release"
                                                                     : "click";
          m_arr.push_back({
              {"action", act},
              {"virtual_key", {{"label", s.virtual_key}, {"display_name", s.display_name}}},
              {"delay", 0},
          });
        }
      }
      obj["macro_sequence"] = std::move(m_arr);
    }

    vk_arr.push_back(std::move(obj));
  }

  nlohmann::json out = {
      {"plan_id", plan.plan_id},
      {"config_info",
       {
           {"name", plan.name},
           {"source", plan.source},
           {"category", plan.category},
           {"plan_type", "keyboard"},
           {"viewport_x_sens", plan.viewport_x_sens},
           {"viewport_y_sens", plan.viewport_y_sens},
       }},
      {"virtual_keys", std::move(vk_arr)},
  };
  if (plan.game_view_control.has_value()) {
    const auto& gvc = *plan.game_view_control;
    out["game_view_control"] = {
        {"is_open", gvc.is_open},
        {"game_touch_forbidden", gvc.game_touch_forbidden},
        {"auto_hide_open", gvc.auto_hide_open},
        {"config",
         {
             {"sensitivity_x", gvc.sensitivity_x},
             {"sensitivity_y", gvc.sensitivity_y},
             {"zone", gvc.zone},
         }},
        {"in_scene",
         {
             {"drag",
              {
                  {"enable", gvc.drag_enable},
                  {"type", gvc.drag_type},
                  {"mouse_move", gvc.drag_mouse_move},
                  {"move_to_click", gvc.drag_move_to_click},
              }},
         }},
    };
  }
  return out;
}

void UuVkEngine::SetActivePlan(const VkPlanDocument& plan, ReleaseLedger& ledger,
                               std::vector<OutboundCommand>& out) {
  tap_locked_widgets_.clear();
  expanded_folders_.clear();
  active_wheel_masks_.clear();
  wheel_centers_.clear();
  two_way_scroll_accum_y_.clear();
  oneway_scroll_jobs_.clear();
  runtime_widgets_visible_ = true;

  for (auto src : {InputSourceKind::VkSingleOrMouse, InputSourceKind::VkCombination,
                   InputSourceKind::VkWheel8Way, InputSourceKind::VkMacroRunner}) {
    auto flushed = ledger.FlushSource(src);
    for (auto& cmd : flushed) out.push_back(std::move(cmd));
  }
  active_plan_ = plan;
}

bool UuVkEngine::IsWidgetTapLocked(int32_t widget_id) const {
  auto it = tap_locked_widgets_.find(widget_id);
  return it != tap_locked_widgets_.end() && it->second;
}

bool UuVkEngine::IsFolderExpanded(int32_t folder_widget_id) const {
  auto it = expanded_folders_.find(folder_widget_id);
  return it != expanded_folders_.end() && it->second;
}

void UuVkEngine::OnContainerResized() {
  // UU Spec §2.2C & §11.4: Size changes auto-collapse any expanded table folders
  for (auto& [fid, expanded] : expanded_folders_) {
    const auto* w = FindWidget(fid);
    if (w && w->type == "collection_table") {
      expanded = false;
    }
  }
}

const VkWidgetConfig* UuVkEngine::FindWidget(int32_t widget_id) const {
  for (const auto& w : active_plan_.widgets) {
    if (w.id == widget_id) return &w;
  }
  return nullptr;
}

uint8_t UuVkEngine::Compute8WayDirectionMask(float dx, float dy, float outer_radius_px,
                                             float deadzone_ratio) {
  const float dist = std::hypot(dx, dy);
  const float min_r = std::max(0.0f, outer_radius_px * std::clamp(deadzone_ratio, 0.0f, 0.9f));
  if (dist <= min_r || dist < 1e-3f) {
    return 0;
  }
  // Angle in [0, 360): 0 = Right (+x), 90 = Down (+y), 180 = Left (-x), 270 = Up (-y)
  float deg = std::atan2(dy, dx) * kRadToDeg;
  if (deg < 0.0f) deg += 360.0f;

  // 8 sectors with 22.5-degree boundaries: L=1, U=2, R=4, D=8
  if (deg >= 337.5f || deg < 22.5f) return 4;         // Right
  if (deg >= 22.5f && deg < 67.5f) return 4 | 8;      // Down-Right
  if (deg >= 67.5f && deg < 112.5f) return 8;         // Down
  if (deg >= 112.5f && deg < 157.5f) return 1 | 8;    // Down-Left
  if (deg >= 157.5f && deg < 202.5f) return 1;        // Left
  if (deg >= 202.5f && deg < 247.5f) return 1 | 2;    // Up-Left
  if (deg >= 247.5f && deg < 292.5f) return 2;        // Up
  return 2 | 4;                                       // Up-Right (292.5..337.5)
}

void UuVkEngine::EmitSingleTargetEdge(int32_t widget_id, std::string_view label, bool down,
                                      const UuKeyMapper& mapper, const UuViewport& viewport,
                                      ReleaseLedger& ledger, std::vector<OutboundCommand>& out) {
  const auto snap = viewport.Snapshot();
  auto emit_mouse = [&](LedgerMouseButton btn) {
    const int32_t slot = static_cast<int32_t>(btn);
    if (down) {
      if (auto cmd =
              ledger.AcquireMouseButton(InputSourceKind::VkSingleOrMouse, widget_id, slot, btn,
                                        snap.cursor_norm_u, snap.cursor_norm_v, false)) {
        out.push_back(std::move(*cmd));
      }
    } else {
      if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::VkSingleOrMouse, widget_id, slot,
                                             snap.cursor_norm_u, snap.cursor_norm_v)) {
        out.push_back(std::move(*rel));
      }
    }
  };

  if (label == "MOUSE_PRIMARY") {
    emit_mouse(LedgerMouseButton::Left);
  } else if (label == "MOUSE_SECONDARY") {
    emit_mouse(LedgerMouseButton::Right);
  } else if (label == "MOUSE_TERTIARY") {
    emit_mouse(LedgerMouseButton::Middle);
  } else {
    const int32_t vk = mapper.UiKeyNameToWindowsVk(label);
    if (vk <= 0) return;
    if (down) {
      if (auto cmd = ledger.AcquireKey(InputSourceKind::VkSingleOrMouse, widget_id, vk, vk)) {
        out.push_back(std::move(*cmd));
      }
    } else {
      if (auto rel = ledger.ReleaseKeySlot(InputSourceKind::VkSingleOrMouse, widget_id, vk)) {
        out.push_back(std::move(*rel));
      }
    }
  }
}

void UuVkEngine::ApplyWheelMaskDiff(int32_t widget_id, std::string_view wheel_label,
                                    uint8_t old_mask, uint8_t new_mask, const UuKeyMapper& mapper,
                                    ReleaseLedger& ledger, std::vector<OutboundCommand>& out) {
  if (old_mask == new_mask) return;  // UU Spec §9.1: identical mask emits nothing!
  const uint8_t diff = old_mask ^ new_mask;
  const auto dirs = SplitWheelDirections(wheel_label);
  // Bit mapping: bit0 (1) = Left (dirs[1]), bit1 (2) = Up (dirs[0]), bit2 (4) = Right (dirs[3]), bit3 (8) = Down (dirs[2])
  const std::pair<uint8_t, std::string_view> bit_keys[4] = {
      {1, dirs[1]},
      {2, dirs[0]},
      {4, dirs[3]},
      {8, dirs[2]},
  };

  // Acquire newly engaged bits before releasing cleared bits for smooth diagonal transitions
  for (int i = 0; i < 4; ++i) {
    const uint8_t bit = bit_keys[i].first;
    if ((diff & bit) && (new_mask & bit)) {
      const int32_t vk = mapper.UiKeyNameToWindowsVk(bit_keys[i].second);
      if (vk > 0) {
        if (auto cmd = ledger.AcquireKey(InputSourceKind::VkWheel8Way, widget_id, i, vk)) {
          out.push_back(std::move(*cmd));
        }
      }
    }
  }
  for (int i = 0; i < 4; ++i) {
    const uint8_t bit = bit_keys[i].first;
    if ((diff & bit) && !(new_mask & bit)) {
      if (auto rel = ledger.ReleaseKeySlot(InputSourceKind::VkWheel8Way, widget_id, i)) {
        out.push_back(std::move(*rel));
      }
    }
  }
}

void UuVkEngine::OnWidgetTouchDown(int32_t widget_id, float touch_x_px, float touch_y_px,
                                   int64_t now_ms, const UuKeyMapper& mapper, UuViewport& viewport,
                                   UuGestureArbiter& gesture_arbiter,
                                   MacroSequenceRunner& macro_runner, ReleaseLedger& ledger,
                                   std::vector<OutboundCommand>& out) {
  const auto* w = FindWidget(widget_id);
  if (!w) return;

  if (global_settings_.click_vibrate_enabled && w->type != "macro_key") {
    OutboundCommand hap;
    hap.kind = OutboundCommand::Kind::TriggerHaptic;
    out.push_back(std::move(hap));
  }

  if (w->type == "collection_round" || w->type == "collection_table") {
    expanded_folders_[w->id] = !IsFolderExpanded(w->id);
    return;
  }

  if (w->type == "macro_key") {
    macro_runner.TriggerOrToggle(w->id, w->macro_steps, now_ms, mapper, viewport, ledger, out);
    return;
  }

  if (w->type == "combination_key") {
    const auto targets = mapper.ParseVkCombinationTargets(w->label);
    const auto snap = viewport.Snapshot();
    for (std::size_t i = 0; i < targets.size(); ++i) {
      if (targets[i].is_mouse) {
        if (auto cmd = ledger.AcquireMouseButton(
                InputSourceKind::VkCombination, w->id, static_cast<int32_t>(i),
                static_cast<LedgerMouseButton>(targets[i].code), snap.cursor_norm_u,
                snap.cursor_norm_v, false)) {
          out.push_back(std::move(*cmd));
        }
      } else {
        if (auto cmd = ledger.AcquireKey(InputSourceKind::VkCombination, w->id,
                                         static_cast<int32_t>(i), targets[i].code)) {
          out.push_back(std::move(*cmd));
        }
      }
    }
    return;
  }

  if (w->type == "direction_swipehold" || w->type == "letter_wheel") {
    wheel_centers_[w->id] = {touch_x_px, touch_y_px};
    active_wheel_masks_[w->id] = 0;
    return;
  }

  if (w->type == "directional_mouse_scroll") {
    two_way_scroll_accum_y_[w->id] = 0.0f;
    return;
  }

  if (w->type == "oneway_mouse_scroll") {
    // UU Spec §9.2: base 300 scaled by sensitivity, ~160ms interval
    const float factor =
        0.1f + 0.9f * (static_cast<float>(std::clamp(w->scroll_sensitivity, 1, 100)) / 100.0f);
    int rate = static_cast<int>(std::lround(300.0f * factor));
    if (w->scroll_direction == "down") rate = -rate;
    oneway_scroll_jobs_.erase(
        std::remove_if(oneway_scroll_jobs_.begin(), oneway_scroll_jobs_.end(),
                       [id = w->id](const OneWayScrollJob& j) { return j.widget_id == id; }),
        oneway_scroll_jobs_.end());
    oneway_scroll_jobs_.push_back({w->id, rate, now_ms});
    Tick(now_ms, viewport, out);
    return;
  }

  // single_key & function_key
  if (IsFunctionalWidget(*w)) {
    // Functional keys act on TouchUp per UU Spec §8.2
    return;
  }
  if (w->type == "function_key") {
    return;
  }

  // Priority 1: press_can_be_dragged (movable)
  // Priority 2: !movable && press_and_lock (tap-to-lock)
  // Priority 3: normal hold
  if (!w->press_can_be_dragged && w->press_and_lock) {
    const bool currently_locked = IsWidgetTapLocked(w->id);
    if (!currently_locked) {
      tap_locked_widgets_[w->id] = true;
      EmitSingleTargetEdge(w->id, w->label, true, mapper, viewport, ledger, out);
    } else {
      tap_locked_widgets_[w->id] = false;
      EmitSingleTargetEdge(w->id, w->label, false, mapper, viewport, ledger, out);
    }
    return;
  }

  EmitSingleTargetEdge(w->id, w->label, true, mapper, viewport, ledger, out);
  (void)gesture_arbiter;
}

void UuVkEngine::OnWidgetTouchMove(int32_t widget_id, float touch_x_px, float touch_y_px,
                                   float dx_px, float dy_px, float wheel_radius_px,
                                   const UuKeyMapper& mapper, UuViewport& viewport,
                                   ReleaseLedger& ledger, std::vector<OutboundCommand>& out) {
  const auto* w = FindWidget(widget_id);
  if (!w) return;

  if (w->type == "direction_swipehold" || w->type == "letter_wheel") {
    auto it = wheel_centers_.find(w->id);
    if (it == wheel_centers_.end()) return;
    const float rel_dx = touch_x_px - it->second.first;
    const float rel_dy = touch_y_px - it->second.second;
    const uint8_t old_mask = active_wheel_masks_[w->id];
    const uint8_t new_mask =
        Compute8WayDirectionMask(rel_dx, rel_dy, std::max(10.0f, wheel_radius_px), w->deadzone_percent);
    active_wheel_masks_[w->id] = new_mask;
    ApplyWheelMaskDiff(w->id, w->label, old_mask, new_mask, mapper, ledger, out);
    return;
  }

  if (w->type == "directional_mouse_scroll") {
    // UU Spec §9.2: triggers when |dy| >= 5.0 raw px; round((dy * 4) * (0.1 + 0.9 * sens / 100)), output -val
    float& accum = two_way_scroll_accum_y_[w->id];
    accum += dy_px;
    if (std::abs(accum) >= 5.0f) {
      const float factor =
          0.1f + 0.9f * (static_cast<float>(std::clamp(w->scroll_sensitivity, 1, 100)) / 100.0f);
      const int val = static_cast<int>(std::lround((accum * 4.0f) * factor));
      accum = 0.0f;
      if (val != 0) {
        const auto snap = viewport.Snapshot();
        OutboundCommand cmd;
        cmd.kind = OutboundCommand::Kind::SendWireAction;
        cmd.wire_action.type = crossdesk::ControlType::mouse;
        cmd.wire_action.m.x = snap.cursor_norm_u;
        cmd.wire_action.m.y = snap.cursor_norm_v;
        cmd.wire_action.m.flag = crossdesk::MouseFlag::wheel_vertical;
        cmd.wire_action.m.s = (-val > 0) ? 1 : -1;
        cmd.wire_action.m.wheel_delta = -val;
        out.push_back(std::move(cmd));
      }
    }
    return;
  }

  if (w->type == "single_key" && w->press_can_be_dragged) {
    // UU Spec §8.2: Movable button drags remote camera/mouse by dx * key_sens * (global_sens / 100)
    const float g_sens = static_cast<float>(std::clamp(global_settings_.camera_sensitivity, 0, 100)) / 100.0f;
    const float out_dx = dx_px * w->movable_x_sens * g_sens;
    const float out_dy = dy_px * w->movable_y_sens * g_sens;
    if (out_dx != 0.0f || out_dy != 0.0f) {
      OutboundCommand rel;
      rel.kind = OutboundCommand::Kind::SendRelativeMouse;
      rel.mouse_flag = static_cast<int>(crossdesk::MouseFlag::move);
      rel.rel_dx = out_dx;
      rel.rel_dy = out_dy;
      out.push_back(std::move(rel));
    }
  }
}

void UuVkEngine::OnWidgetTouchUpOrCancel(int32_t widget_id, bool is_cancel, int64_t now_ms,
                                         const UuKeyMapper& mapper, UuViewport& viewport,
                                         UuGestureArbiter& gesture_arbiter,
                                         MacroSequenceRunner& macro_runner, ReleaseLedger& ledger,
                                         std::vector<OutboundCommand>& out) {
  (void)now_ms;
  (void)macro_runner;
  const auto* w = FindWidget(widget_id);
  if (!w) return;

  if (w->type == "direction_swipehold" || w->type == "letter_wheel") {
    const uint8_t old_mask = active_wheel_masks_[w->id];
    active_wheel_masks_[w->id] = 0;
    wheel_centers_.erase(w->id);
    ApplyWheelMaskDiff(w->id, w->label, old_mask, 0, mapper, ledger, out);
    return;
  }

  if (w->type == "oneway_mouse_scroll") {
    oneway_scroll_jobs_.erase(
        std::remove_if(oneway_scroll_jobs_.begin(), oneway_scroll_jobs_.end(),
                       [id = w->id](const OneWayScrollJob& j) { return j.widget_id == id; }),
        oneway_scroll_jobs_.end());
    return;
  }

  if (w->type == "directional_mouse_scroll") {
    two_way_scroll_accum_y_.erase(w->id);
    return;
  }

  if (w->type == "combination_key") {
    auto flushed = ledger.FlushDevice(InputSourceKind::VkCombination, w->id);
    for (auto& cmd : flushed) out.push_back(std::move(cmd));
    return;
  }

  if (w->type == "single_key" || w->type == "function_key") {
    if (!is_cancel) {
      if (w->label == "visibility_switch") {
        runtime_widgets_visible_ = !runtime_widgets_visible_;
        OutboundCommand cmd;
        cmd.kind = OutboundCommand::Kind::ToggleVkVisibility;
        out.push_back(std::move(cmd));
        return;
      }
      if (w->label == "keyboard_switch") {
        OutboundCommand cmd;
        cmd.kind = OutboundCommand::Kind::ToggleKeyboardPanel;
        out.push_back(std::move(cmd));
        return;
      }
      if (w->label == "right_mouse_mode") {
        gesture_arbiter.SetRightMouseModeOverride(!gesture_arbiter.RightMouseModeOverride());
        return;
      }
      if (w->label == "quick_zoom") {
        viewport.ToggleQuickZoom(w->quick_zoom_factor);
        OutboundCommand vp_cmd;
        vp_cmd.kind = OutboundCommand::Kind::ViewportUpdated;
        vp_cmd.viewport = viewport.Snapshot();
        out.push_back(std::move(vp_cmd));
        return;
      }
    }
    if (w->type == "function_key") {
      return;
    }

    if (!w->press_can_be_dragged && w->press_and_lock) {
      return;  // Tap-to-lock stays held on 1st UP and already released on 2nd DOWN
    }
    EmitSingleTargetEdge(w->id, w->label, false, mapper, viewport, ledger, out);

    // If this widget belongs to a folder, auto-collapse the parent folder after use
    if (w->owner_folder_id.has_value() && !is_cancel) {
      expanded_folders_[*w->owner_folder_id] = false;
    }
  }
}

int64_t UuVkEngine::Tick(int64_t now_ms, const UuViewport& viewport,
                         std::vector<OutboundCommand>& out) {
  int64_t earliest = 0;
  const auto snap = viewport.Snapshot();
  for (auto& job : oneway_scroll_jobs_) {
    if (now_ms >= job.next_fire_ms) {
      OutboundCommand cmd;
      cmd.kind = OutboundCommand::Kind::SendWireAction;
      cmd.wire_action.type = crossdesk::ControlType::mouse;
      cmd.wire_action.m.x = snap.cursor_norm_u;
      cmd.wire_action.m.y = snap.cursor_norm_v;
      cmd.wire_action.m.flag = crossdesk::MouseFlag::wheel_vertical;
      cmd.wire_action.m.s = (job.signed_rate > 0) ? 1 : -1;
      cmd.wire_action.m.wheel_delta = job.signed_rate;
      out.push_back(std::move(cmd));
      job.next_fire_ms = now_ms + kOneWayScrollIntervalMs;
    }
    earliest = (earliest == 0) ? job.next_fire_ms : std::min(earliest, job.next_fire_ms);
  }
  return earliest;
}

void UuVkEngine::StopAllRuntimeInputs(MacroSequenceRunner& macro_runner, ReleaseLedger& ledger,
                                      std::vector<OutboundCommand>& out) {
  tap_locked_widgets_.clear();
  expanded_folders_.clear();
  active_wheel_masks_.clear();
  wheel_centers_.clear();
  two_way_scroll_accum_y_.clear();
  oneway_scroll_jobs_.clear();
  macro_runner.CancelAll(ledger, out);
  for (auto src : {InputSourceKind::VkSingleOrMouse, InputSourceKind::VkCombination,
                   InputSourceKind::VkWheel8Way}) {
    auto flushed = ledger.FlushSource(src);
    for (auto& cmd : flushed) out.push_back(std::move(cmd));
  }
}

}  // namespace crossdesk::uu
