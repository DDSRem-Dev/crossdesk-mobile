#include "features/terminal/terminal_pixel_renderer.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace crossdesk::terminal_ui {

namespace {

constexpr uint32_t kDarkDefaultBg = 0xFF111214u;
constexpr uint32_t kDarkDefaultFg = 0xFFECEDEFu;
constexpr uint32_t kLightDefaultBg = 0xFFFFFFFFu;
constexpr uint32_t kLightDefaultFg = 0xFF1C2940u;
constexpr uint32_t kDarkSelBg = 0xFF2855A8u;
constexpr uint32_t kLightSelBg = 0xFFC7DCFFu;
constexpr uint32_t kAccentBlue = 0xFF3B7BF2u;
constexpr uint32_t kLightAccentBlue = 0xFF2563EBu;

inline slint::Rgba8Pixel PixelFromArgb(uint32_t argb) {
  return slint::Rgba8Pixel{
      static_cast<uint8_t>((argb >> 16) & 0xFFu),
      static_cast<uint8_t>((argb >> 8) & 0xFFu),
      static_cast<uint8_t>(argb & 0xFFu),
      static_cast<uint8_t>((argb >> 24) & 0xFFu),
  };
}

inline int RelativeLuma(uint32_t argb) {
  const int r = static_cast<int>((argb >> 16) & 0xFFu);
  const int g = static_cast<int>((argb >> 8) & 0xFFu);
  const int b = static_cast<int>(argb & 0xFFu);
  return (r * 299 + g * 587 + b * 114) / 1000;
}

inline void HashMix(uint64_t& h, uint64_t v) {
  h ^= v;
  h *= 1099511628211ULL;
}

inline void BlendPixel(slint::Rgba8Pixel& dst, uint8_t sr, uint8_t sg, uint8_t sb, uint8_t sa) {
  if (sa == 0) return;
  if (sa == 255) {
    dst.r = sr;
    dst.g = sg;
    dst.b = sb;
    dst.a = 255;
    return;
  }
  const uint32_t a = sa;
  const uint32_t inv = 255u - a;
  dst.r = static_cast<uint8_t>((sr * a + dst.r * inv + 127u) / 255u);
  dst.g = static_cast<uint8_t>((sg * a + dst.g * inv + 127u) / 255u);
  dst.b = static_cast<uint8_t>((sb * a + dst.b * inv + 127u) / 255u);
  dst.a = 255;
}

inline void BlendPremulPixel(slint::Rgba8Pixel& dst, uint8_t pr, uint8_t pg, uint8_t pb,
                             uint8_t pa) {
  if (pa == 0) return;
  const uint32_t inv = 255u - pa;
  dst.r = static_cast<uint8_t>(std::min<uint32_t>(255u, pr + (dst.r * inv + 127u) / 255u));
  dst.g = static_cast<uint8_t>(std::min<uint32_t>(255u, pg + (dst.g * inv + 127u) / 255u));
  dst.b = static_cast<uint8_t>(std::min<uint32_t>(255u, pb + (dst.b * inv + 127u) / 255u));
  dst.a = 255;
}

// Decodes UTF-8 string into individual Unicode scalar values (for IME preedit preview).
std::vector<std::string> SplitUtf8Clusters(const std::string& utf8) {
  std::vector<std::string> out;
  std::size_t i = 0;
  while (i < utf8.size()) {
    const uint8_t b = static_cast<uint8_t>(utf8[i]);
    std::size_t len = 1;
    if ((b & 0xE0u) == 0xC0u) len = 2;
    else if ((b & 0xF0u) == 0xE0u) len = 3;
    else if ((b & 0xF8u) == 0xF0u) len = 4;
    if (i + len > utf8.size()) len = 1;
    out.emplace_back(utf8.substr(i, len));
    i += len;
  }
  return out;
}

uint8_t EstimateClusterWidth(const std::string& cluster) {
  if (cluster.empty()) return 1;
  const uint8_t b0 = static_cast<uint8_t>(cluster[0]);
  if (b0 < 0x80u) return 1;
  uint32_t cp = 0;
  if ((b0 & 0xF0u) == 0xE0u && cluster.size() >= 3) {
    cp = ((b0 & 0x0Fu) << 12) | ((static_cast<uint8_t>(cluster[1]) & 0x3Fu) << 6) |
         (static_cast<uint8_t>(cluster[2]) & 0x3Fu);
  } else if ((b0 & 0xF8u) == 0xF0u && cluster.size() >= 4) {
    cp = ((b0 & 0x07u) << 18) | ((static_cast<uint8_t>(cluster[1]) & 0x3Fu) << 12) |
         ((static_cast<uint8_t>(cluster[2]) & 0x3Fu) << 6) |
         (static_cast<uint8_t>(cluster[3]) & 0x3Fu);
  }
  if ((cp >= 0x1100u && cp <= 0x115Fu) || (cp >= 0x2E80u && cp <= 0xA4CFu) ||
      (cp >= 0xAC00u && cp <= 0xD7A3u) || (cp >= 0xF900u && cp <= 0xFAFFu) ||
      (cp >= 0xFE10u && cp <= 0xFE6Fu) || (cp >= 0xFF00u && cp <= 0xFF60u) ||
      (cp >= 0x20000u && cp <= 0x3FFFDu)) {
    return 2;
  }
  return 1;
}

}  // namespace

