#include "uu_session/uu_folder_engine.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>

namespace crossdesk::uu {

namespace {

// Force strict IEEE-754 binary32 rounding at every single intermediate operation (Report 26 §2).
inline float F32(float x) {
  volatile float v = x;
  return v;
}
inline float FAdd(float a, float b) { return F32(F32(a) + F32(b)); }
inline float FSub(float a, float b) { return F32(F32(a) - F32(b)); }
inline float FMul(float a, float b) { return F32(F32(a) * F32(b)); }
inline float FDiv(float a, float b) { return F32(F32(a) / F32(b)); }

// DEX float-to-int: truncate toward zero, NaN -> 0, saturate to int32 bounds.
inline int32_t T32(float x) {
  if (std::isnan(x)) return 0;
  if (x >= static_cast<float>(std::numeric_limits<int32_t>::max())) {
    return std::numeric_limits<int32_t>::max();
  }
  if (x <= static_cast<float>(std::numeric_limits<int32_t>::min())) {
    return std::numeric_limits<int32_t>::min();
  }
  return static_cast<int32_t>(x);
}

// Z.a.b(x, a, k, base) = F(F(F(x - a) * k) + base)
inline float LerpB(float x, float a, float k, float base) {
  return FAdd(FMul(FSub(x, a), k), base);
}

inline float BitCastF32(uint32_t bits) {
  float out = 0.0f;
  std::memcpy(&out, &bits, sizeof(float));
  return out;
}

constexpr float kDegToRad = 3.14159265358979323846f / 180.0f;

}  // namespace

// ============================================================================
// UuFolderGeometry
// ============================================================================

int32_t UuFolderGeometry::DpToPx(float dp_val, float density) {
  // Report 26 §2: dp(x, d) = T(F(F(F(x) * F(d)) + 0.5f))
  return T32(FAdd(FMul(F32(dp_val), F32(density)), 0.5f));
}

float UuFolderGeometry::ComputeInitialRadiusI(int32_t min_src_a, int32_t max_src_b, int32_t rate) {
  const float delta = FDiv(F32(static_cast<float>(max_src_b - min_src_a)), 19.0f);
  const float term =
      FAdd(FMul(delta, F32(static_cast<float>(rate - 1))), F32(static_cast<float>(min_src_a)));
  return FDiv(term, 2.0f);
}

float UuFolderGeometry::ComputeEffectiveRateH(int32_t min_src_a, int32_t max_src_b, int32_t rate,
                                              float view_scale) {
  const float s = F32(view_scale);
  if (s == 1.0f) {
    return F32(static_cast<float>(rate));
  }
  const float delta = FDiv(F32(static_cast<float>(max_src_b - min_src_a)), 19.0f);
  const float init_i = ComputeInitialRadiusI(min_src_a, max_src_b, rate);
  const float scaled = FMul(FMul(init_i, s), 2.0f);
  const float raw = FAdd(FDiv(FSub(scaled, F32(static_cast<float>(min_src_a))), delta), 1.0f);
  const float raw_1000 = FMul(raw, 1000.0f);
  // Java Math.rint uses IEEE round-to-nearest-even in double precision!
  const double rounded = std::rint(static_cast<double>(raw_1000));
  return FDiv(F32(static_cast<float>(rounded)), 1000.0f);
}

int32_t UuFolderGeometry::ComputeCappedNPx(int32_t min_src_a, int32_t max_src_b, int32_t rate,
                                           float view_scale, int32_t lower_px_l,
                                           int32_t upper_px_u) {
  const float s_cap = std::min(F32(view_scale), 1.0f);
  const float h = ComputeEffectiveRateH(min_src_a, max_src_b, rate, s_cap);
  const float k_px = FDiv(F32(static_cast<float>(upper_px_u - lower_px_l)), 19.0f);
  return T32(LerpB(h, 1.0f, k_px, F32(static_cast<float>(lower_px_l))));
}

int32_t UuFolderGeometry::ComputeUncappedOPx(int32_t min_src_a, int32_t max_src_b, int32_t rate,
                                             float view_scale, int32_t lower_px_l,
                                             int32_t upper_px_u) {
  const float h = ComputeEffectiveRateH(min_src_a, max_src_b, rate, F32(view_scale));
  const float k_px = FDiv(F32(static_cast<float>(upper_px_u - lower_px_l)), 19.0f);
  return T32(LerpB(h, 1.0f, k_px, F32(static_cast<float>(lower_px_l))));
}

float UuFolderGeometry::ComputeInterpolatedFloatP(int32_t min_src_a, int32_t max_src_b,
                                                  int32_t rate, float view_scale, float low_val,
                                                  float high_val) {
  const float s_cap = std::min(F32(view_scale), 1.0f);
  const float h = ComputeEffectiveRateH(min_src_a, max_src_b, rate, s_cap);
  const float slope = FDiv(FSub(F32(high_val), F32(low_val)), 19.0f);
  return LerpB(h, 1.0f, slope, F32(low_val));
}

FolderWheelMetrics UuFolderGeometry::ComputeWheelMetrics(int32_t rate, float view_scale,
                                                         float density, int32_t slot_count_n) {
  // Wheel constants verified in Report 25 & 26 §6:
  // A=86, B=320, padding=4 -> L=dp(90), U=dp(324), shadow G=dp(5), H=0x3ea66666 (~0.325f)
  constexpr int32_t kWheelA = 86;
  constexpr int32_t kWheelB = 320;
  const int32_t l_px = DpToPx(90.0f, density);
  const int32_t u_px = DpToPx(324.0f, density);
  const int32_t g_px = DpToPx(5.0f, density);
  const float h_ratio = BitCastF32(0x3ea66666u);

  FolderWheelMetrics m;
  m.effective_rate_h = ComputeEffectiveRateH(kWheelA, kWheelB, rate, view_scale);
  m.capped_n_px = ComputeCappedNPx(kWheelA, kWheelB, rate, view_scale, l_px, u_px);
  m.uncapped_o_px = ComputeUncappedOPx(kWheelA, kWheelB, rate, view_scale, l_px, u_px);
  m.current_size_s_px = (m.uncapped_o_px % 2 == 0) ? m.uncapped_o_px : (m.uncapped_o_px + 1);
  m.outer_radius_i_px = (m.current_size_s_px / 2) - g_px;
  m.inner_radius_j_px = T32(FMul(F32(static_cast<float>(m.outer_radius_i_px)), h_ratio));
  m.icon_radius_k_px = T32(FMul(F32(static_cast<float>((m.capped_n_px / 2) - g_px)), h_ratio));

  const float kf = static_cast<float>(m.icon_radius_k_px);
  m.label_box_width_px = T32(FMul(kf, 1.6f));
  m.label_box_height_px = T32(FMul(kf, 1.2f));
  m.close_icon_size_px = (m.icon_radius_k_px * 39) / 36;
  m.title_icon_size_px = T32(FMul(kf, 1.4f));
  m.nominal_text_sp = ComputeInterpolatedFloatP(kWheelA, kWheelB, rate, view_scale, 10.0f, 28.0f);

  // Sector angles (UU Spec §11.5: 0 deg = right/3-o'clock, clockwise positive)
  const int32_t n = std::clamp(slot_count_n, 2, 6);
  const float sweep = 360.0f / static_cast<float>(n);
  // Fixed verified center angles from Report 27 §11.5:
  // 2: {270, 90}; 3: {270, 30, 150}; 4: {270, 0, 90, 180};
  // 5: {306, 18, 90, 162, 234}; 6: {270, 330, 30, 90, 150, 210}
  float first_center = 270.0f;
  if (n == 5) {
    first_center = 306.0f;
  }
  const float mid_r =
      static_cast<float>(m.inner_radius_j_px + m.outer_radius_i_px) * 0.5f;
  const float cx = static_cast<float>(m.current_size_s_px) * 0.5f;
  const float cy = static_cast<float>(m.current_size_s_px) * 0.5f;

  m.sectors.reserve(static_cast<std::size_t>(n));
  for (int32_t idx = 0; idx < n; ++idx) {
    float center_deg = std::fmod(first_center + static_cast<float>(idx) * sweep, 360.0f);
    if (center_deg < 0.0f) center_deg += 360.0f;
    float start_deg = center_deg - sweep * 0.5f;
    if (start_deg < 0.0f) start_deg += 360.0f;
    const float rad = center_deg * kDegToRad;
    FolderWheelSectorGeometry sec;
    sec.slot_index = idx;
    sec.start_angle_deg = start_deg;
    sec.sweep_angle_deg = sweep;
    sec.center_angle_deg = center_deg;
    sec.label_center_x_px = T32(cx + mid_r * std::cos(rad));
    sec.label_center_y_px = T32(cy + mid_r * std::sin(rad));
    m.sectors.push_back(sec);
  }
  return m;
}

FolderTableCellOffsets UuFolderGeometry::ComputeGridItemOffsets(int32_t columns_c,
                                                                int32_t adapter_count_m,
                                                                int32_t position_j,
                                                                int32_t gap_g_px) {
  FolderTableCellOffsets off;
  if (columns_c < 1 || adapter_count_m <= 0 || position_j < 0 || position_j >= adapter_count_m) {
    return off;
  }
  const int32_t col = position_j % columns_c;
  const int32_t row = position_j / columns_c;
  const int32_t total_rows = (adapter_count_m + columns_c - 1) / columns_c;

  // Vertical offsets (Report 26 §3 DEC:238-289): top=0 for row 0 else g/2; bottom=0 for last row else g/2
  off.top_px = (row == 0) ? 0 : (gap_g_px / 2);
  off.bottom_px = (row == total_rows - 1) ? 0 : (gap_g_px / 2);

  // Horizontal offsets (Report 26 §3 DEC:293-361)
  if (columns_c == 1) {
    off.left_px = 0;
    off.right_px = 0;
  } else {
    const int32_t int_prod = gap_g_px * (columns_c - 1);
    const float q = FDiv(FMul(F32(static_cast<float>(int_prod)), 1.0f),
                         F32(static_cast<float>(columns_c)));
    off.left_px = T32(FDiv(FMul(F32(static_cast<float>(col)), q),
                           F32(static_cast<float>(columns_c - 1))));
    off.right_px = T32(FSub(q, F32(static_cast<float>(off.left_px))));
  }
  return off;
}

FolderTableMetrics UuFolderGeometry::ComputeTableMetrics(int32_t rate, float view_scale,
                                                         float density, int32_t slot_count_n,
                                                         int32_t non_empty_count_k) {
  FolderTableMetrics tm;
  tm.slot_count_n = std::clamp(slot_count_n, 2, 10);
  tm.non_empty_count_k = std::clamp(non_empty_count_k, 0, tm.slot_count_n);
  tm.visual_cell_count_m =
      (tm.slot_count_n % 2 == 0) ? tm.slot_count_n : (tm.slot_count_n + 1);
  tm.row_count = tm.visual_cell_count_m / 2;

  const int32_t raw_dp1 = std::max(1, DpToPx(1.0f, density));
  tm.even_divider_g_px = (raw_dp1 % 2 == 0) ? raw_dp1 : (raw_dp1 + 1);
  tm.cell_width_px = DpToPx(64.0f, density);
  tm.cell_height_px = DpToPx(40.0f, density);

  // Collapsed anchor endpoints: dp32 .. dp108 (source A=32, B=108)
  const int32_t anchor_l = DpToPx(32.0f, density);
  const int32_t anchor_u = DpToPx(108.0f, density);
  tm.anchor_size_px = ComputeUncappedOPx(32, 108, rate, view_scale, anchor_l, anchor_u);

  tm.cell_offsets.reserve(static_cast<std::size_t>(tm.visual_cell_count_m));
  for (int32_t j = 0; j < tm.visual_cell_count_m; ++j) {
    auto cell = ComputeGridItemOffsets(2, tm.visual_cell_count_m, j, tm.even_divider_g_px);
    cell.is_visual_padding_cell = (j >= tm.slot_count_n);
    tm.cell_offsets.push_back(cell);
  }
  return tm;
}

// ============================================================================
// FolderEditorModel
// ============================================================================

FolderEditorModel::FolderEditorModel(FolderKind kind) : kind_(kind) {}

bool FolderEditorModel::IsWidgetEligibleCandidate(std::string_view widget_type) {
  // Standard single/combination/scroll/macro keys can enter folders; joysticks & nested folders cannot
  return widget_type == "single_key" || widget_type == "combination_key" ||
         widget_type == "directional_mouse_scroll" || widget_type == "oneway_mouse_scroll" ||
         widget_type == "macro_key";
}

bool FolderEditorModel::ToggleInitialCandidate(int32_t widget_id, std::string_view label,
                                               std::string_view display_name) {
  auto it = std::find_if(initial_candidates_.begin(), initial_candidates_.end(),
                         [widget_id](const CandidateSeed& c) { return c.widget_id == widget_id; });
  if (it != initial_candidates_.end()) {
    initial_candidates_.erase(it);
    return true;
  }
  // UU Spec §11.2: 7th wheel candidate or 11th table candidate is rejected!
  if (static_cast<int32_t>(initial_candidates_.size()) >= MaxSlots()) {
    return false;
  }
  initial_candidates_.push_back(
      {widget_id, std::string(label),
       display_name.empty() ? std::string(label) : std::string(display_name)});
  return true;
}

bool FolderEditorModel::CanEnterArrangementPage() const {
  const auto n = static_cast<int32_t>(initial_candidates_.size());
  return n >= MinSlots() && n <= MaxSlots();
}

void FolderEditorModel::EnterArrangementFromInitialSelection() {
  if (!CanEnterArrangementPage()) return;
  slots_.clear();
  for (const auto& c : initial_candidates_) {
    slots_.push_back({false, c.widget_id, c.label, c.display_name});
  }
  selected_slot_.reset();
}

void FolderEditorModel::LoadExistingSlots(const std::vector<FolderSlotEntry>& slots) {
  slots_ = slots;
  while (static_cast<int32_t>(slots_.size()) < MinSlots()) {
    slots_.push_back(FolderSlotEntry{});
  }
  if (static_cast<int32_t>(slots_.size()) > MaxSlots()) {
    slots_.resize(static_cast<std::size_t>(MaxSlots()));
  }
  selected_slot_.reset();
}

int32_t FolderEditorModel::NonEmptyKeyCountK() const {
  int32_t k = 0;
  for (const auto& s : slots_) {
    if (!s.is_empty) ++k;
  }
  return k;
}

int32_t FolderEditorModel::VisualCellCountM() const {
  const int32_t n = SlotCountN();
  if (kind_ == FolderKind::Table) {
    return (n % 2 == 0) ? n : (n + 1);
  }
  return n;
}

void FolderEditorModel::SelectSlot(std::optional<std::size_t> slot_index) {
  if (!slot_index.has_value() || *slot_index >= slots_.size()) {
    selected_slot_.reset();
    return;
  }
  selected_slot_ = slot_index;
}

bool FolderEditorModel::CanAddSlot() const {
  return selected_slot_.has_value() && SlotCountN() < MaxSlots();
}

bool FolderEditorModel::CanDeleteSelectedSlot() const {
  // UU Spec §11.2: Delete Slot checks N > 2 (NOT K > 2!)
  return selected_slot_.has_value() && SlotCountN() > MinSlots();
}

bool FolderEditorModel::CanRemoveKeyFromSelectedSlot() const {
  // UU Spec §11.2: Remove Key checks K > 2 and requires an occupied slot!
  return selected_slot_.has_value() && *selected_slot_ < slots_.size() &&
         !slots_[*selected_slot_].is_empty && NonEmptyKeyCountK() > 2;
}

bool FolderEditorModel::IsKeyAlreadyUsed(int32_t widget_id, std::string_view label) const {
  for (const auto& s : slots_) {
    if (s.is_empty) continue;
    if ((widget_id >= 0 && s.child_widget_id == widget_id) ||
        (!label.empty() && s.label == label)) {
      return true;
    }
  }
  return false;
}

bool FolderEditorModel::AddEmptySlotAfterSelected(std::string* out_toast) {
  if (!CanAddSlot()) return false;
  const std::size_t insert_idx = *selected_slot_ + 1;
  FolderSlotEntry empty_slot;
  empty_slot.is_empty = true;
  slots_.insert(slots_.begin() + static_cast<std::ptrdiff_t>(insert_idx), empty_slot);
  selected_slot_ = insert_idx;  // UU Spec §11.2: newly inserted empty slot becomes selected
  if (out_toast) *out_toast = "栏位已添加";
  return true;
}

bool FolderEditorModel::DeleteSelectedSlot(std::string* out_toast) {
  if (!CanDeleteSelectedSlot()) return false;
  slots_.erase(slots_.begin() + static_cast<std::ptrdiff_t>(*selected_slot_));
  selected_slot_.reset();  // UU Spec §11.2: Delete slot clears selection
  if (out_toast) *out_toast = "栏位已移除";
  return true;
}

bool FolderEditorModel::RemoveKeyInSelectedSlot() {
  if (!CanRemoveKeyFromSelectedSlot()) return false;
  auto& target = slots_[*selected_slot_];
  target.is_empty = true;
  target.child_widget_id = -1;
  target.label.clear();
  target.display_name.clear();
  return true;
}

bool FolderEditorModel::AssignOrReplaceKeyInSelectedSlot(int32_t widget_id, std::string_view label,
                                                         std::string_view display_name) {
  if (!selected_slot_.has_value() || *selected_slot_ >= slots_.size()) return false;
  if (IsKeyAlreadyUsed(widget_id, label)) return false;
  auto& target = slots_[*selected_slot_];
  target.is_empty = false;
  target.child_widget_id = widget_id;
  target.label = std::string(label);
  target.display_name = display_name.empty() ? std::string(label) : std::string(display_name);
  return true;
}

}  // namespace crossdesk::uu
