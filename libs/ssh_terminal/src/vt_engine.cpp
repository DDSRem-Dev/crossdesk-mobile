#include "ssh_terminal/vt_engine.h"

#include <vterm.h>

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <sstream>

namespace crossdesk::ssh_term {

namespace {

// Glacier Mist dark-canvas 16-color ANSI palette over #070D16 / #111214.
constexpr uint32_t kAnsi16DarkPalette[16] = {
    0xFF152030,  // 0 black
    0xFFF87171,  // 1 red
    0xFF34D399,  // 2 green
    0xFFFBBF24,  // 3 yellow
    0xFF60A5FA,  // 4 blue
    0xFFC084FC,  // 5 magenta
    0xFF38BDF8,  // 6 cyan
    0xFFD8E4F2,  // 7 white
    0xFF566B85,  // 8 bright black
    0xFFFCA5A5,  // 9 bright red
    0xFF6EE7B7,  // 10 bright green
    0xFFFDE68A,  // 11 bright yellow
    0xFF93C5FD,  // 12 bright blue
    0xFFD8B4FE,  // 13 bright magenta
    0xFF67E8F9,  // 14 bright cyan
    0xFFF8FAFC,  // 15 bright white
};

// High-contrast light-canvas 16-color ANSI foreground palette over white paper (WCAG AA >= 4.5:1).
constexpr uint32_t kAnsi16LightPalette[16] = {
    0xFF1C2940,  // 0 black
    0xFFC81E1E,  // 1 red
    0xFF047857,  // 2 green
    0xFFA16207,  // 3 yellow
    0xFF1D4ED8,  // 4 blue
    0xFF7E22CE,  // 5 magenta
    0xFF0E7490,  // 6 cyan
    0xFF475569,  // 7 white (slate on paper)
    0xFF64748B,  // 8 bright black
    0xFFDC2626,  // 9 bright red
    0xFF059669,  // 10 bright green
    0xFFB45309,  // 11 bright yellow
    0xFF2563EB,  // 12 bright blue
    0xFF9333EA,  // 13 bright magenta
    0xFF0891B2,  // 14 bright cyan
    0xFF334155,  // 15 bright white (deep slate on paper)
};

// Light-canvas 16-color ANSI background palette: keeps ANSI 7/15 light so TUI status bars
// using black-on-white or white-on-black stay high-contrast in Light Mode.
constexpr uint32_t kAnsi16LightBgPalette[16] = {
    0xFF1E293B,  // 0 black
    0xFFDC2626,  // 1 red
    0xFF059669,  // 2 green
    0xFFD97706,  // 3 yellow
    0xFF2563EB,  // 4 blue
    0xFF9333EA,  // 5 magenta
    0xFF0891B2,  // 6 cyan
    0xFFE2E8F0,  // 7 white (light slate paper)
    0xFF475569,  // 8 bright black
    0xFFFECACA,  // 9 bright red
    0xFFA7F3D0,  // 10 bright green
    0xFFFDE68A,  // 11 bright yellow
    0xFFBFDBFE,  // 12 bright blue
    0xFFE9D5FF,  // 13 bright magenta
    0xFFA5F3FC,  // 14 bright cyan
    0xFFFFFFFF,  // 15 bright white
};

bool IsDarkArgb(uint32_t argb) {
  const double r = static_cast<double>((argb >> 16) & 0xFF) / 255.0;
  const double g = static_cast<double>((argb >> 8) & 0xFF) / 255.0;
  const double b = static_cast<double>(argb & 0xFF) / 255.0;
  const double lum = 0.2126 * r + 0.7152 * g + 0.0722 * b;
  return lum < 0.38;
}

void AppendUtf8(uint32_t cp, std::string& out) {
  if (cp == 0) return;
  if (cp <= 0x7F) {
    out.push_back(static_cast<char>(cp));
  } else if (cp <= 0x7FF) {
    out.push_back(static_cast<char>(0xC0 | ((cp >> 6) & 0x1F)));
    out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
  } else if (cp <= 0xFFFF) {
    out.push_back(static_cast<char>(0xE0 | ((cp >> 12) & 0x0F)));
    out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
    out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
  } else if (cp <= 0x10FFFF) {
    out.push_back(static_cast<char>(0xF0 | ((cp >> 18) & 0x07)));
    out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
    out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
    out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
  }
}

void DecodeUtf8Codepoints(std::string_view utf8, uint32_t* out, int max_count) {
  int written = 0;
  std::size_t i = 0;
  while (i < utf8.size() && written < max_count) {
    const unsigned char c0 = static_cast<unsigned char>(utf8[i]);
    uint32_t cp = 0;
    std::size_t len = 1;
    if (c0 < 0x80) {
      cp = c0;
    } else if ((c0 & 0xE0) == 0xC0 && i + 1 < utf8.size()) {
      cp = ((c0 & 0x1Fu) << 6) | (static_cast<unsigned char>(utf8[i + 1]) & 0x3Fu);
      len = 2;
    } else if ((c0 & 0xF0) == 0xE0 && i + 2 < utf8.size()) {
      cp = ((c0 & 0x0Fu) << 12) |
           ((static_cast<unsigned char>(utf8[i + 1]) & 0x3Fu) << 6) |
           (static_cast<unsigned char>(utf8[i + 2]) & 0x3Fu);
      len = 3;
    } else if ((c0 & 0xF8) == 0xF0 && i + 3 < utf8.size()) {
      cp = ((c0 & 0x07u) << 18) |
           ((static_cast<unsigned char>(utf8[i + 1]) & 0x3Fu) << 12) |
           ((static_cast<unsigned char>(utf8[i + 2]) & 0x3Fu) << 6) |
           (static_cast<unsigned char>(utf8[i + 3]) & 0x3Fu);
      len = 4;
    } else {
      cp = 0xFFFD;
    }
    out[written++] = cp;
    i += len;
  }
  while (written < max_count) out[written++] = 0;
}

uint32_t ResolveColor(VTermScreen* screen, VTermColor col, bool is_fg, int8_t& ansi_out) {
  if (is_fg && VTERM_COLOR_IS_DEFAULT_FG(&col)) {
    ansi_out = -2;
    return VtEngine::kDefaultFgArgb;
  }
  if (!is_fg && VTERM_COLOR_IS_DEFAULT_BG(&col)) {
    ansi_out = -2;
    return 0x00000000;
  }
  if (VTERM_COLOR_IS_INDEXED(&col) && col.indexed.idx < 16) {
    ansi_out = static_cast<int8_t>(col.indexed.idx);
    return kAnsi16DarkPalette[col.indexed.idx];
  }
  ansi_out = -1;
  vterm_screen_convert_color_to_rgb(screen, &col);
  return 0xFF000000u |
         (static_cast<uint32_t>(col.rgb.red) << 16) |
         (static_cast<uint32_t>(col.rgb.green) << 8) |
         static_cast<uint32_t>(col.rgb.blue);
}

VtCell FromVTermCell(VTermScreen* screen, const VTermScreenCell& raw) {
  VtCell c;
  if (raw.chars[0] == 0xFFFFFFFFu) {
    // Trailing continuation half of a wide (2-column CJK) character in libvterm.
    c.width = 0;
    c.codepoint = 0;
    c.utf8.clear();
  } else {
    c.width = static_cast<uint8_t>(std::max<int>(0, raw.width));
    if (raw.chars[0] == 0) {
      c.codepoint = 0x20;
      c.utf8 = " ";
    } else {
      c.codepoint = raw.chars[0];
      for (int i = 0; i < VTERM_MAX_CHARS_PER_CELL && raw.chars[i] != 0; ++i) {
        AppendUtf8(raw.chars[i], c.utf8);
      }
    }
  }
  c.fg_argb = ResolveColor(screen, raw.fg, true, c.fg_ansi);
  c.bg_argb = ResolveColor(screen, raw.bg, false, c.bg_ansi);
  uint16_t attrs = kAttrNone;
  if (raw.attrs.bold) attrs |= kAttrBold;
  if (raw.attrs.italic) attrs |= kAttrItalic;
  if (raw.attrs.underline) attrs |= kAttrUnderline;
  if (raw.attrs.strike) attrs |= kAttrStrike;
  if (raw.attrs.reverse) attrs |= kAttrReverse;
  if (raw.attrs.blink) attrs |= kAttrBlink;
  c.attrs = attrs;
  return c;
}

VTermScreenCell ToVTermCell(const VtCell& c) {
  VTermScreenCell raw{};
  if (c.width == 0) {
    raw.chars[0] = 0xFFFFFFFFu;
    raw.width = 0;
  } else {
    raw.width = static_cast<char>(c.width);
    if (c.codepoint == 0x20 && c.utf8 == " ") {
      raw.chars[0] = 0;
    } else if (!c.utf8.empty()) {
      DecodeUtf8Codepoints(c.utf8, raw.chars, VTERM_MAX_CHARS_PER_CELL);
    } else {
      raw.chars[0] = c.codepoint;
    }
  }
  if (c.fg_ansi == -2) {
    raw.fg.type = VTERM_COLOR_DEFAULT_FG;
  } else if (c.fg_ansi >= 0 && c.fg_ansi < 16) {
    vterm_color_indexed(&raw.fg, static_cast<uint8_t>(c.fg_ansi));
  } else {
    vterm_color_rgb(&raw.fg,
                    static_cast<uint8_t>((c.fg_argb >> 16) & 0xFF),
                    static_cast<uint8_t>((c.fg_argb >> 8) & 0xFF),
                    static_cast<uint8_t>(c.fg_argb & 0xFF));
  }

  if (c.bg_ansi == -2) {
    raw.bg.type = VTERM_COLOR_DEFAULT_BG;
  } else if (c.bg_ansi >= 0 && c.bg_ansi < 16) {
    vterm_color_indexed(&raw.bg, static_cast<uint8_t>(c.bg_ansi));
  } else {
    vterm_color_rgb(&raw.bg,
                    static_cast<uint8_t>((c.bg_argb >> 16) & 0xFF),
                    static_cast<uint8_t>((c.bg_argb >> 8) & 0xFF),
                    static_cast<uint8_t>(c.bg_argb & 0xFF));
  }

  raw.attrs.bold = (c.attrs & kAttrBold) ? 1 : 0;
  raw.attrs.italic = (c.attrs & kAttrItalic) ? 1 : 0;
  raw.attrs.underline = (c.attrs & kAttrUnderline) ? VTERM_UNDERLINE_SINGLE : VTERM_UNDERLINE_OFF;
  raw.attrs.strike = (c.attrs & kAttrStrike) ? 1 : 0;
  raw.attrs.reverse = (c.attrs & kAttrReverse) ? 1 : 0;
  raw.attrs.blink = (c.attrs & kAttrBlink) ? 1 : 0;
  return raw;
}

std::string Base64Decode(std::string_view input) {
  static constexpr int8_t kDec[256] = {
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,62,-1,-1,-1,63,
      52,53,54,55,56,57,58,59,60,61,-1,-1,-1,-1,-1,-1,
      -1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9,10,11,12,13,14,
      15,16,17,18,19,20,21,22,23,24,25,-1,-1,-1,-1,-1,
      -1,26,27,28,29,30,31,32,33,34,35,36,37,38,39,40,
      41,42,43,44,45,46,47,48,49,50,51,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
      -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1};
  std::string out;
  out.reserve((input.size() * 3) / 4);
  int val = 0, valb = -8;
  for (unsigned char ch : input) {
    if (ch == '=') break;
    int d = kDec[ch];
    if (d == -1) continue;
    val = (val << 6) + d;
    valb += 6;
    if (valb >= 0) {
      out.push_back(static_cast<char>((val >> valb) & 0xFF));
      valb -= 8;
    }
  }
  return out;
}

std::string ParseOsc7Path(std::string_view uri) {
  // Expected: file://hostname/path/to/dir or file:///path/to/dir
  if (uri.rfind("file://", 0) != 0) return {};
  const auto rest = uri.substr(7);
  const auto slash = rest.find('/');
  if (slash == std::string_view::npos) return {};
  const auto raw_path = rest.substr(slash);
  std::string decoded;
  decoded.reserve(raw_path.size());
  auto hex_val = [](char c) -> int {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
  };
  for (std::size_t i = 0; i < raw_path.size(); ++i) {
    if (raw_path[i] == '%' && i + 2 < raw_path.size()) {
      const int hi = hex_val(raw_path[i + 1]);
      const int lo = hex_val(raw_path[i + 2]);
      if (hi >= 0 && lo >= 0) {
        decoded.push_back(static_cast<char>((hi << 4) | lo));
        i += 2;
        continue;
      }
    }
    decoded.push_back(raw_path[i]);
  }
  return decoded;
}

VTermModifier ToVTermMod(uint32_t mods) {
  int m = VTERM_MOD_NONE;
  if (mods & kModShift) m |= VTERM_MOD_SHIFT;
  if (mods & kModAlt) m |= VTERM_MOD_ALT;
  if (mods & kModCtrl) m |= VTERM_MOD_CTRL;
  return static_cast<VTermModifier>(m);
}

}  // namespace

uint32_t VtEngine::AnsiColor(int index, bool light_theme) {
  const int idx = std::clamp(index, 0, 15);
  return light_theme ? kAnsi16LightPalette[idx] : kAnsi16DarkPalette[idx];
}

uint32_t VtEngine::ResolveCellFg(const VtCell& cell, bool light_theme) {
  if (light_theme) {
    const uint32_t bg = ResolveCellBg(cell, true);
    const bool has_explicit_bg = (bg != 0);
    const bool dark_bg = has_explicit_bg && IsDarkArgb(bg);
    if (dark_bg) {
      if (cell.fg_ansi == -2) return kDefaultFgArgb;
      if (cell.fg_ansi >= 0 && cell.fg_ansi < 16) return kAnsi16DarkPalette[cell.fg_ansi];
      return cell.fg_argb;
    }
    if (cell.fg_ansi == -2) return kLightDefaultFgArgb;
    if (cell.fg_ansi >= 0 && cell.fg_ansi < 16) return kAnsi16LightPalette[cell.fg_ansi];
    return cell.fg_argb;
  }
  if (cell.fg_ansi == -2) return kDefaultFgArgb;
  if (cell.fg_ansi >= 0 && cell.fg_ansi < 16) return kAnsi16DarkPalette[cell.fg_ansi];
  return cell.fg_argb;
}

uint32_t VtEngine::ResolveCellBg(const VtCell& cell, bool light_theme) {
  if (cell.bg_ansi == -2) return 0x00000000u;
  if (cell.bg_ansi >= 0 && cell.bg_ansi < 16) {
    return light_theme ? kAnsi16LightBgPalette[cell.bg_ansi] : kAnsi16DarkPalette[cell.bg_ansi];
  }
  return cell.bg_argb;
}

struct VtVTermGlue {
  static int OnDamage(VTermRect, void* user) {
    auto* self = static_cast<VtEngine*>(user);
    self->revision_++;
    return 1;
  }