bool TerminalPixelRenderer::ConfigureFont(int font_size_px, float scale_factor) {
  scale_factor_ = std::clamp(scale_factor, 0.75f, 4.0f);
  const bool changed = atlas_.Configure(font_size_px, scale_factor_);
  if (changed) InvalidateCache();
  return changed;
}

float TerminalPixelRenderer::LogicalCellWidth() const {
  return std::max(4.0f, static_cast<float>(atlas_.Metrics().cell_w) / scale_factor_);
}

float TerminalPixelRenderer::LogicalCellHeight() const {
  return std::max(8.0f, static_cast<float>(atlas_.Metrics().cell_h) / scale_factor_);
}

void TerminalPixelRenderer::ComputeGridDimensions(int logical_w, int logical_h,
                                                  int& cols_out, int& rows_out) const {
  const float cw = LogicalCellWidth();
  const float ch = LogicalCellHeight();
  const float usable_w = std::max(1.0f, static_cast<float>(logical_w) - kStagePaddingLogical * 2.0f - 8.0f);
  const float usable_h = std::max(1.0f, static_cast<float>(logical_h) - kStagePaddingLogical * 2.0f);
  cols_out = std::clamp(static_cast<int>(std::floor(usable_w / cw)), 24, 280);
  rows_out = std::clamp(static_cast<int>(std::floor(usable_h / ch)), 6, 120);
}

void TerminalPixelRenderer::CellFromLogicalPixel(float px, float py, int cols, int rows,
                                                 int& row_out, int& col_out) const {
  const float cw = LogicalCellWidth();
  const float ch = LogicalCellHeight();
  const int col = static_cast<int>(std::floor((px - kStagePaddingLogical) / cw));
  const int row = static_cast<int>(std::floor((py - kStagePaddingLogical) / ch));
  row_out = std::clamp(row, 0, std::max(0, rows - 1));
  col_out = std::clamp(col, 0, std::max(0, cols - 1));
}

void TerminalPixelRenderer::InvalidateCache() {
  row_hashes_.clear();
}

void TerminalPixelRenderer::FillRect(int x0, int y0, int w, int h, uint32_t argb) {
  if (w <= 0 || h <= 0) return;
  const int cx0 = std::clamp(x0, 0, buf_w_);
  const int cy0 = std::clamp(y0, 0, buf_h_);
  const int cx1 = std::clamp(x0 + w, 0, buf_w_);
  const int cy1 = std::clamp(y0 + h, 0, buf_h_);
  if (cx0 >= cx1 || cy0 >= cy1) return;
  const slint::Rgba8Pixel px = PixelFromArgb(argb | 0xFF000000u);
  for (int y = cy0; y < cy1; ++y) {
    slint::Rgba8Pixel* row = backbuffer_.data() + static_cast<std::size_t>(y) * static_cast<std::size_t>(buf_w_);
    std::fill(row + cx0, row + cx1, px);
  }
}

