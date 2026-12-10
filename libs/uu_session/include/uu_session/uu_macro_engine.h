#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

#include <nlohmann/json.hpp>

#include "uu_session/uu_keymap_ledger.h"
#include "uu_session/uu_types.h"
#include "uu_session/uu_viewport.h"

namespace crossdesk::uu {

enum class MacroStepAction : uint8_t {
  Click = 0,
  Press = 1,
  Release = 2,
  Delay = 3,
};

struct MacroTimelineStep {
  MacroStepAction action = MacroStepAction::Click;
  std::string virtual_key;       // Canonical key or MOUSE_PRIMARY / MOUSE_SECONDARY / MOUSE_TERTIARY
  std::string display_name;
  int32_t delay_ms = 300;        // Used when action == Delay (0..99999)
  bool is_placeholder = false;   // Unfilled "请添加" step
};

// Exact char-by-char validator matching UU Spec §10.2 & Report 21 DEX verification:
// - No character maxLength (7-char "0000012" remains "0000012" while focused!)
// - Empty string leaves model integer unchanged; blur restores std::to_string(model_value)
// - Non-digits ('-', '.', 'abc') or parsed uint > 99999 revert text immediately to last valid int
// - Blur normalizes leading zeros ("0000012" -> "12")
class MacroIntervalFieldValidator {
 public:
  explicit MacroIntervalFieldValidator(int32_t initial_ms = 300);

  void Reset(int32_t value_ms);

  // Processes new user text inside focused EditText/UITextField; returns accepted display text.
  std::string OnTextChanged(std::string_view candidate_text);

  // Called when input loses focus; strips leading zeros / restores empty text from model integer.
  std::string OnFocusLost();

  int32_t ModelValueMs() const { return last_valid_ms_; }
  const std::string& DisplayText() const { return current_text_; }

 private:
  int32_t last_valid_ms_ = 300;
  std::string current_text_ = "300";
};

// Local editor model for a Macro Key timeline (UU Spec §10.1 & §10.3)
class MacroEditorDraft {
 public:
  MacroEditorDraft();

  void LoadFromJson(const nlohmann::json& macro_sequence);
  nlohmann::json ExportToJson() const;

  const std::vector<MacroTimelineStep>& Steps() const { return steps_; }
  std::size_t SelectedIndex() const { return selected_index_; }
  bool HasUnfilledPlaceholder() const;
  bool CanSave() const;

  // Selects step at index; if another step is an unfilled placeholder, rejects and sets toast!
  bool SelectStep(std::size_t index, std::string* out_toast);

  // Assigns a key to the currently selected step (filling placeholder if needed).
  void AssignKeyToSelected(std::string_view key_label, std::string_view display_name);

  // Changes Click / Press / Release action of currently selected key step.
  void SetSelectedAction(MacroStepAction action);

  // Inserts a "[Delay(300 or inherited)] -> [Placeholder]" after selected key step.
  bool InsertSuccessorAfterSelected(std::string* out_toast);

  // Deletes key step at index AND removes its adjacent Delay node so no orphan delays remain!
  void DeleteKeyStepAt(std::size_t index);

  // Updates delay step at delay_index via MacroIntervalFieldValidator rules.
  std::string EditDelayStepText(std::size_t delay_index, std::string_view text, bool focus_lost);

  void ClearAll();

 private:
  std::vector<MacroTimelineStep> steps_;
  std::size_t selected_index_ = 0;
  int32_t last_inserted_delay_ms_ = 300;
  std::vector<MacroIntervalFieldValidator> validators_;

  void SyncValidators();
};

// Runtime macro executor with progress ring calculation & ReleaseLedger safe cancellation
class MacroSequenceRunner {
 public:
  struct ActiveMacroStatus {
    bool running = false;
    int32_t widget_id = 0;
    int64_t started_at_ms = 0;
    int64_t progress_duration_ms = 500;
    float progress_ratio = 0.0f;
  };

  MacroSequenceRunner() = default;

  bool IsRunning(int32_t widget_id) const;
  ActiveMacroStatus Status(int32_t widget_id, int64_t now_ms) const;

  // Starts macro (or cancels if already running on same widget_id).
  void TriggerOrToggle(int32_t widget_id, const std::vector<MacroTimelineStep>& sequence,
                       int64_t now_ms, const UuKeyMapper& mapper, const UuViewport& viewport,
                       ReleaseLedger& ledger, std::vector<OutboundCommand>& out);

  void CancelWidget(int32_t widget_id, ReleaseLedger& ledger, std::vector<OutboundCommand>& out);
  void CancelAll(ReleaseLedger& ledger, std::vector<OutboundCommand>& out);

  // Advances running macro timelines; returns earliest next wakeup timestamp in ms, or 0 if idle.
  int64_t Tick(int64_t now_ms, const UuKeyMapper& mapper, const UuViewport& viewport,
               ReleaseLedger& ledger, std::vector<OutboundCommand>& out);

  // Pure static helper: T = sum(delays) + 85 * clicks; progress = T + max(0, 500 - T)
  static int64_t ComputeNominalProgressDurationMs(const std::vector<MacroTimelineStep>& sequence);

 private:
  struct RunningJob {
    int32_t widget_id = 0;
    std::vector<MacroTimelineStep> steps;
    std::size_t cursor = 0;
    bool awaiting_click_up = false;
    bool awaiting_tail_pad = false;
    int64_t started_at_ms = 0;
    int64_t nominal_t_ms = 0;
    int64_t progress_total_ms = 500;
    int64_t wake_at_ms = 0;
  };

  int64_t NextRandomClickMs();
  void AdvanceJob(RunningJob& job, int64_t now_ms, const UuKeyMapper& mapper,
                  const UuViewport& viewport, ReleaseLedger& ledger,
                  std::vector<OutboundCommand>& out);
  void EmitMacroKeyEdge(int32_t widget_id, std::string_view label, bool down,
                        const UuKeyMapper& mapper, const UuViewport& viewport,
                        ReleaseLedger& ledger, std::vector<OutboundCommand>& out);

  uint32_t prng_ = 0xA5A5F00Du;
  std::vector<RunningJob> jobs_;
};

}  // namespace crossdesk::uu