  static int OnMoveCursor(VTermPos pos, VTermPos, int visible, void* user) {
    auto* self = static_cast<VtEngine*>(user);
    self->cursor_row_ = pos.row;
    self->cursor_col_ = pos.col;
    self->cursor_visible_ = (visible != 0);
    self->revision_++;
    return 1;
  }

  static int OnSetTermProp(VTermProp prop, VTermValue* val, void* user) {
    auto* self = static_cast<VtEngine*>(user);
    switch (prop) {
      case VTERM_PROP_CURSORVISIBLE:
        self->cursor_visible_ = (val->boolean != 0);
        break;
      case VTERM_PROP_CURSORSHAPE:
        self->cursor_shape_ = val->number;
        break;
      case VTERM_PROP_ALTSCREEN:
        self->alt_screen_ = (val->boolean != 0);
        break;
      case VTERM_PROP_MOUSE:
        self->mouse_mode_ = val->number;
        break;
      case VTERM_PROP_FOCUSREPORT:
        self->focus_reporting_ = (val->boolean != 0);
        break;
      case VTERM_PROP_TITLE:
        if (val->string.initial) self->title_.clear();
        if (val->string.str && val->string.len > 0) {
          self->title_.append(val->string.str, val->string.len);
        }
        if (val->string.final && self->active_events_) {
          self->active_events_->titles.push_back(self->title_);
        }
        break;
      default:
        break;
    }
    self->revision_++;
    return 1;
  }

