#include "ssh_terminal/vt_engine.h"

#include <vterm.h>

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <sstream>

namespace crossdesk::ssh_term {

namespace {

// Glacier Mist inspired high-legibility 16-color ANSI palette over #070D16.
constexpr uint32_t kAnsi16Palette[16] = {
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

uint32_t ResolveColor(VTermScreen* screen, VTermColor col, bool is_fg) {
  if (VTERM_COLOR_IS_DEFAULT_FG(&col)) return VtEngine::kDefaultFgArgb;
  if (VTERM_COLOR_IS_DEFAULT_BG(&col)) return 0x00000000;
  if (VTERM_COLOR_IS_INDEXED(&col) && col.indexed.idx < 16) {
    return kAnsi16Palette[col.indexed.idx];
  }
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
  c.fg_argb = ResolveColor(screen, raw.fg, true);
  c.bg_argb = ResolveColor(screen, raw.bg, false);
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

}  // namespace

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
      case VTERM_PROP_TITLE:
        if (val->string.str && val->string.len > 0) {
          if (val->string.initial) self->title_.clear();
          self->title_.append(val->string.str, val->string.len);
          if (val->string.final && self->on_title_changed_) {
            self->on_title_changed_(self->title_);
          }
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
    if (self->on_bell_) self->on_bell_();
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
      std::memset(&cells[i], 0, sizeof(VTermScreenCell));
      cells[i].width = 1;
      if (i < static_cast<int>(row.cells.size())) {
        cells[i].chars[0] = row.cells[i].codepoint;
        cells[i].width = row.cells[i].width;
      }
    }
    return 1;
  }

