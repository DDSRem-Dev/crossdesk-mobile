#ifndef CROSSDESK_DESKTOP_TERMINAL_PIXEL_RENDERER_H_
#define CROSSDESK_DESKTOP_TERMINAL_PIXEL_RENDERER_H_

#include "features/terminal/terminal_glyph_atlas.h"

#include <slint.h>
#include <ssh_terminal/vt_engine.h>

#include <cstdint>
#include <string>
#include <vector>

namespace crossdesk::terminal_ui {

struct TerminalRenderOptions {
  bool light_canvas = false;
  bool focused = true;
  bool cursor_dim = false;

  bool has_selection = false;
  int sel_start_row = 0;
  int sel_start_col = 0;
  int sel_end_row = 0;
  int sel_end_col = 0;

  bool has_hover_url = false;
  int hover_url_row = -1;
  int hover_url_start_col = 0;
  int hover_url_end_col = -1;

  std::string ime_preedit;
};

// Renders a VtGridSnapshot directly into a HiDPI slint::Image pixel buffer
// with real font cell metrics, pixel-aligned box-drawing vectors, dirty-row
// incremental repainting, selection contrast, cursor shapes, hover URLs,
// and inline IME preedit preview.
class TerminalPixelRenderer {
 public:
  static constexpr float kStagePaddingLogical = 12.0f;

  TerminalPixelRenderer() = default;

  // Ensures font atlas is configured for logical font_size_px and display scale_factor.
  // Returns true if cell metrics changed.
  bool ConfigureFont(int font_size_px, float scale_factor);

  // Logical cell dimensions derived directly from real native font metrics.
  float LogicalCellWidth() const;
  float LogicalCellHeight() const;
  float ScaleFactor() const { return scale_factor_; }
  TerminalCellMetrics PhysicalMetrics() const { return atlas_.Metrics(); }

  // Computes (cols, rows) that fit cleanly inside logical viewport (w, h).
  void ComputeGridDimensions(int logical_w, int logical_h, int& cols_out, int& rows_out) const;

  // Converts logical pointer coordinates inside stage into clamped (row, col).
  void CellFromLogicalPixel(float px, float py, int cols, int rows,
                            int& row_out, int& col_out) const;

  // Renders the terminal grid into a HiDPI slint::Image. Uses per-row content
  // hashes to repaint only modified rows when buffer geometry & theme match.
  slint::Image Render(const ssh_term::VtGridSnapshot& snap,
                      int logical_w, int logical_h,
                      float scale_factor,
                      const TerminalRenderOptions& opts,
                      bool force_full_repaint = false);

  void InvalidateCache();

 private:
  void FillRect(int x0, int y0, int w, int h, uint32_t argb);
  void BlendRect(int x0, int y0, int w, int h, uint32_t argb);
  void DrawGlyph(int cell_x, int cell_y, const RasterizedGlyph& glyph,
                 uint32_t fg_argb, uint8_t alpha_scale);
  bool TryDrawBoxOrBlock(uint32_t cp, int cell_x, int cell_y, int cell_w, int cell_h,
                         uint32_t fg_argb);

  TerminalGlyphAtlas atlas_;
  float scale_factor_ = 1.0f;

  int buf_w_ = 0;
  int buf_h_ = 0;
  int cached_cols_ = 0;
  int cached_rows_ = 0;
  bool cached_light_ = false;
  std::vector<slint::Rgba8Pixel> backbuffer_;
  std::vector<uint64_t> row_hashes_;
};

}  // namespace crossdesk::terminal_ui

#endif  // CROSSDESK_DESKTOP_TERMINAL_PIXEL_RENDERER_H_