  static int OnBell(void* user) {
    auto* self = static_cast<VtEngine*>(user);
    if (self->active_events_) self->active_events_->bell = true;
    return 1;
  }

  static int OnSbPushLine(int cols, const VTermScreenCell* cells, void* user) {
    auto* self = static_cast<VtEngine*>(user);
    if (self->alt_screen_) return 0;
    VtEngine::ScrollRow row;
    row.cells.reserve(static_cast<std::size_t>(cols));
    for (int i = 0; i < cols; ++i) {
      row.cells.push_back(FromVTermCell(self->screen_, cells[i]));
    }
    self->scrollback_.push_back(std::move(row));
    while (self->scrollback_.size() > VtEngine::kMaxScrollbackLines) {
      self->scrollback_.pop_front();
    }
    return 1;
  }

  static int OnSbPopLine(int cols, VTermScreenCell* cells, void* user) {
    auto* self = static_cast<VtEngine*>(user);
    if (self->alt_screen_ || self->scrollback_.empty()) return 0;
    const VtEngine::ScrollRow row = std::move(self->scrollback_.back());
    self->scrollback_.pop_back();
    for (int i = 0; i < cols; ++i) {
      if (i < static_cast<int>(row.cells.size())) {
        VTermScreenCell c = ToVTermCell(row.cells[i]);
        // Guard against orphaned CJK continuation cells (width == 0) which would otherwise
        // stall libvterm's resize_buffer backfill loop.
        if (c.width == 0 && (i == 0 || cells[i - 1].width != 2)) {
          std::memset(&c, 0, sizeof(VTermScreenCell));
          c.width = 1;
          c.fg.type = VTERM_COLOR_DEFAULT_FG;
          c.bg.type = VTERM_COLOR_DEFAULT_BG;
        }
        cells[i] = c;
      } else {
        std::memset(&cells[i], 0, sizeof(VTermScreenCell));
        cells[i].width = 1;
        cells[i].fg.type = VTERM_COLOR_DEFAULT_FG;
        cells[i].bg.type = VTERM_COLOR_DEFAULT_BG;
      }
    }
    return 1;
  }

  static int OnSbClear(void* user) {
    auto* self = static_cast<VtEngine*>(user);
    self->last_sb_clear_at_ = std::chrono::steady_clock::now();
    // Windows ConPTY emits spurious CSI 3 J right after ResizePseudoConsole.
    // Only suppress during the post-resize window when ConPTY mode is active so
    // explicit `clear` on macOS/Linux works immediately even right after resizing.
    if (self->conpty_mode_ && self->has_resized_) {
      const auto elapsed = self->last_sb_clear_at_ - self->last_resize_at_;
      if (elapsed < std::chrono::milliseconds(2500)) {
        return 1;
      }
    }
    self->scrollback_.clear();
    self->revision_++;
    return 1;
  }