void TerminalPixelRenderer::BlendRect(int x0, int y0, int w, int h, uint32_t argb) {
  if (w <= 0 || h <= 0) return;
  const uint8_t a = static_cast<uint8_t>((argb >> 24) & 0xFFu);
  if (a == 0) return;
  if (a == 255) {
    FillRect(x0, y0, w, h, argb);
    return;
  }
  const int cx0 = std::clamp(x0, 0, buf_w_);
  const int cy0 = std::clamp(y0, 0, buf_h_);
  const int cx1 = std::clamp(x0 + w, 0, buf_w_);
  const int cy1 = std::clamp(y0 + h, 0, buf_h_);
  if (cx0 >= cx1 || cy0 >= cy1) return;
  const uint8_t sr = static_cast<uint8_t>((argb >> 16) & 0xFFu);
  const uint8_t sg = static_cast<uint8_t>((argb >> 8) & 0xFFu);
  const uint8_t sb = static_cast<uint8_t>(argb & 0xFFu);
  for (int y = cy0; y < cy1; ++y) {
    slint::Rgba8Pixel* row = backbuffer_.data() + static_cast<std::size_t>(y) * static_cast<std::size_t>(buf_w_);
    for (int x = cx0; x < cx1; ++x) {
      BlendPixel(row[x], sr, sg, sb, a);
    }
  }
}

void TerminalPixelRenderer::DrawGlyph(int cell_x, int cell_y, const RasterizedGlyph& glyph,
                                      uint32_t fg_argb, uint8_t alpha_scale) {
  if (glyph.width <= 0 || glyph.height <= 0 || glyph.pixels.empty()) return;
  const TerminalCellMetrics m = atlas_.Metrics();
  const int gx0 = cell_x + glyph.bearing_x;
  const int gy0 = cell_y + m.baseline_y - glyph.bearing_y;

  const int x_start = std::max(0, -gx0);
  const int y_start = std::max(0, -gy0);
  const int x_end = std::min(glyph.width, buf_w_ - gx0);
  const int y_end = std::min(glyph.height, buf_h_ - gy0);
  if (x_start >= x_end || y_start >= y_end) return;

  if (glyph.is_color) {
    for (int sy = y_start; sy < y_end; ++sy) {
      slint::Rgba8Pixel* dst =
          backbuffer_.data() + static_cast<std::size_t>(gy0 + sy) * static_cast<std::size_t>(buf_w_);
      const uint8_t* src =
          glyph.pixels.data() + static_cast<std::size_t>(sy) * static_cast<std::size_t>(glyph.width) * 4u;
      for (int sx = x_start; sx < x_end; ++sx) {
        const std::size_t off = static_cast<std::size_t>(sx) * 4u;
        BlendPremulPixel(dst[gx0 + sx], src[off + 0], src[off + 1], src[off + 2], src[off + 3]);
      }
    }
    return;
  }

  const uint8_t sr = static_cast<uint8_t>((fg_argb >> 16) & 0xFFu);
  const uint8_t sg = static_cast<uint8_t>((fg_argb >> 8) & 0xFFu);
  const uint8_t sb = static_cast<uint8_t>(fg_argb & 0xFFu);
  for (int sy = y_start; sy < y_end; ++sy) {
    slint::Rgba8Pixel* dst =
        backbuffer_.data() + static_cast<std::size_t>(gy0 + sy) * static_cast<std::size_t>(buf_w_);
    const uint8_t* src =
        glyph.pixels.data() + static_cast<std::size_t>(sy) * static_cast<std::size_t>(glyph.width);
    for (int sx = x_start; sx < x_end; ++sx) {
      uint8_t cov = src[sx];
      if (cov == 0) continue;
      if (alpha_scale < 255) {
        cov = static_cast<uint8_t>((static_cast<uint32_t>(cov) * alpha_scale + 127u) / 255u);
      }
      BlendPixel(dst[gx0 + sx], sr, sg, sb, cov);
    }
  }
}