  static void OnOutputCallback(const char* s, std::size_t len, void* user) {
    auto* self = static_cast<VtEngine*>(user);
    if (self->on_output_reply_ && s && len > 0) {
      self->on_output_reply_(std::string_view(s, len));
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
  rows_ = std::clamp(rows, 4, 500);
  vt_ = vterm_new(rows_, cols_);
  vterm_set_utf8(vt_, 1);
  vterm_output_set_callback(vt_, &VtVTermGlue::OnOutputCallback, this);

  screen_ = vterm_obtain_screen(vt_);
  VTermState* state = vterm_obtain_state(vt_);
  VTermColor def_fg, def_bg;
  vterm_color_rgb(&def_fg, 0xE6, 0xED, 0xF7);
  vterm_color_rgb(&def_bg, 0x07, 0x0D, 0x16);
  vterm_state_set_default_colors(state, &def_fg, &def_bg);

  static VTermScreenCallbacks cbs{};
  cbs.damage = &VtVTermGlue::OnDamage;
  cbs.movecursor = &VtVTermGlue::OnMoveCursor;
  cbs.settermprop = &VtVTermGlue::OnSetTermProp;
  cbs.bell = &VtVTermGlue::OnBell;
  cbs.sb_pushline = &VtVTermGlue::OnSbPushLine;
  cbs.sb_popline = &VtVTermGlue::OnSbPopLine;

  vterm_screen_set_callbacks(screen_, &cbs, this);
  vterm_screen_enable_altscreen(screen_, 1);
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

void VtEngine::ParseOscAndPrivateModesLocked(std::string_view bytes) {
  for (std::size_t i = 0; i < bytes.size(); ++i) {
    const unsigned char ch = static_cast<unsigned char>(bytes[i]);
    if (in_osc_) {
      if (ch == 0x07 || (saw_esc_ && ch == '\\')) {
        if (saw_esc_ && !esc_scratch_.empty()) esc_scratch_.pop_back();
        if (esc_scratch_.rfind("52;", 0) == 0) {
          const auto sep = esc_scratch_.find(';', 3);
          if (sep != std::string::npos) {
            const std::string_view b64 = std::string_view(esc_scratch_).substr(sep + 1);
            if (!b64.empty() && b64 != "?") {
              const std::string decoded = Base64Decode(b64);
              if (!decoded.empty() && on_osc_clipboard_) {
                on_osc_clipboard_(decoded);
              }
            }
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
        if (esc_scratch_ == "?2004") {
          bracketed_paste_ = (ch == 'h');
        } else if (esc_scratch_ == "?1") {
          app_cursor_keys_ = (ch == 'h');
        }
        in_csi_ = false;
        esc_scratch_.clear();
      } else if (esc_scratch_.size() < 32) {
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
  std::lock_guard<std::mutex> lock(mutex_);
  if (!vt_) return;
  ParseOscAndPrivateModesLocked(bytes);
  vterm_input_write(vt_, bytes.data(), bytes.size());
  vterm_screen_flush_damage(screen_);
  revision_++;
}

void VtEngine::Resize(int cols, int rows) {
  std::lock_guard<std::mutex> lock(mutex_);
  const int nc = std::clamp(cols, 4, 1000);
  const int nr = std::clamp(rows, 4, 500);
  if (nc == cols_ && nr == rows_) return;
  cols_ = nc;
  rows_ = nr;
  if (vt_) {
    vterm_set_size(vt_, rows_, cols_);
    vterm_screen_flush_damage(screen_);
  }
  revision_++;
}

void VtEngine::Reset() {
  std::lock_guard<std::mutex> lock(mutex_);
  scrollback_.clear();
  alt_screen_ = false;
  bracketed_paste_ = false;
  app_cursor_keys_ = false;
  in_osc_ = false;
  in_csi_ = false;
  saw_esc_ = false;
  esc_scratch_.clear();
  if (screen_) {
    vterm_screen_reset(screen_, 1);
  }
  revision_++;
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

VtCell VtEngine::ConvertCellLocked(int row, int col) const {
  VTermScreenCell raw{};
  VTermPos pos{row, col};
  vterm_screen_get_cell(screen_, pos, &raw);
  return FromVTermCell(screen_, raw);
}

VtGridSnapshot VtEngine::Snapshot(int scroll_offset) const {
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
  snap.scrollback_lines = alt_screen_ ? 0 : static_cast<int>(scrollback_.size());
  snap.scroll_offset = alt_screen_ ? 0 : std::clamp(scroll_offset, 0, snap.scrollback_lines);
  snap.revision = revision_;
  snap.title = title_;
  snap.cells.resize(static_cast<std::size_t>(rows_) * static_cast<std::size_t>(cols_));

  const int sb_count = snap.scrollback_lines;
  const int off = snap.scroll_offset;
  for (int r = 0; r < rows_; ++r) {
    // Virtual index from top of combined (scrollback + screen):
    // combined_row = (sb_count - off) + r
    const int combined_row = (sb_count - off) + r;
    if (combined_row < sb_count) {
      const auto& srow = scrollback_[static_cast<std::size_t>(combined_row)];
      for (int c = 0; c < cols_; ++c) {
        if (c < static_cast<int>(srow.cells.size())) {
          snap.cells[static_cast<std::size_t>(r) * cols_ + c] = srow.cells[c];
        } else {
          VtCell blank;
          blank.utf8 = " ";
          snap.cells[static_cast<std::size_t>(r) * cols_ + c] = blank;
        }
      }
    } else {
      const int screen_r = combined_row - sb_count;
      for (int c = 0; c < cols_; ++c) {
        snap.cells[static_cast<std::size_t>(r) * cols_ + c] =
            (screen_ && screen_r >= 0 && screen_r < rows_)
                ? ConvertCellLocked(screen_r, c)
                : VtCell{};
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
  out += "\x1b[0m\x1b[2J\x1b[H";

  auto emit_row = [&](const std::vector<VtCell>& row_cells, bool newline) {
    int last_non_blank = -1;
    for (int c = static_cast<int>(row_cells.size()) - 1; c >= 0; --c) {
      const auto& cell = row_cells[c];
      if ((cell.codepoint != 0x20 && cell.codepoint != 0) ||
          cell.bg_argb != 0 || cell.attrs != 0) {
        last_non_blank = c;
        break;
      }
    }
    uint32_t cur_fg = kDefaultFgArgb;
    uint32_t cur_bg = 0;
    uint16_t cur_attrs = 0;
    for (int c = 0; c <= last_non_blank; ++c) {
      const auto& cell = row_cells[c];
      if (cell.width == 0) continue;
      if (cell.fg_argb != cur_fg || cell.bg_argb != cur_bg || cell.attrs != cur_attrs) {
        char buf[96];
        std::string sgr = "\x1b[0";
        if (cell.attrs & kAttrBold) sgr += ";1";
        if (cell.attrs & kAttrItalic) sgr += ";3";
        if (cell.attrs & kAttrUnderline) sgr += ";4";
        if (cell.attrs & kAttrReverse) sgr += ";7";
        if (cell.attrs & kAttrStrike) sgr += ";9";
        if (cell.fg_argb != kDefaultFgArgb) {
          std::snprintf(buf, sizeof(buf), ";38;2;%u;%u;%u",
                        (cell.fg_argb >> 16) & 0xFF, (cell.fg_argb >> 8) & 0xFF,
                        cell.fg_argb & 0xFF);
          sgr += buf;
        }
        if (cell.bg_argb != 0) {
          std::snprintf(buf, sizeof(buf), ";48;2;%u;%u;%u",
                        (cell.bg_argb >> 16) & 0xFF, (cell.bg_argb >> 8) & 0xFF,
                        cell.bg_argb & 0xFF);
          sgr += buf;
        }
        sgr.push_back('m');
        out += sgr;
        cur_fg = cell.fg_argb;
        cur_bg = cell.bg_argb;
        cur_attrs = cell.attrs;
      }
      out += cell.utf8.empty() ? " " : cell.utf8;
    }
    if (cur_fg != kDefaultFgArgb || cur_bg != 0 || cur_attrs != 0) {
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

  if (alt_screen_) {
    out += "\x1b[?1049h\x1b[2J\x1b[H";
  }

  if (screen_) {
    std::vector<VtCell> row_buf(static_cast<std::size_t>(cols_));
    for (int r = 0; r < rows_; ++r) {
      for (int c = 0; c < cols_; ++c) {
        row_buf[c] = ConvertCellLocked(r, c);
      }
      if (alt_screen_) {
        char pos_buf[32];
        std::snprintf(pos_buf, sizeof(pos_buf), "\x1b[%d;1H", r + 1);
        out += pos_buf;
        emit_row(row_buf, false);
      } else {
        emit_row(row_buf, r + 1 < rows_);
      }
    }
  }

  if (bracketed_paste_) out += "\x1b[?2004h";
  if (app_cursor_keys_) out += "\x1b[?1h";
  if (!title_.empty()) {
    out += "\x1b]2;";
    out += title_;
    out.push_back('\x07');
  }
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
  std::string out;
  out.reserve(utf8.size() + 12);
  out += "\x1b[200~";
  out.append(utf8.data(), utf8.size());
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
      if (mods & kModAlt) return "\x1b\r";
      return "\r";
    case SpecialKey::ShiftEnter:
      // CSI u Shift+Enter recognized by Claude Code, Codex, Gemini CLI, Kitty/iTerm2/WezTerm.
      return "\x1b[13;2u";
    case SpecialKey::Escape: return "\x1b";
    case SpecialKey::Tab: return (mods & kModShift) ? "\x1b[Z" : "\t";
    case SpecialKey::ShiftTab: return "\x1b[Z";
    case SpecialKey::Backspace: return (mods & kModAlt) ? "\x1b\x7f" : "\x7f";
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