  static void OnOutputCallback(const char* s, std::size_t len, void* user) {
    auto* self = static_cast<VtEngine*>(user);
    if (self->active_events_ && s && len > 0) {
      self->active_events_->output_replies.emplace_back(s, len);
    }
  }
};

VtEngine::VtEngine(int cols, int rows) {
  std::lock_guard<std::mutex> lock(mutex_);
  InitVTermLocked(std::max(4, cols), std::max(4, rows));
}

VtEngine::~VtEngine() {
  std::lock_guard<std::mutex> lock(mutex_);
  DestroyVTermLocked();
}

void VtEngine::InitVTermLocked(int cols, int rows) {
  cols_ = std::clamp(cols, 4, 1000);
  rows_ = std::clamp(rows, 2, 500);
  vt_ = vterm_new(rows_, cols_);
  vterm_set_utf8(vt_, 1);
  vterm_output_set_callback(vt_, &VtVTermGlue::OnOutputCallback, this);

  screen_ = vterm_obtain_screen(vt_);
  VTermState* state = vterm_obtain_state(vt_);
  VTermColor def_fg, def_bg;
  vterm_color_rgb(&def_fg, 0xE6, 0xED, 0xF7);
  vterm_color_rgb(&def_bg, 0x07, 0x0D, 0x16);
  vterm_state_set_default_colors(state, &def_fg, &def_bg);
  for (int i = 0; i < 16; ++i) {
    VTermColor pcol;
    const uint32_t argb = kAnsi16DarkPalette[i];
    vterm_color_rgb(&pcol,
                    static_cast<uint8_t>((argb >> 16) & 0xFF),
                    static_cast<uint8_t>((argb >> 8) & 0xFF),
                    static_cast<uint8_t>(argb & 0xFF));
    vterm_state_set_palette_color(state, i, &pcol);
  }

  static VTermScreenCallbacks cbs{};
  cbs.damage = &VtVTermGlue::OnDamage;
  cbs.movecursor = &VtVTermGlue::OnMoveCursor;
  cbs.settermprop = &VtVTermGlue::OnSetTermProp;
  cbs.bell = &VtVTermGlue::OnBell;
  cbs.sb_pushline = &VtVTermGlue::OnSbPushLine;
  cbs.sb_popline = &VtVTermGlue::OnSbPopLine;
  cbs.sb_clear = &VtVTermGlue::OnSbClear;

  vterm_screen_set_callbacks(screen_, &cbs, this);
  vterm_screen_enable_altscreen(screen_, 1);
  vterm_screen_enable_reflow(screen_, true);
  vterm_screen_reset(screen_, 1);
  revision_++;
}

void VtEngine::DestroyVTermLocked() {
  if (vt_) {
    vterm_free(vt_);
    vt_ = nullptr;
    screen_ = nullptr;
  }
}

void VtEngine::SetCallbacks(std::function<void(std::string_view)> on_output_reply,
                            std::function<void(std::string_view)> on_osc_clipboard,
                            std::function<void(std::string_view)> on_title_changed,
                            std::function<void()> on_bell) {
  std::lock_guard<std::mutex> lock(mutex_);
  on_output_reply_ = std::move(on_output_reply);
  on_osc_clipboard_ = std::move(on_osc_clipboard);
  on_title_changed_ = std::move(on_title_changed);
  on_bell_ = std::move(on_bell);
}

void VtEngine::SetCwdCallback(std::function<void(std::string_view)> on_cwd_changed) {
  std::lock_guard<std::mutex> lock(mutex_);
  on_cwd_changed_ = std::move(on_cwd_changed);
}

void VtEngine::DispatchEvents(const PendingEvents& events,
                              const std::function<void(std::string_view)>& reply_cb,
                              const std::function<void(std::string_view)>& clip_cb,
                              const std::function<void(std::string_view)>& title_cb,
                              const std::function<void()>& bell_cb,
                              const std::function<void(std::string_view)>& cwd_cb) {
  if (reply_cb) {
    for (const auto& r : events.output_replies) reply_cb(r);
  }
  if (clip_cb) {
    for (const auto& c : events.osc_clipboards) clip_cb(c);
  }
  if (title_cb) {
    for (const auto& t : events.titles) title_cb(t);
  }
  if (cwd_cb) {
    for (const auto& d : events.cwds) cwd_cb(d);
  }
  if (events.bell && bell_cb) {
    bell_cb();
  }
}

void VtEngine::ParseOscAndPrivateModesLocked(std::string_view bytes) {
  for (std::size_t i = 0; i < bytes.size(); ++i) {
    const unsigned char ch = static_cast<unsigned char>(bytes[i]);
    if (ch == 0x18 || ch == 0x1A) {
      // CAN / SUB abort any in-progress OSC/CSI sequence cleanly.
      in_osc_ = false;
      in_csi_ = false;
      saw_esc_ = false;
      esc_scratch_.clear();
      continue;
    }

    if (in_osc_) {
      if (ch == 0x07 || (saw_esc_ && ch == '\\')) {
        if (saw_esc_ && !esc_scratch_.empty()) esc_scratch_.pop_back();
        if (esc_scratch_.rfind("52;", 0) == 0) {
          const auto sep = esc_scratch_.find(';', 3);
          if (sep != std::string::npos) {
            const std::string_view target = std::string_view(esc_scratch_).substr(3, sep - 3);
            const bool allows_clipboard =
                target.empty() || target.find('c') != std::string_view::npos;
            const std::string_view b64 = std::string_view(esc_scratch_).substr(sep + 1);
            if (allows_clipboard && !b64.empty() && b64 != "?") {
              const std::string decoded = Base64Decode(b64);
              if (!decoded.empty() && active_events_) {
                active_events_->osc_clipboards.push_back(decoded);
              }
            }
          }
        } else if (esc_scratch_.rfind("7;", 0) == 0) {
          const std::string parsed = ParseOsc7Path(std::string_view(esc_scratch_).substr(2));
          if (!parsed.empty() && parsed != cwd_) {
            cwd_ = parsed;
            if (active_events_) active_events_->cwds.push_back(cwd_);
          }
        }
        in_osc_ = false;
        saw_esc_ = false;
        esc_scratch_.clear();
      } else {
        saw_esc_ = (ch == 0x1B);
        if (esc_scratch_.size() < 131072) {
          esc_scratch_.push_back(static_cast<char>(ch));
        }
      }
      continue;
    }

    if (in_csi_) {
      if (ch >= 0x40 && ch <= 0x7E) {
        if ((ch == 'h' || ch == 'l') && !esc_scratch_.empty() && esc_scratch_[0] == '?') {
          const bool enable = (ch == 'h');
          std::size_t pos = 1;
          while (pos <= esc_scratch_.size()) {
            const auto semi = esc_scratch_.find(';', pos);
            const std::string_view tok = (semi == std::string::npos)
                                             ? std::string_view(esc_scratch_).substr(pos)
                                             : std::string_view(esc_scratch_).substr(pos, semi - pos);
            if (tok == "2004") bracketed_paste_ = enable;
            else if (tok == "1") app_cursor_keys_ = enable;
            else if (tok == "1004") focus_reporting_ = enable;
            else if (tok == "1006") sgr_mouse_ = enable;
            if (semi == std::string::npos) break;
            pos = semi + 1;
          }
        } else if (ch == 'J') {
          const auto now = std::chrono::steady_clock::now();
          if (esc_scratch_ == "3") {
            last_sb_clear_at_ = now;
            if (screen_) vterm_screen_set_preserve_ed2_scrollback(screen_, 0);
          } else if (esc_scratch_ == "2") {
            // Decision 4A: Only preserve primary-screen rows on CSI 2 J for confirmed
            // Windows ConPTY sessions, and never right after CSI 3 J (`clear`) or during
            // rapid TUI repaints (>4 Hz).
            const bool recent_clear =
                last_sb_clear_at_ != std::chrono::steady_clock::time_point{} &&
                (now - last_sb_clear_at_) < std::chrono::milliseconds(250);
            const bool rapid_repaint =
                last_ed2_at_ != std::chrono::steady_clock::time_point{} &&
                (now - last_ed2_at_) < std::chrono::milliseconds(250);
            const bool allow_preserve = conpty_mode_ && !alt_screen_ && !recent_clear && !rapid_repaint;
            if (screen_) vterm_screen_set_preserve_ed2_scrollback(screen_, allow_preserve ? 1 : 0);
            last_ed2_at_ = now;
          }
        } else if (ch == 'p' && esc_scratch_ == "!") {
          // DECSTR soft terminal reset
          bracketed_paste_ = false;
          app_cursor_keys_ = false;
          focus_reporting_ = false;
          sgr_mouse_ = false;
        }
        in_csi_ = false;
        esc_scratch_.clear();
      } else if (esc_scratch_.size() < 64) {
        esc_scratch_.push_back(static_cast<char>(ch));
      } else {
        in_csi_ = false;
        esc_scratch_.clear();
      }
      continue;
    }

    if (saw_esc_) {
      saw_esc_ = false;
      if (ch == ']') {
        in_osc_ = true;
        esc_scratch_.clear();
      } else if (ch == '[') {
        in_csi_ = true;
        esc_scratch_.clear();
      } else if (ch == 'c') {
        // RIS full terminal reset
        bracketed_paste_ = false;
        app_cursor_keys_ = false;
        focus_reporting_ = false;
        sgr_mouse_ = false;
        mouse_mode_ = 0;
      }
      continue;
    }

    if (ch == 0x1B) {
      saw_esc_ = true;
    }
  }
}

void VtEngine::Feed(std::string_view bytes) {
  if (bytes.empty()) return;
  PendingEvents events;
  std::function<void(std::string_view)> reply_cb;
  std::function<void(std::string_view)> clip_cb;
  std::function<void(std::string_view)> title_cb;
  std::function<void()> bell_cb;
  std::function<void(std::string_view)> cwd_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!vt_) return;
    active_events_ = &events;
    ParseOscAndPrivateModesLocked(bytes);
    vterm_input_write(vt_, bytes.data(), bytes.size());
    vterm_screen_flush_damage(screen_);
    active_events_ = nullptr;
    revision_++;
    reply_cb = on_output_reply_;
    clip_cb = on_osc_clipboard_;
    title_cb = on_title_changed_;
    bell_cb = on_bell_;
    cwd_cb = on_cwd_changed_;
  }
  DispatchEvents(events, reply_cb, clip_cb, title_cb, bell_cb, cwd_cb);
}