bool TerminalPixelRenderer::TryDrawBoxOrBlock(uint32_t cp, int cx, int cy, int cw, int ch,
                                              uint32_t fg_argb) {
  // Block Elements U+2580..U+259F (progress bars, TUI charts, btop/htop)
  if (cp >= 0x2580u && cp <= 0x259Fu) {
    if (cp == 0x2580u) { FillRect(cx, cy, cw, ch / 2, fg_argb); return true; }  // ▀
    if (cp >= 0x2581u && cp <= 0x2588u) {  // ▁..█
      const int eighths = static_cast<int>(cp - 0x2580u);
      const int bh = (eighths == 8) ? ch : std::max(1, (ch * eighths + 4) / 8);
      FillRect(cx, cy + ch - bh, cw, bh, fg_argb);
      return true;
    }
    if (cp >= 0x2589u && cp <= 0x258Fu) {  // ▉..▏
      const int eighths = 8 - static_cast<int>(cp - 0x2588u);
      const int bw = std::max(1, (cw * eighths + 4) / 8);
      FillRect(cx, cy, bw, ch, fg_argb);
      return true;
    }
    if (cp == 0x2590u) { FillRect(cx + cw / 2, cy, cw - cw / 2, ch, fg_argb); return true; }  // ▐
    if (cp == 0x2591u) { BlendRect(cx, cy, cw, ch, (fg_argb & 0x00FFFFFFu) | 0x40000000u); return true; }  // ░
    if (cp == 0x2592u) { BlendRect(cx, cy, cw, ch, (fg_argb & 0x00FFFFFFu) | 0x80000000u); return true; }  // ▒
    if (cp == 0x2593u) { BlendRect(cx, cy, cw, ch, (fg_argb & 0x00FFFFFFu) | 0xC0000000u); return true; }  // ▓
    if (cp == 0x2594u) { FillRect(cx, cy, cw, std::max(1, (ch + 4) / 8), fg_argb); return true; }  // ▔
    if (cp == 0x2595u) {
      const int bw = std::max(1, (cw + 4) / 8);
      FillRect(cx + cw - bw, cy, bw, ch, fg_argb);
      return true;
    }
    return false;
  }

  // Common Box Drawing U+2500..U+257F (pixel-exact TUI frames: tmux, vim, lazygit, Claude Code)
  if (cp < 0x2500u || cp > 0x257Fu) return false;
  const int t1 = std::max(1, static_cast<int>(std::round(scale_factor_)));
  const int t2 = std::max(2, static_cast<int>(std::round(scale_factor_ * 2.0f)));
  const int mx = cx + (cw - t1) / 2;
  const int my = cy + (ch - t1) / 2;

  auto h_left = [&](int t) { FillRect(cx, cy + (ch - t) / 2, mx - cx + t, t, fg_argb); };
  auto h_right = [&](int t) { FillRect(mx, cy + (ch - t) / 2, cx + cw - mx, t, fg_argb); };
  auto v_up = [&](int t) { FillRect(cx + (cw - t) / 2, cy, t, my - cy + t, fg_argb); };
  auto v_down = [&](int t) { FillRect(cx + (cw - t) / 2, my, t, cy + ch - my, fg_argb); };

  switch (cp) {
    case 0x2500u: FillRect(cx, my, cw, t1, fg_argb); return true;  // ─
    case 0x2501u: FillRect(cx, cy + (ch - t2) / 2, cw, t2, fg_argb); return true;  // ━
    case 0x2502u: FillRect(mx, cy, t1, ch, fg_argb); return true;  // │
    case 0x2503u: FillRect(cx + (cw - t2) / 2, cy, t2, ch, fg_argb); return true;  // ┃
    case 0x250Cu: case 0x256Du: h_right(t1); v_down(t1); return true;  // ┌ ╭
    case 0x250Fu: h_right(t2); v_down(t2); return true;  // ┏
    case 0x2510u: case 0x256Eu: h_left(t1); v_down(t1); return true;  // ┐ ╮
    case 0x2513u: h_left(t2); v_down(t2); return true;  // ┓
    case 0x2514u: case 0x2570u: h_right(t1); v_up(t1); return true;  // └ ╰
    case 0x2517u: h_right(t2); v_up(t2); return true;  // ┗
    case 0x2518u: case 0x256Fu: h_left(t1); v_up(t1); return true;  // ┘ ╯
    case 0x251Bu: h_left(t2); v_up(t2); return true;  // ┛
    case 0x251Cu: v_up(t1); v_down(t1); h_right(t1); return true;  // ├
    case 0x2523u: v_up(t2); v_down(t2); h_right(t2); return true;  // ┣
    case 0x2524u: v_up(t1); v_down(t1); h_left(t1); return true;  // ┤
    case 0x252Bu: v_up(t2); v_down(t2); h_left(t2); return true;  // ┫
    case 0x252Cu: h_left(t1); h_right(t1); v_down(t1); return true;  // ┬
    case 0x2533u: h_left(t2); h_right(t2); v_down(t2); return true;  // ┳
    case 0x2534u: h_left(t1); h_right(t1); v_up(t1); return true;  // ┴
    case 0x253Bu: h_left(t2); h_right(t2); v_up(t2); return true;  // ┻
    case 0x253Cu: h_left(t1); h_right(t1); v_up(t1); v_down(t1); return true;  // ┼
    case 0x254Bu: h_left(t2); h_right(t2); v_up(t2); v_down(t2); return true;  // ╋
    case 0x2550u:  // ═
      FillRect(cx, my - t1, cw, t1, fg_argb);
      FillRect(cx, my + t1, cw, t1, fg_argb);
      return true;
    case 0x2551u:  // ║
      FillRect(mx - t1, cy, t1, ch, fg_argb);
      FillRect(mx + t1, cy, t1, ch, fg_argb);
      return true;
    case 0x2574u: h_left(t1); return true;   // ╴
    case 0x2575u: v_up(t1); return true;     // ╵
    case 0x2576u: h_right(t1); return true;  // ╶
    case 0x2577u: v_down(t1); return true;   // ╷
    case 0x2578u: h_left(t2); return true;   // ╸
    case 0x2579u: v_up(t2); return true;     // ╹
    case 0x257Au: h_right(t2); return true;  // ╺
    case 0x257Bu: v_down(t2); return true;   // ╻
    default:
      return false;
  }
}

