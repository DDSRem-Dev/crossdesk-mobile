#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

#include <nlohmann/json.hpp>

namespace crossdesk::uu {

enum class FolderKind : uint8_t {
  Wheel = 0,  // collection_round: 2..6 slots
  Table = 1,  // collection_table: 2..10 slots (2 columns)
};

struct FolderSlotEntry {
  bool is_empty = true;
  int32_t child_widget_id = -1;
  std::string label;
  std::string display_name;
};

struct FolderTableCellOffsets {
  int32_t left_px = 0;
  int32_t top_px = 0;
  int32_t right_px = 0;
  int32_t bottom_px = 0;
  bool is_visual_padding_cell = false;
};

struct FolderWheelSectorGeometry {
  int32_t slot_index = 0;
  float start_angle_deg = 0.0f;
  float sweep_angle_deg = 0.0f;
  float center_angle_deg = 0.0f;
  int32_t label_center_x_px = 0;
  int32_t label_center_y_px = 0;
};

struct FolderWheelMetrics {
  float effective_rate_h = 5.0f;
  int32_t capped_n_px = 139;
  int32_t uncapped_o_px = 139;
  int32_t current_size_s_px = 140;  // Even-rounded wrapper size
  int32_t outer_radius_i_px = 65;
  int32_t inner_radius_j_px = 21;
  int32_t icon_radius_k_px = 20;    // Uses capped viewScale <= 1.0, K != J when scale > 1!
  int32_t label_box_width_px = 32;  // int(1.6 * K)
  int32_t label_box_height_px = 24; // int(1.2 * K)
  int32_t close_icon_size_px = 21;  // int(K * 39 / 36)
  int32_t title_icon_size_px = 28;  // int(1.4 * K)
  float nominal_text_sp = 13.789f;  // p(10, 28, r)
  std::vector<FolderWheelSectorGeometry> sectors;
};

struct FolderTableMetrics {
  int32_t slot_count_n = 2;
  int32_t non_empty_count_k = 2;
  int32_t visual_cell_count_m = 2;  // M = (N % 2 == 0) ? N : N + 1
  int32_t row_count = 1;
  int32_t even_divider_g_px = 2;
  int32_t cell_width_px = 64;
  int32_t cell_height_px = 40;
  int32_t anchor_size_px = 48;
  std::vector<FolderTableCellOffsets> cell_offsets;
};

// Exact IEEE-754 binary32 step-by-step rounding geometry engine (Report 25 & 26 DEX verified)
class UuFolderGeometry {
 public:
  static int32_t DpToPx(float dp_val, float density);
  static float ComputeEffectiveRateH(int32_t min_src_a, int32_t max_src_b, int32_t rate,
                                     float view_scale);
  static float ComputeInitialRadiusI(int32_t min_src_a, int32_t max_src_b, int32_t rate);
  static int32_t ComputeCappedNPx(int32_t min_src_a, int32_t max_src_b, int32_t rate,
                                  float view_scale, int32_t lower_px_l, int32_t upper_px_u);
  static int32_t ComputeUncappedOPx(int32_t min_src_a, int32_t max_src_b, int32_t rate,
                                    float view_scale, int32_t lower_px_l, int32_t upper_px_u);
  static float ComputeInterpolatedFloatP(int32_t min_src_a, int32_t max_src_b, int32_t rate,
                                         float view_scale, float low_val, float high_val);

  static FolderWheelMetrics ComputeWheelMetrics(int32_t rate, float view_scale, float density,
                                                int32_t slot_count_n);
  static FolderTableCellOffsets ComputeGridItemOffsets(int32_t columns_c, int32_t adapter_count_m,
                                                       int32_t position_j, int32_t gap_g_px);
  static FolderTableMetrics ComputeTableMetrics(int32_t rate, float view_scale, float density,
                                                int32_t slot_count_n, int32_t non_empty_count_k);
};

// State machine for Wheel (2..6) and Table (2..10) Folder Candidate Selection & Slot Arrangement
class FolderEditorModel {
 public:
  explicit FolderEditorModel(FolderKind kind = FolderKind::Wheel);

  FolderKind Kind() const { return kind_; }
  int32_t MinSlots() const { return 2; }
  int32_t MaxSlots() const { return (kind_ == FolderKind::Wheel) ? 6 : 10; }

  // Candidate filtering: excludes wheel/joystick types & folders/macros that cannot nest
  static bool IsWidgetEligibleCandidate(std::string_view widget_type);

  // Initial selection page: requires 2 <= count <= MaxSlots()
  bool ToggleInitialCandidate(int32_t widget_id, std::string_view label,
                              std::string_view display_name);
  bool CanEnterArrangementPage() const;
  void EnterArrangementFromInitialSelection();

  // Arrangement state & counts (N = slots_.size(), K = non-empty count, M = visual cells)
  void LoadExistingSlots(const std::vector<FolderSlotEntry>& slots);
  const std::vector<FolderSlotEntry>& Slots() const { return slots_; }
  int32_t SlotCountN() const { return static_cast<int32_t>(slots_.size()); }
  int32_t NonEmptyKeyCountK() const;
  int32_t VisualCellCountM() const;

  std::optional<std::size_t> SelectedSlot() const { return selected_slot_; }
  void SelectSlot(std::optional<std::size_t> slot_index);

  bool CanAddSlot() const;
  bool CanDeleteSelectedSlot() const;
  bool CanRemoveKeyFromSelectedSlot() const;
  bool IsKeyAlreadyUsed(int32_t widget_id, std::string_view label) const;

  // Inserts empty slot AFTER selected slot, shifts subsequent keys right, selects new empty slot!
  bool AddEmptySlotAfterSelected(std::string* out_toast);

  // Deletes selected slot AND its key (requires N > 2; [A, empty, S] -> delete A -> [empty, S]!)
  bool DeleteSelectedSlot(std::string* out_toast);

  // Clears selected slot to empty in-place without shifting (requires K > 2!)
  bool RemoveKeyInSelectedSlot();

  // Replaces occupied selected slot OR fills empty selected slot (rejects already-used keys)
  bool AssignOrReplaceKeyInSelectedSlot(int32_t widget_id, std::string_view label,
                                        std::string_view display_name);

 private:
  struct CandidateSeed {
    int32_t widget_id = -1;
    std::string label;
    std::string display_name;
  };

  FolderKind kind_ = FolderKind::Wheel;
  std::vector<CandidateSeed> initial_candidates_;
  std::vector<FolderSlotEntry> slots_;
  std::optional<std::size_t> selected_slot_;
};

}  // namespace crossdesk::uu