void VtEngine::Resize(int cols, int rows) {
  std::lock_guard<std::mutex> lock(mutex_);
  const int nc = std::clamp(cols, 4, 1000);
  const int nr = std::clamp(rows, 2, 500);
  if (nc == cols_ && nr == rows_) return;
  cols_ = nc;
  rows_ = nr;
  has_resized_ = true;
  last_resize_at_ = std::chrono::steady_clock::now();
  if (vt_) {
    vterm_set_size(vt_, rows_, cols_);
    vterm_screen_flush_damage(screen_);
  }
  revision_++;
}

void VtEngine::ClearScreen() {
  std::lock_guard<std::mutex> lock(mutex_);
  if (vt_ && screen_) {
    vterm_screen_set_preserve_ed2_scrollback(screen_, 0);
    constexpr const char kClearSeq[] = "\x1b[2J\x1b[H";
    vterm_input_write(vt_, kClearSeq, sizeof(kClearSeq) - 1);
    vterm_screen_flush_damage(screen_);
  }
  scrollback_.clear();
  revision_++;
}

void VtEngine::Reset() {
  std::lock_guard<std::mutex> lock(mutex_);
  alt_screen_ = false;
  bracketed_paste_ = false;
  app_cursor_keys_ = false;
  mouse_mode_ = 0;
  focus_reporting_ = false;
  sgr_mouse_ = false;
  has_resized_ = false;
  last_sb_clear_at_ = {};
  last_ed2_at_ = {};
  in_osc_ = false;
  in_csi_ = false;
  saw_esc_ = false;
  esc_scratch_.clear();
  if (screen_) {
    vterm_screen_set_preserve_ed2_scrollback(screen_, 0);
    vterm_screen_reset(screen_, 1);
  }
  scrollback_.clear();
  revision_++;
}

void VtEngine::SetConPtyMode(bool enabled) {
  std::lock_guard<std::mutex> lock(mutex_);
  conpty_mode_ = enabled;
  if (screen_ && !enabled) {
    vterm_screen_set_preserve_ed2_scrollback(screen_, 0);
  }
}

bool VtEngine::ConPtyMode() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return conpty_mode_;
}

int VtEngine::Cols() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return cols_;
}

int VtEngine::Rows() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return rows_;
}

