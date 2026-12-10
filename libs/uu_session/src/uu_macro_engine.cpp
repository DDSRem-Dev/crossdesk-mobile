#include "uu_session/uu_macro_engine.h"

#include <algorithm>
#include <cctype>

namespace crossdesk::uu {

// ============================================================================
// MacroIntervalFieldValidator
// ============================================================================

MacroIntervalFieldValidator::MacroIntervalFieldValidator(int32_t initial_ms) {
  Reset(initial_ms);
}

void MacroIntervalFieldValidator::Reset(int32_t value_ms) {
  last_valid_ms_ = std::clamp(value_ms, 0, 99999);
  current_text_ = std::to_string(last_valid_ms_);
}

std::string MacroIntervalFieldValidator::OnTextChanged(std::string_view candidate_text) {
  if (candidate_text.empty()) {
    // UU Spec §10.2: Empty string temporarily stays empty without updating model integer
    current_text_.clear();
    return current_text_;
  }
  int64_t acc = 0;
  for (char ch : candidate_text) {
    if (ch < '0' || ch > '9') {
      // Invalid character ('-', '.', 'a', etc.): revert immediately to last valid model integer!
      current_text_ = std::to_string(last_valid_ms_);
      return current_text_;
    }
    acc = acc * 10 + (ch - '0');
    if (acc > 99999) {
      // Exceeds 99999: revert immediately to last valid model integer (not clamp to 99999!)
      current_text_ = std::to_string(last_valid_ms_);
      return current_text_;
    }
  }
  last_valid_ms_ = static_cast<int32_t>(acc);
  current_text_ = std::string(candidate_text);  // Preserves leading zeros while focused!
  return current_text_;
}

std::string MacroIntervalFieldValidator::OnFocusLost() {
  current_text_ = std::to_string(last_valid_ms_);
  return current_text_;
}

// ============================================================================
// MacroEditorDraft
// ============================================================================

MacroEditorDraft::MacroEditorDraft() {
  ClearAll();
}

void MacroEditorDraft::ClearAll() {
  steps_.clear();
  MacroTimelineStep placeholder;
  placeholder.action = MacroStepAction::Click;
  placeholder.is_placeholder = true;
  steps_.push_back(placeholder);
  selected_index_ = 0;
  last_inserted_delay_ms_ = 300;
  SyncValidators();
}

void MacroEditorDraft::SyncValidators() {
  validators_.clear();
  validators_.reserve(steps_.size());
  for (const auto& s : steps_) {
    validators_.emplace_back(s.action == MacroStepAction::Delay ? s.delay_ms : 300);
  }
}

void MacroEditorDraft::LoadFromJson(const nlohmann::json& macro_sequence) {
  if (!macro_sequence.is_array() || macro_sequence.empty()) {
    ClearAll();
    return;
  }
  steps_.clear();
  for (const auto& item : macro_sequence) {
    if (!item.is_object()) continue;
    const std::string act = item.value("action", "click");
    MacroTimelineStep step;
    if (act == "delay") {
      step.action = MacroStepAction::Delay;
      step.delay_ms = std::clamp(item.value("delay", 300), 0, 99999);
      last_inserted_delay_ms_ = step.delay_ms;
    } else {
      if (act == "press") {
        step.action = MacroStepAction::Press;
      } else if (act == "release") {
        step.action = MacroStepAction::Release;
      } else {
        step.action = MacroStepAction::Click;
      }
      if (item.contains("virtual_key") && item["virtual_key"].is_object()) {
        step.virtual_key = item["virtual_key"].value("label", "");
        step.display_name = item["virtual_key"].value("display_name", step.virtual_key);
      } else if (item.contains("virtual_key") && item["virtual_key"].is_string()) {
        step.virtual_key = item["virtual_key"].get<std::string>();
        step.display_name = item.value("display_name", step.virtual_key);
      }
      if (step.virtual_key.empty()) continue;
    }
    steps_.push_back(std::move(step));
  }
  if (steps_.empty()) {
    ClearAll();
    return;
  }
  selected_index_ = 0;
  SyncValidators();
}

nlohmann::json MacroEditorDraft::ExportToJson() const {
  nlohmann::json arr = nlohmann::json::array();
  for (const auto& s : steps_) {
    if (s.is_placeholder) continue;
    if (s.action == MacroStepAction::Delay) {
      arr.push_back({{"action", "delay"}, {"delay", std::clamp(s.delay_ms, 0, 99999)}});
    } else {
      const char* act_str = (s.action == MacroStepAction::Press)     ? "press"
                            : (s.action == MacroStepAction::Release) ? "release"
                                                                     : "click";
      arr.push_back({
          {"action", act_str},
          {"virtual_key", {{"label", s.virtual_key}, {"display_name", s.display_name}}},
          {"delay", 0},
      });
    }
  }
  return arr;
}

bool MacroEditorDraft::HasUnfilledPlaceholder() const {
  for (const auto& s : steps_) {
    if (s.is_placeholder) return true;
  }
  return false;
}

bool MacroEditorDraft::CanSave() const {
  if (HasUnfilledPlaceholder()) return false;
  for (const auto& s : steps_) {
    if (s.action != MacroStepAction::Delay && !s.virtual_key.empty()) return true;
  }
  return false;
}

bool MacroEditorDraft::SelectStep(std::size_t index, std::string* out_toast) {
  if (index >= steps_.size()) return false;
  if (selected_index_ < steps_.size() && steps_[selected_index_].is_placeholder &&
      index != selected_index_) {
    if (out_toast) *out_toast = "请先编辑当前按键";
    return false;
  }
  selected_index_ = index;
  return true;
}

void MacroEditorDraft::AssignKeyToSelected(std::string_view key_label,
                                           std::string_view display_name) {
  if (key_label.empty() || selected_index_ >= steps_.size()) return;
  auto& s = steps_[selected_index_];
  if (s.action == MacroStepAction::Delay) return;
  s.virtual_key = std::string(key_label);
  s.display_name = display_name.empty() ? std::string(key_label) : std::string(display_name);
  s.is_placeholder = false;
}

void MacroEditorDraft::SetSelectedAction(MacroStepAction action) {
  if (action == MacroStepAction::Delay || selected_index_ >= steps_.size()) return;
  auto& s = steps_[selected_index_];
  if (s.action == MacroStepAction::Delay) return;
  s.action = action;
}

bool MacroEditorDraft::InsertSuccessorAfterSelected(std::string* out_toast) {
  if (selected_index_ >= steps_.size()) return false;
  if (HasUnfilledPlaceholder()) {
    if (out_toast) *out_toast = "请先编辑当前按键";
    return false;
  }
  if (steps_[selected_index_].action == MacroStepAction::Delay) return false;

  // Inherit preceding delay if present, else default 300ms (UU Spec §10.3)
  int32_t delay_val = last_inserted_delay_ms_;
  if (selected_index_ > 0 && steps_[selected_index_ - 1].action == MacroStepAction::Delay) {
    delay_val = steps_[selected_index_ - 1].delay_ms;
  }

  MacroTimelineStep delay_step;
  delay_step.action = MacroStepAction::Delay;
  delay_step.delay_ms = delay_val;

  MacroTimelineStep placeholder;
  placeholder.action = MacroStepAction::Click;
  placeholder.is_placeholder = true;

  const auto insert_pos = steps_.begin() + static_cast<std::ptrdiff_t>(selected_index_ + 1);
  auto it = steps_.insert(insert_pos, delay_step);
  steps_.insert(it + 1, placeholder);
  selected_index_ += 2;
  SyncValidators();
  return true;
}

void MacroEditorDraft::DeleteKeyStepAt(std::size_t index) {
  if (index >= steps_.size() || steps_[index].action == MacroStepAction::Delay) return;

  // UU Spec §10.1: Deleting a key step removes its adjacent delay so no orphan delays remain!
  if (index + 1 < steps_.size() && steps_[index + 1].action == MacroStepAction::Delay) {
    steps_.erase(steps_.begin() + static_cast<std::ptrdiff_t>(index),
                 steps_.begin() + static_cast<std::ptrdiff_t>(index + 2));
  } else if (index > 0 && steps_[index - 1].action == MacroStepAction::Delay) {
    steps_.erase(steps_.begin() + static_cast<std::ptrdiff_t>(index - 1),
                 steps_.begin() + static_cast<std::ptrdiff_t>(index + 1));
    --index;
  } else {
    steps_.erase(steps_.begin() + static_cast<std::ptrdiff_t>(index));
  }

  if (steps_.empty()) {
    ClearAll();
    return;
  }
  selected_index_ = std::min(index, steps_.size() - 1);
  if (steps_[selected_index_].action == MacroStepAction::Delay && selected_index_ > 0) {
    --selected_index_;
  }
  SyncValidators();
}

std::string MacroEditorDraft::EditDelayStepText(std::size_t delay_index, std::string_view text,
                                                bool focus_lost) {
  if (delay_index >= steps_.size() || steps_[delay_index].action != MacroStepAction::Delay) {
    return "";
  }
  if (validators_.size() != steps_.size()) SyncValidators();
  auto& validator = validators_[delay_index];
  std::string result = focus_lost ? validator.OnFocusLost() : validator.OnTextChanged(text);
  steps_[delay_index].delay_ms = validator.ModelValueMs();
  last_inserted_delay_ms_ = validator.ModelValueMs();
  return result;
}

// ============================================================================
// MacroSequenceRunner
// ============================================================================

int64_t MacroSequenceRunner::NextRandomClickMs() {
  prng_ ^= prng_ << 13;
  prng_ ^= prng_ >> 17;
  prng_ ^= prng_ << 5;
  return 70 + static_cast<int64_t>(prng_ % 30u);
}

int64_t MacroSequenceRunner::ComputeNominalProgressDurationMs(
    const std::vector<MacroTimelineStep>& sequence) {
  int64_t t = 0;
  for (const auto& s : sequence) {
    if (s.is_placeholder) continue;
    if (s.action == MacroStepAction::Delay) {
      t += std::max(0, s.delay_ms);
    } else if (s.action == MacroStepAction::Click) {
      t += 85;  // UU Spec §10.3: 85ms is nominal progress estimate per click
    }
  }
  const int64_t p = std::max<int64_t>(0, 500 - t);
  return t + p;
}

bool MacroSequenceRunner::IsRunning(int32_t widget_id) const {
  return std::any_of(jobs_.begin(), jobs_.end(),
                     [widget_id](const RunningJob& j) { return j.widget_id == widget_id; });
}

MacroSequenceRunner::ActiveMacroStatus MacroSequenceRunner::Status(int32_t widget_id,
                                                                   int64_t now_ms) const {
  for (const auto& j : jobs_) {
    if (j.widget_id == widget_id) {
      ActiveMacroStatus st;
      st.running = true;
      st.widget_id = widget_id;
      st.started_at_ms = j.started_at_ms;
      st.progress_duration_ms = j.progress_total_ms;
      const float elapsed = static_cast<float>(std::max<int64_t>(0, now_ms - j.started_at_ms));
      st.progress_ratio =
          std::clamp(elapsed / static_cast<float>(std::max<int64_t>(1, j.progress_total_ms)), 0.0f,
                     1.0f);
      return st;
    }
  }
  return {};
}

void MacroSequenceRunner::EmitMacroKeyEdge(int32_t widget_id, std::string_view label, bool down,
                                           const UuKeyMapper& mapper, const UuViewport& viewport,
                                           ReleaseLedger& ledger,
                                           std::vector<OutboundCommand>& out) {
  const auto snap = viewport.Snapshot();
  auto emit_mouse = [&](LedgerMouseButton btn) {
    const int32_t slot = static_cast<int32_t>(btn);
    if (down) {
      if (auto cmd = ledger.AcquireMouseButton(InputSourceKind::VkMacroRunner, widget_id, slot, btn,
                                               snap.cursor_norm_u, snap.cursor_norm_v, false)) {
        out.push_back(std::move(*cmd));
      }
    } else {
      if (auto rel = ledger.ReleaseMouseSlot(InputSourceKind::VkMacroRunner, widget_id, slot,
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
      if (auto cmd = ledger.AcquireKey(InputSourceKind::VkMacroRunner, widget_id, vk, vk)) {
        out.push_back(std::move(*cmd));
      }
    } else {
      if (auto rel = ledger.ReleaseKeySlot(InputSourceKind::VkMacroRunner, widget_id, vk)) {
        out.push_back(std::move(*rel));
      }
    }
  }
}

void MacroSequenceRunner::AdvanceJob(RunningJob& job, int64_t now_ms, const UuKeyMapper& mapper,
                                     const UuViewport& viewport, ReleaseLedger& ledger,
                                     std::vector<OutboundCommand>& out) {
  while (now_ms >= job.wake_at_ms) {
    if (job.awaiting_tail_pad) {
      job.cursor = job.steps.size() + 1;  // Mark finished
      return;
    }
    if (job.awaiting_click_up) {
      job.awaiting_click_up = false;
      EmitMacroKeyEdge(job.widget_id, job.steps[job.cursor].virtual_key, false, mapper, viewport,
                       ledger, out);
      ++job.cursor;
    }
    while (job.cursor < job.steps.size() && job.steps[job.cursor].is_placeholder) {
      ++job.cursor;
    }
    if (job.cursor >= job.steps.size()) {
      // UU Spec §10.3: After normal traversal, wait P = max(0, 500 - nominal_T), NOT measured elapsed
      const int64_t p_pad = std::max<int64_t>(0, 500 - job.nominal_t_ms);
      if (p_pad > 0) {
        job.awaiting_tail_pad = true;
        job.wake_at_ms = now_ms + p_pad;
      } else {
        job.cursor = job.steps.size() + 1;
      }
      return;
    }

    const auto& step = job.steps[job.cursor];
    switch (step.action) {
      case MacroStepAction::Press:
        EmitMacroKeyEdge(job.widget_id, step.virtual_key, true, mapper, viewport, ledger, out);
        ++job.cursor;
        break;
      case MacroStepAction::Release:
        EmitMacroKeyEdge(job.widget_id, step.virtual_key, false, mapper, viewport, ledger, out);
        ++job.cursor;
        break;
      case MacroStepAction::Click:
        EmitMacroKeyEdge(job.widget_id, step.virtual_key, true, mapper, viewport, ledger, out);
        job.awaiting_click_up = true;
        job.wake_at_ms = now_ms + NextRandomClickMs();
        return;
      case MacroStepAction::Delay: {
        const int64_t d = std::max(0, step.delay_ms);
        ++job.cursor;
        if (d > 0) {
          job.wake_at_ms = now_ms + d;
          return;
        }
        break;
      }
    }
  }
}

void MacroSequenceRunner::TriggerOrToggle(int32_t widget_id,
                                          const std::vector<MacroTimelineStep>& sequence,
                                          int64_t now_ms, const UuKeyMapper& mapper,
                                          const UuViewport& viewport, ReleaseLedger& ledger,
                                          std::vector<OutboundCommand>& out) {
  if (IsRunning(widget_id)) {
    CancelWidget(widget_id, ledger, out);
    return;
  }
  RunningJob job;
  job.widget_id = widget_id;
  job.steps = sequence;
  job.started_at_ms = now_ms;
  job.wake_at_ms = now_ms;
  int64_t t = 0;
  for (const auto& s : sequence) {
    if (s.is_placeholder) continue;
    if (s.action == MacroStepAction::Delay) t += std::max(0, s.delay_ms);
    if (s.action == MacroStepAction::Click) t += 85;
  }
  job.nominal_t_ms = t;
  job.progress_total_ms = t + std::max<int64_t>(0, 500 - t);

  // Trigger outer press haptic once (sub-steps remain silent per UU Spec §8.4)
  OutboundCommand hap;
  hap.kind = OutboundCommand::Kind::TriggerHaptic;
  out.push_back(std::move(hap));

  AdvanceJob(job, now_ms, mapper, viewport, ledger, out);
  if (job.cursor <= job.steps.size()) {
    jobs_.push_back(std::move(job));
  }
}

void MacroSequenceRunner::CancelWidget(int32_t widget_id, ReleaseLedger& ledger,
                                       std::vector<OutboundCommand>& out) {
  jobs_.erase(std::remove_if(jobs_.begin(), jobs_.end(),
                             [widget_id](const RunningJob& j) { return j.widget_id == widget_id; }),
              jobs_.end());
  // Safety Hardening (D5 / P0-03): Flush any keys held by this interrupted macro widget!
  auto flushed = ledger.FlushDevice(InputSourceKind::VkMacroRunner, widget_id);
  for (auto& cmd : flushed) {
    out.push_back(std::move(cmd));
  }
}

void MacroSequenceRunner::CancelAll(ReleaseLedger& ledger, std::vector<OutboundCommand>& out) {
  jobs_.clear();
  auto flushed = ledger.FlushSource(InputSourceKind::VkMacroRunner);
  for (auto& cmd : flushed) {
    out.push_back(std::move(cmd));
  }
}

int64_t MacroSequenceRunner::Tick(int64_t now_ms, const UuKeyMapper& mapper,
                                  const UuViewport& viewport, ReleaseLedger& ledger,
                                  std::vector<OutboundCommand>& out) {
  int64_t earliest = 0;
  for (auto it = jobs_.begin(); it != jobs_.end();) {
    if (now_ms >= it->wake_at_ms) {
      AdvanceJob(*it, now_ms, mapper, viewport, ledger, out);
    }
    if (it->cursor > it->steps.size()) {
      it = jobs_.erase(it);
    } else {
      earliest = (earliest == 0) ? it->wake_at_ms : std::min(earliest, it->wake_at_ms);
      ++it;
    }
  }
  return earliest;
}

}  // namespace crossdesk::uu