slint::Image TerminalPixelRenderer::Render(const ssh_term::VtGridSnapshot& snap,
                                           int logical_w, int logical_h,
                                           float scale_factor,
                                           const TerminalRenderOptions& opts,
                                           bool force_full_repaint) {
  scale_factor_ = std::clamp(scale_factor, 0.75f, 4.0f);
  const int phys_w = std::max(1, static_cast<int>(std::round(static_cast<float>(logical_w) * scale_factor_)));
  const int phys_h = std::max(1, static_cast<int>(std::round(static_cast<float>(logical_h) * scale_factor_)));

  const uint32_t default_bg = opts.light_canvas ? kLightDefaultBg : kDarkDefaultBg;
  const uint32_t default_fg = opts.light_canvas ? kLightDefaultFg : kDarkDefaultFg;
  const uint32_t sel_bg = opts.light_canvas ? kLightSelBg : kDarkSelBg;
  const uint32_t accent = opts.light_canvas ? kLightAccentBlue : kAccentBlue;

  const bool layout_changed = (phys_w != buf_w_ || phys_h != buf_h_ ||
                               snap.cols != cached_cols_ || snap.rows != cached_rows_ ||
                               opts.light_canvas != cached_light_ ||
                               static_cast<int>(row_hashes_.size()) != snap.rows);
  if (layout_changed || force_full_repaint) {
    buf_w_ = phys_w;
    buf_h_ = phys_h;
    cached_cols_ = snap.cols;
    cached_rows_ = snap.rows;
    cached_light_ = opts.light_canvas;
    backbuffer_.assign(static_cast<std::size_t>(buf_w_) * static_cast<std::size_t>(buf_h_),
                       PixelFromArgb(default_bg));
    row_hashes_.assign(static_cast<std::size_t>(std::max(0, snap.rows)), 0ULL);
  }

  const TerminalCellMetrics m = atlas_.Metrics();
  const int pad_px = static_cast<int>(std::round(kStagePaddingLogical * scale_factor_));
  const int line_thickness = std::max(1, static_cast<int>(std::round(scale_factor_)));
  const int thick_cursor = std::max(2, static_cast<int>(std::round(2.0f * scale_factor_)));

  int sr0 = opts.sel_start_row, sc0 = opts.sel_start_col;
  int sr1 = opts.sel_end_row, sc1 = opts.sel_end_col;
  if (opts.has_selection && (sr0 > sr1 || (sr0 == sr1 && sc0 > sc1))) {
    std::swap(sr0, sr1);
    std::swap(sc0, sc1);
  }

  const bool cursor_active = snap.cursor_visible && snap.scroll_offset == 0;
  const int cursor_row = cursor_active ? snap.cursor_row : -1;
  const int cursor_col = cursor_active ? snap.cursor_col : -1;
  // Normalize cursor_shape: VtEngine emits 1=Block, 2=Underline, 3=Bar (fixes off-by-one bug!).
  const int cursor_shape = std::clamp(snap.cursor_shape, 1, 3);

  for (int r = 0; r < snap.rows; ++r) {
    const int row_y = pad_px + r * m.cell_h;
    if (row_y >= buf_h_) break;

    const int row_base = r * snap.cols;
    if (row_base + snap.cols > static_cast<int>(snap.cells.size())) break;

    // Compute per-row hash so untouched rows cost ~0.002ms.
    uint64_t rh = 14695981039346656037ULL;
    HashMix(rh, static_cast<uint64_t>(opts.light_canvas ? 1 : 0));
    if (r == cursor_row) {
      HashMix(rh, static_cast<uint64_t>(cursor_col + 1));
      HashMix(rh, static_cast<uint64_t>(cursor_shape));
      HashMix(rh, static_cast<uint64_t>((opts.focused ? 2 : 0) | (opts.cursor_dim ? 1 : 0)));
      if (!opts.ime_preedit.empty()) {
        HashMix(rh, std::hash<std::string>{}(opts.ime_preedit));
      }
    }
    if (opts.has_selection && r >= sr0 && r <= sr1) {
      HashMix(rh, 0x5E1EC7ULL);
      HashMix(rh, static_cast<uint64_t>(r == sr0 ? sc0 : 0));
      HashMix(rh, static_cast<uint64_t>(r == sr1 ? sc1 : snap.cols - 1));
    }
    if (opts.has_hover_url && r == opts.hover_url_row) {
      HashMix(rh, 0x00010A7EULL);
      HashMix(rh, static_cast<uint64_t>(opts.hover_url_start_col));
      HashMix(rh, static_cast<uint64_t>(opts.hover_url_end_col));
    }
    for (int c = 0; c < snap.cols; ++c) {
      const auto& cell = snap.cells[static_cast<std::size_t>(row_base + c)];
      HashMix(rh, cell.codepoint);
      HashMix(rh, (static_cast<uint64_t>(cell.fg_argb) << 32) | cell.bg_argb);
      HashMix(rh, (static_cast<uint64_t>(cell.attrs) << 8) | cell.width);
    }

    if (!layout_changed && !force_full_repaint && row_hashes_[static_cast<std::size_t>(r)] == rh) {
      continue;
    }
    row_hashes_[static_cast<std::size_t>(r)] = rh;

    // Clear full row band (including side margins) to default background
    FillRect(0, row_y, buf_w_, m.cell_h, default_bg);

    for (int c = 0; c < snap.cols; ++c) {
      const auto& cell = snap.cells[static_cast<std::size_t>(row_base + c)];
      if (cell.width == 0) continue;

      const int w_cols = std::max<int>(1, cell.width);
      const int cell_x = pad_px + c * m.cell_w;
      const int span_w = m.cell_w * w_cols;
      if (cell_x >= buf_w_) break;

      const bool reverse = (cell.attrs & ssh_term::kAttrReverse) != 0;
      const bool bold = (cell.attrs & ssh_term::kAttrBold) != 0;
      const bool italic = (cell.attrs & ssh_term::kAttrItalic) != 0;
      const bool underline = (cell.attrs & ssh_term::kAttrUnderline) != 0;
      const bool strike = (cell.attrs & ssh_term::kAttrStrike) != 0;
      const bool dim = (cell.attrs & ssh_term::kAttrFaint) != 0;

      uint32_t fg = (cell.fg_argb == 0 || cell.fg_argb == ssh_term::VtEngine::kDefaultFgArgb)
                        ? default_fg
                        : cell.fg_argb;
      uint32_t bg = cell.bg_argb;
      if (reverse) {
        const uint32_t tmp = fg;
        fg = (bg != 0) ? bg : default_bg;
        bg = tmp;
      }

      const bool selected = opts.has_selection && r >= sr0 && r <= sr1 &&
                            (r > sr0 || c >= sc0) && (r < sr1 || c <= sc1);
      if (selected) {
        bg = sel_bg;
        // Guarantee readable foreground contrast inside selection highlight.
        if (opts.light_canvas && RelativeLuma(fg) > 150) fg = kLightDefaultFg;
        else if (!opts.light_canvas && RelativeLuma(fg) < 110) fg = kDarkDefaultFg;
      }

      const bool hovered_url = opts.has_hover_url && r == opts.hover_url_row &&
                               c >= opts.hover_url_start_col && c <= opts.hover_url_end_col;
      if (hovered_url) {
        fg = accent;
      }

      if (bg != 0 && bg != default_bg) {
        FillRect(cell_x, row_y, span_w, m.cell_h, bg);
      }

      const bool is_cursor = (r == cursor_row && c == cursor_col);
      if (is_cursor && cursor_shape == 1) {
        if (opts.focused) {
          const uint8_t cur_a = opts.cursor_dim ? 108u : 238u;
          BlendRect(cell_x, row_y, span_w, m.cell_h, (accent & 0x00FFFFFFu) | (static_cast<uint32_t>(cur_a) << 24));
          if (!opts.cursor_dim) {
            fg = 0xFFFFFFFFu;
          }
        } else {
          // Unfocused hollow outline block cursor
          FillRect(cell_x, row_y, span_w, line_thickness, accent);
          FillRect(cell_x, row_y + m.cell_h - line_thickness, span_w, line_thickness, accent);
          FillRect(cell_x, row_y, line_thickness, m.cell_h, accent);
          FillRect(cell_x + span_w - line_thickness, row_y, line_thickness, m.cell_h, accent);
        }
      }

      if (cell.codepoint > 0x20u && !cell.utf8.empty()) {
        if (!TryDrawBoxOrBlock(cell.codepoint, cell_x, row_y, span_w, m.cell_h, fg)) {
          if (const RasterizedGlyph* g = atlas_.GetGlyph(cell.utf8, bold, italic, cell.width)) {
            DrawGlyph(cell_x, row_y, *g, fg, dim ? 155u : 255u);
          }
        }
      }

      if (underline || hovered_url) {
        const int uy = std::min(row_y + m.cell_h - line_thickness, row_y + m.baseline_y + line_thickness * 2);
        FillRect(cell_x, uy, span_w, line_thickness, fg);
      }
      if (strike) {
        const int sy = row_y + (m.cell_h / 2);
        FillRect(cell_x, sy, span_w, line_thickness, fg);
      }

      if (is_cursor && cursor_shape == 2) {
        const uint8_t cur_a = opts.focused ? (opts.cursor_dim ? 90u : 245u) : 165u;
        BlendRect(cell_x, row_y + m.cell_h - thick_cursor, span_w, thick_cursor,
                  (accent & 0x00FFFFFFu) | (static_cast<uint32_t>(cur_a) << 24));
      } else if (is_cursor && cursor_shape == 3) {
        const uint8_t cur_a = opts.focused ? (opts.cursor_dim ? 90u : 245u) : 165u;
        BlendRect(cell_x, row_y, thick_cursor, m.cell_h,
                  (accent & 0x00FFFFFFu) | (static_cast<uint32_t>(cur_a) << 24));
      }
    }

    // Inline CJK IME preedit preview rendered right at the active cursor position
    if (r == cursor_row && !opts.ime_preedit.empty()) {
      const auto clusters = SplitUtf8Clusters(opts.ime_preedit);
      int cur_x = pad_px + cursor_col * m.cell_w;
      const uint32_t ime_bg = opts.light_canvas ? 0xFFE6F0FFu : 0xFF1F2D45u;
      const uint32_t ime_fg = opts.light_canvas ? 0xFF0F2B5Bu : 0xFFF8FAFCu;
      for (const auto& cl : clusters) {
        const uint8_t cw_cols = EstimateClusterWidth(cl);
        const int sw = m.cell_w * cw_cols;
        if (cur_x + sw > buf_w_) break;
        FillRect(cur_x, row_y, sw, m.cell_h, ime_bg);
        if (const RasterizedGlyph* g = atlas_.GetGlyph(cl, false, false, cw_cols)) {
          DrawGlyph(cur_x, row_y, *g, ime_fg, 255u);
        }
        FillRect(cur_x, row_y + m.cell_h - thick_cursor, sw, thick_cursor, accent);
        cur_x += sw;
      }
    }
  }

  slint::SharedPixelBuffer<slint::Rgba8Pixel> out(
      static_cast<uint32_t>(buf_w_), static_cast<uint32_t>(buf_h_));
  std::memcpy(out.begin(), backbuffer_.data(),
              backbuffer_.size() * sizeof(slint::Rgba8Pixel));
  return slint::Image(out);
}

}  // namespace crossdesk::terminal_ui