bool VtEngine::AltScreen() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return alt_screen_;
}

bool VtEngine::BracketedPaste() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return bracketed_paste_;
}

int VtEngine::MouseMode() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return mouse_mode_;
}

bool VtEngine::FocusReporting() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return focus_reporting_;
}

int VtEngine::ScrollbackCount() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return static_cast<int>(scrollback_.size());
}

uint64_t VtEngine::Revision() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return revision_;
}

std::string VtEngine::Title() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return title_;
}

std::string VtEngine::Cwd() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return cwd_;
}

bool VtEngine::SendMouseEvent(int row, int col, int button, bool pressed, uint32_t mods) {
  PendingEvents events;
  std::function<void(std::string_view)> reply_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!vt_ || mouse_mode_ == 0) return false;
    active_events_ = &events;
    vterm_mouse_move(vt_, std::clamp(row, 0, rows_ - 1), std::clamp(col, 0, cols_ - 1),
                     ToVTermMod(mods));
    vterm_mouse_button(vt_, button, pressed, ToVTermMod(mods));
    active_events_ = nullptr;
    reply_cb = on_output_reply_;
  }
  DispatchEvents(events, reply_cb, nullptr, nullptr, nullptr, nullptr);
  return !events.output_replies.empty();
}

bool VtEngine::SendMouseMove(int row, int col, uint32_t mods) {
  PendingEvents events;
  std::function<void(std::string_view)> reply_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!vt_ || mouse_mode_ < VTERM_PROP_MOUSE_DRAG) return false;
    active_events_ = &events;
    vterm_mouse_move(vt_, std::clamp(row, 0, rows_ - 1), std::clamp(col, 0, cols_ - 1),
                     ToVTermMod(mods));
    active_events_ = nullptr;
    reply_cb = on_output_reply_;
  }
  DispatchEvents(events, reply_cb, nullptr, nullptr, nullptr, nullptr);
  return !events.output_replies.empty();
}

bool VtEngine::SendFocus(bool focused) {
  PendingEvents events;
  std::function<void(std::string_view)> reply_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!vt_ || !focus_reporting_) return false;
    active_events_ = &events;
    VTermState* state = vterm_obtain_state(vt_);
    if (focused) vterm_state_focus_in(state);
    else vterm_state_focus_out(state);
    active_events_ = nullptr;
    reply_cb = on_output_reply_;
  }
  DispatchEvents(events, reply_cb, nullptr, nullptr, nullptr, nullptr);
  return !events.output_replies.empty();
}

VtCell VtEngine::ConvertCellLocked(int row, int col) const {
  VTermScreenCell raw{};
  VTermPos pos{row, col};
  vterm_screen_get_cell(screen_, pos, &raw);
  return FromVTermCell(screen_, raw);
}

VtGridSnapshot VtEngine::Snapshot(int scroll_offset, bool light_theme) const {
  std::lock_guard<std::mutex> lock(mutex_);
  VtGridSnapshot snap;
  snap.cols = cols_;
  snap.rows = rows_;
  snap.cursor_row = cursor_row_;
  snap.cursor_col = cursor_col_;
  snap.cursor_visible = cursor_visible_;
  snap.cursor_shape = cursor_shape_;
  snap.alt_screen = alt_screen_;
  snap.bracketed_paste = bracketed_paste_;
  snap.mouse_mode = mouse_mode_;
  snap.focus_reporting = focus_reporting_;
  snap.scrollback_lines = alt_screen_ ? 0 : static_cast<int>(scrollback_.size());
  snap.scroll_offset = alt_screen_ ? 0 : std::clamp(scroll_offset, 0, snap.scrollback_lines);
  snap.revision = revision_;
  snap.title = title_;
  snap.cwd = cwd_;
  snap.cells.resize(static_cast<std::size_t>(rows_) * static_cast<std::size_t>(cols_));

  const int sb_count = snap.scrollback_lines;
  const int off = snap.scroll_offset;
  for (int r = 0; r < rows_; ++r) {
    const int combined_row = (sb_count - off) + r;
    if (combined_row < sb_count) {
      const auto& srow = scrollback_[static_cast<std::size_t>(combined_row)];
      for (int c = 0; c < cols_; ++c) {
        VtCell cell;
        if (c < static_cast<int>(srow.cells.size())) {
          cell = srow.cells[c];
        } else {
          cell.utf8 = " ";
        }
        if (light_theme) {
          cell.fg_argb = ResolveCellFg(cell, true);
          cell.bg_argb = ResolveCellBg(cell, true);
        }
        snap.cells[static_cast<std::size_t>(r) * cols_ + c] = std::move(cell);
      }
    } else {
      const int screen_r = combined_row - sb_count;
      for (int c = 0; c < cols_; ++c) {
        VtCell cell = (screen_ && screen_r >= 0 && screen_r < rows_)
                          ? ConvertCellLocked(screen_r, c)
                          : VtCell{};
        if (light_theme) {
          cell.fg_argb = ResolveCellFg(cell, true);
          cell.bg_argb = ResolveCellBg(cell, true);
        }
        snap.cells[static_cast<std::size_t>(r) * cols_ + c] = std::move(cell);
      }
    }
  }
  return snap;
}

std::string VtEngine::ExtractText(int scroll_offset, int start_row, int start_col,
                                  int end_row, int end_col) const {
  const auto snap = Snapshot(scroll_offset);
  if (start_row > end_row || (start_row == end_row && start_col > end_col)) {
    std::swap(start_row, end_row);
    std::swap(start_col, end_col);
  }
  start_row = std::clamp(start_row, 0, snap.rows - 1);
  end_row = std::clamp(end_row, 0, snap.rows - 1);
  start_col = std::clamp(start_col, 0, snap.cols - 1);
  end_col = std::clamp(end_col, 0, snap.cols - 1);

  std::string result;
  for (int r = start_row; r <= end_row; ++r) {
    const int c0 = (r == start_row) ? start_col : 0;
    const int c1 = (r == end_row) ? end_col : (snap.cols - 1);
    std::string line;
    for (int c = c0; c <= c1; ++c) {
      const auto& cell = snap.cells[static_cast<std::size_t>(r) * snap.cols + c];
      if (cell.width == 0) continue;
      line += cell.utf8.empty() ? " " : cell.utf8;
    }
    while (!line.empty() && line.back() == ' ') line.pop_back();
    result += line;
    if (r < end_row) result.push_back('\n');
  }
  return result;
}

