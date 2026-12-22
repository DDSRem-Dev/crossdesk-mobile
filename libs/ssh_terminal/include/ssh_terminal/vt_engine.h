#ifndef CROSSDESK_SSH_TERMINAL_VT_ENGINE_H_
#define CROSSDESK_SSH_TERMINAL_VT_ENGINE_H_

#include <cstddef>
#include <cstdint>
#include <deque>
#include <functional>
#include <mutex>
#include <string>
#include <string_view>
#include <vector>

struct VTerm;
struct VTermScreen;

namespace crossdesk::ssh_term {

enum CellAttr : uint16_t {
  kAttrNone = 0,
  kAttrBold = 1 << 0,
  kAttrItalic = 1 << 1,
  kAttrUnderline = 1 << 2,
  kAttrStrike = 1 << 3,
  kAttrReverse = 1 << 4,
  kAttrBlink = 1 << 5,
  kAttrFaint = 1 << 6,
};

enum class SpecialKey : int32_t {
  Enter = 1,
  ShiftEnter = 2,
  Escape = 3,
  Tab = 4,
  ShiftTab = 5,
  Backspace = 6,
  Delete = 7,
  Up = 8,
  Down = 9,
  Left = 10,
  Right = 11,
  Home = 12,
  End = 13,
  PageUp = 14,
  PageDown = 15,
  Insert = 16,
  F1 = 17,
  F2 = 18,
  F3 = 19,
  F4 = 20,
  F5 = 21,
  F6 = 22,
  F7 = 23,
  F8 = 24,
  F9 = 25,
  F10 = 26,
  F11 = 27,
  F12 = 28,
};

enum KeyMod : uint32_t {
  kModNone = 0,
  kModShift = 1 << 0,
  kModAlt = 1 << 1,
  kModCtrl = 1 << 2,
};

struct VtCell {
  uint32_t codepoint = 0x20;  // Primary Unicode codepoint (space if empty)
  std::string utf8;           // Full UTF-8 grapheme (including combining marks if any)
  uint8_t width = 1;          // 1 normal, 2 wide CJK, 0 continuation cell
  uint32_t fg_argb = 0xFFE6EDF7;
  uint32_t bg_argb = 0x00000000;  // 0 = default terminal background
  uint16_t attrs = kAttrNone;
};

struct VtGridSnapshot {
  int cols = 80;
  int rows = 24;
  int cursor_row = 0;
  int cursor_col = 0;
  bool cursor_visible = true;
  int cursor_shape = 1;  // 1=block, 2=underline, 3=bar
  bool alt_screen = false;
  bool bracketed_paste = false;
  int scrollback_lines = 0;
  int scroll_offset = 0;  // 0 = live bottom, >0 = lines scrolled up into history
  uint64_t revision = 0;
  std::string title;
  std::vector<VtCell> cells;  // size == rows * cols, row-major
};

class VtEngine {
 public:
  static constexpr std::size_t kMaxScrollbackLines = 3000;
  static constexpr uint32_t kDefaultFgArgb = 0xFFE6EDF7;
  static constexpr uint32_t kDefaultBgArgb = 0xFF070D16;

  VtEngine(int cols = 80, int rows = 24);
  ~VtEngine();

  VtEngine(const VtEngine&) = delete;
  VtEngine& operator=(const VtEngine&) = delete;

  void SetCallbacks(std::function<void(std::string_view)> on_output_reply,
                    std::function<void(std::string_view)> on_osc_clipboard,
                    std::function<void(std::string_view)> on_title_changed,
                    std::function<void()> on_bell);

  void Feed(std::string_view bytes);
  void Resize(int cols, int rows);
  void Reset();

  int Cols() const;
  int Rows() const;
  bool AltScreen() const;
  bool BracketedPaste() const;
  int ScrollbackCount() const;
  uint64_t Revision() const;
  std::string Title() const;

  // Snapshot visible viewport at |scroll_offset| lines above live bottom.
  VtGridSnapshot Snapshot(int scroll_offset = 0) const;

  // Extract plain UTF-8 text from visible viewport selection range (inclusive).
  std::string ExtractText(int scroll_offset, int start_row, int start_col,
                          int end_row, int end_col) const;

  // Emit ANSI/TrueColor reconstruction sequence (scrollback tail + visible grid + cursor + modes)
  // for zero-garble P2P reconnect hydration.
  std::string SerializeAnsiSnapshot(int max_scrollback_tail = 120) const;

  // Wraps text with ESC[200~ ... ESC[201~ when remote app enabled bracketed paste (?2004h).
  std::string WrapPaste(std::string_view utf8) const;

  // Encodes special keys / mobile extra-key bar taps to xterm/VT sequences.
  std::string EncodeSpecialKey(SpecialKey key, uint32_t mods = kModNone) const;

  // Encodes a single ASCII/UTF-8 character with optional sticky Ctrl/Alt modifiers.
  std::string EncodeModifiedInput(std::string_view utf8, uint32_t mods) const;

 private:
  struct ScrollRow {
    std::vector<VtCell> cells;
  };

  void InitVTermLocked(int cols, int rows);
  void DestroyVTermLocked();
  void ParseOscAndPrivateModesLocked(std::string_view bytes);
  VtCell ConvertCellLocked(int row, int col) const;

  friend struct VtVTermGlue;

  mutable std::mutex mutex_;
  VTerm* vt_ = nullptr;
  VTermScreen* screen_ = nullptr;
  int cols_ = 80;
  int rows_ = 24;
  int cursor_row_ = 0;
  int cursor_col_ = 0;
  bool cursor_visible_ = true;
  int cursor_shape_ = 1;
  bool alt_screen_ = false;
  bool bracketed_paste_ = false;
  bool app_cursor_keys_ = false;
  uint64_t revision_ = 1;
  std::string title_;
  std::deque<ScrollRow> scrollback_;

  // Lightweight incremental parser for ?2004h/l, ?1h/l, and OSC 52 clipboard.
  std::string esc_scratch_;
  bool in_osc_ = false;
  bool in_csi_ = false;
  bool saw_esc_ = false;

  std::function<void(std::string_view)> on_output_reply_;
  std::function<void(std::string_view)> on_osc_clipboard_;
  std::function<void(std::string_view)> on_title_changed_;
  std::function<void()> on_bell_;
};

}  // namespace crossdesk::ssh_term

#endif  // CROSSDESK_SSH_TERMINAL_VT_ENGINE_H_