std::string VtEngine::SerializeAnsiSnapshot(int max_scrollback_tail) const {
  std::lock_guard<std::mutex> lock(mutex_);
  std::string out;
  out.reserve(static_cast<std::size_t>(rows_) * cols_ * 4);
  if (alt_screen_) {
    // Enter alt-screen BEFORE clearing so primary screen & scrollback are never wiped.
    out += "\x1b[?1049h\x1b[0m\x1b[2J\x1b[H";
  } else {
    out += "\x1b[?1049l\x1b[0m\x1b[2J\x1b[H";
  }

  auto row_is_blank = [](const std::vector<VtCell>& row_cells) -> bool {
    for (const auto& cell : row_cells) {
      if ((cell.codepoint != 0x20 && cell.codepoint != 0) ||
          cell.bg_ansi != -2 || cell.bg_argb != 0 || cell.attrs != 0) {
        return false;
      }
    }
    return true;
  };

  auto emit_row = [&](const std::vector<VtCell>& row_cells, bool newline) {
    int last_non_blank = -1;
    for (int c = static_cast<int>(row_cells.size()) - 1; c >= 0; --c) {
      const auto& cell = row_cells[c];
      if ((cell.codepoint != 0x20 && cell.codepoint != 0) ||
          cell.bg_ansi != -2 || cell.bg_argb != 0 || cell.attrs != 0) {
        last_non_blank = c;
        break;
      }
    }
    int8_t cur_fg_ansi = -2;
    int8_t cur_bg_ansi = -2;
    uint32_t cur_fg = kDefaultFgArgb;
    uint32_t cur_bg = 0;
    uint16_t cur_attrs = 0;
    for (int c = 0; c <= last_non_blank; ++c) {
      const auto& cell = row_cells[c];
      if (cell.width == 0) continue;
      if (cell.fg_ansi != cur_fg_ansi || cell.bg_ansi != cur_bg_ansi ||
          cell.fg_argb != cur_fg || cell.bg_argb != cur_bg || cell.attrs != cur_attrs) {
        char buf[96];
        std::string sgr = "\x1b[0";
        if (cell.attrs & kAttrBold) sgr += ";1";
        if (cell.attrs & kAttrItalic) sgr += ";3";
        if (cell.attrs & kAttrUnderline) sgr += ";4";
        if (cell.attrs & kAttrBlink) sgr += ";5";
        if (cell.attrs & kAttrReverse) sgr += ";7";
        if (cell.attrs & kAttrStrike) sgr += ";9";
        if (cell.fg_ansi >= 0 && cell.fg_ansi < 8) {
          std::snprintf(buf, sizeof(buf), ";%d", 30 + cell.fg_ansi);
          sgr += buf;
        } else if (cell.fg_ansi >= 8 && cell.fg_ansi < 16) {
          std::snprintf(buf, sizeof(buf), ";%d", 90 + (cell.fg_ansi - 8));
          sgr += buf;
        } else if (cell.fg_ansi == -1) {
          std::snprintf(buf, sizeof(buf), ";38;2;%u;%u;%u",
                        (cell.fg_argb >> 16) & 0xFF, (cell.fg_argb >> 8) & 0xFF,
                        cell.fg_argb & 0xFF);
          sgr += buf;
        }
        if (cell.bg_ansi >= 0 && cell.bg_ansi < 8) {
          std::snprintf(buf, sizeof(buf), ";%d", 40 + cell.bg_ansi);
          sgr += buf;
        } else if (cell.bg_ansi >= 8 && cell.bg_ansi < 16) {
          std::snprintf(buf, sizeof(buf), ";%d", 100 + (cell.bg_ansi - 8));
          sgr += buf;
        } else if (cell.bg_ansi == -1 && cell.bg_argb != 0) {
          std::snprintf(buf, sizeof(buf), ";48;2;%u;%u;%u",
                        (cell.bg_argb >> 16) & 0xFF, (cell.bg_argb >> 8) & 0xFF,
                        cell.bg_argb & 0xFF);
          sgr += buf;
        }
        sgr.push_back('m');
        out += sgr;
        cur_fg_ansi = cell.fg_ansi;
        cur_bg_ansi = cell.bg_ansi;
        cur_fg = cell.fg_argb;
        cur_bg = cell.bg_argb;
        cur_attrs = cell.attrs;
      }
      out += cell.utf8.empty() ? " " : cell.utf8;
    }
    if (cur_fg_ansi != -2 || cur_bg_ansi != -2 || cur_attrs != 0) {
      out += "\x1b[0m";
    }
    if (newline) out += "\r\n";
  };

  if (!alt_screen_ && !scrollback_.empty() && max_scrollback_tail > 0) {
    const std::size_t tail = std::min<std::size_t>(scrollback_.size(), max_scrollback_tail);
    const std::size_t start = scrollback_.size() - tail;
    for (std::size_t i = start; i < scrollback_.size(); ++i) {
      emit_row(scrollback_[i].cells, true);
    }
  }

  if (screen_) {
    std::vector<std::vector<VtCell>> screen_rows(static_cast<std::size_t>(rows_),
                                                 std::vector<VtCell>(static_cast<std::size_t>(cols_)));
    int last_row = rows_ - 1;
    for (int r = 0; r < rows_; ++r) {
      for (int c = 0; c < cols_; ++c) {
        screen_rows[r][c] = ConvertCellLocked(r, c);
      }
    }
    if (!alt_screen_) {
      while (last_row > cursor_row_ && row_is_blank(screen_rows[last_row])) {
        --last_row;
      }
    }
    for (int r = 0; r <= last_row; ++r) {
      if (alt_screen_) {
        char pos_buf[32];
        std::snprintf(pos_buf, sizeof(pos_buf), "\x1b[%d;1H", r + 1);
        out += pos_buf;
        emit_row(screen_rows[r], false);
      } else {
        emit_row(screen_rows[r], r < last_row);
      }
    }
  }

  if (bracketed_paste_) out += "\x1b[?2004h";
  if (app_cursor_keys_) out += "\x1b[?1h";
  if (focus_reporting_) out += "\x1b[?1004h";
  if (mouse_mode_ == VTERM_PROP_MOUSE_CLICK) out += "\x1b[?1000h";
  else if (mouse_mode_ == VTERM_PROP_MOUSE_DRAG) out += "\x1b[?1002h";
  else if (mouse_mode_ == VTERM_PROP_MOUSE_MOVE) out += "\x1b[?1003h";
  if (sgr_mouse_ && mouse_mode_ > 0) out += "\x1b[?1006h";
  if (!title_.empty()) {
    out += "\x1b]2;";
    out += title_;
    out.push_back('\x07');
  }
  // Emit DECSCUSR cursor shape (1=block->2, 2=underline->4, 3=bar->6)
  if (cursor_shape_ == 2) out += "\x1b[4 q";
  else if (cursor_shape_ == 3) out += "\x1b[6 q";
  else out += "\x1b[2 q";

  char cursor_buf[32];
  std::snprintf(cursor_buf, sizeof(cursor_buf), "\x1b[%d;%dH",
                std::clamp(cursor_row_ + 1, 1, rows_),
                std::clamp(cursor_col_ + 1, 1, cols_));
  out += cursor_buf;
  out += cursor_visible_ ? "\x1b[?25h" : "\x1b[?25l";
  return out;
}

std::string VtEngine::WrapPaste(std::string_view utf8) const {
  if (utf8.empty()) return {};
  if (!BracketedPaste()) return std::string(utf8);
  std::string sanitized(utf8);
  // Strip embedded bracketed-paste delimiters so crafted clipboard text cannot break out.
  for (const std::string_view marker : {std::string_view("\x1b[201~"), std::string_view("\x1b[200~")}) {
    std::size_t pos = 0;
    while ((pos = sanitized.find(marker, pos)) != std::string::npos) {
      sanitized.erase(pos, marker.size());
    }
  }
  std::string out;
  out.reserve(sanitized.size() + 12);
  out += "\x1b[200~";
  out += sanitized;
  out += "\x1b[201~";
  return out;
}

std::string VtEngine::EncodeSpecialKey(SpecialKey key, uint32_t mods) const {
  bool app_keys = false;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    app_keys = app_cursor_keys_;
  }
  const int xterm_mod = 1 + ((mods & kModShift) ? 1 : 0) +
                        ((mods & kModAlt) ? 2 : 0) +
                        ((mods & kModCtrl) ? 4 : 0);
  auto csi_letter = [&](char code) -> std::string {
    if (xterm_mod > 1) {
      char b[24];
      std::snprintf(b, sizeof(b), "\x1b[1;%d%c", xterm_mod, code);
      return b;
    }
    return app_keys ? std::string("\x1bO") + code : std::string("\x1b[") + code;
  };
  auto csi_tilde = [&](int num) -> std::string {
    char b[24];
    if (xterm_mod > 1) {
      std::snprintf(b, sizeof(b), "\x1b[%d;%d~", num, xterm_mod);
    } else {
      std::snprintf(b, sizeof(b), "\x1b[%d~", num);
    }
    return b;
  };

  switch (key) {
    case SpecialKey::Enter:
      if (mods & kModShift) return "\x1b[13;2u";
      if (mods & kModCtrl) return "\x1b[13;5u";
      if (mods & kModAlt) return "\x1b\r";
      return "\r";
    case SpecialKey::ShiftEnter:
      // CSI u Shift+Enter recognized by Claude Code, Codex, Gemini CLI, Kitty/iTerm2/WezTerm.
      return "\x1b[13;2u";
    case SpecialKey::Escape: return "\x1b";
    case SpecialKey::Tab:
      if (mods & kModShift) return "\x1b[Z";
      if (mods & kModCtrl) return "\x1b[9;5u";
      return "\t";
    case SpecialKey::ShiftTab: return "\x1b[Z";
    case SpecialKey::Backspace:
      if (mods & kModCtrl) return "\x08";
      if (mods & kModAlt) return "\x1b\x7f";
      return "\x7f";
    case SpecialKey::Delete: return csi_tilde(3);
    case SpecialKey::Up: return csi_letter('A');
    case SpecialKey::Down: return csi_letter('B');
    case SpecialKey::Right: return csi_letter('C');
    case SpecialKey::Left: return csi_letter('D');
    case SpecialKey::Home: return csi_letter('H');
    case SpecialKey::End: return csi_letter('F');
    case SpecialKey::Insert: return csi_tilde(2);
    case SpecialKey::PageUp: return csi_tilde(5);
    case SpecialKey::PageDown: return csi_tilde(6);
    case SpecialKey::F1: return xterm_mod > 1 ? csi_letter('P') : "\x1bOP";
    case SpecialKey::F2: return xterm_mod > 1 ? csi_letter('Q') : "\x1bOQ";
    case SpecialKey::F3: return xterm_mod > 1 ? csi_letter('R') : "\x1bOR";
    case SpecialKey::F4: return xterm_mod > 1 ? csi_letter('S') : "\x1bOS";
    case SpecialKey::F5: return csi_tilde(15);
    case SpecialKey::F6: return csi_tilde(17);
    case SpecialKey::F7: return csi_tilde(18);
    case SpecialKey::F8: return csi_tilde(19);
    case SpecialKey::F9: return csi_tilde(20);
    case SpecialKey::F10: return csi_tilde(21);
    case SpecialKey::F11: return csi_tilde(23);
    case SpecialKey::F12: return csi_tilde(24);
  }
  return {};
}

std::string VtEngine::EncodeModifiedInput(std::string_view utf8, uint32_t mods) const {
  if (utf8.empty()) return {};
  std::string out;
  if ((mods & kModCtrl) && utf8.size() == 1) {
    unsigned char ch = static_cast<unsigned char>(utf8[0]);
    if (ch >= 'a' && ch <= 'z') ch = static_cast<unsigned char>(ch - 'a' + 1);
    else if (ch >= 'A' && ch <= 'Z') ch = static_cast<unsigned char>(ch - 'A' + 1);
    else if (ch == '[' || ch == '3') ch = 0x1B;
    else if (ch == '\\' || ch == '4') ch = 0x1C;
    else if (ch == ']' || ch == '5') ch = 0x1D;
    else if (ch == '^' || ch == '6') ch = 0x1E;
    else if (ch == '_' || ch == '7' || ch == '/') ch = 0x1F;
    else if (ch == ' ' || ch == '@' || ch == '2') ch = 0x00;
    else if (ch == '?' || ch == '8') ch = 0x7F;
    if (mods & kModAlt) out.push_back('\x1b');
    out.push_back(static_cast<char>(ch));
    return out;
  }
  if (mods & kModAlt) {
    out.push_back('\x1b');
  }
  out.append(utf8.data(), utf8.size());
  return out;
}

}  // namespace crossdesk::ssh_term
