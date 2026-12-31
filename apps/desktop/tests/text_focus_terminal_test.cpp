#include <cassert>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <iostream>
#include <vector>

#include "desktop_automation.h"
#include "runtime/caret_blink_detector.h"

namespace {

using crossdesk::CaretBlinkDetector;
using crossdesk::IsEmbeddedTerminalHint;
using crossdesk::IsKnownTerminalApp;
using crossdesk::IsPointInTerminalContentRect;
using Clock = CaretBlinkDetector::Clock;
using namespace std::chrono_literals;

MiniRtcVideoFrame MakeFrame(std::vector<uint8_t>& luma, int width, int height) {
  MiniRtcVideoFrame frame{};
  frame.data = reinterpret_cast<const char*>(luma.data());
  frame.size = luma.size();
  frame.width = static_cast<unsigned int>(width);
  frame.height = static_cast<unsigned int>(height);
  return frame;
}

void FillRect(std::vector<uint8_t>& luma, int stride, int left, int top, int w, int h,
              uint8_t value) {
  for (int y = top; y < top + h; ++y) {
    for (int x = left; x < left + w; ++x) {
      luma[size_t(y) * stride + x] = value;
    }
  }
}

bool RunBlinkSequence(int frame_w, int frame_h, float scale, float tap_x, float tap_y,
                      int caret_x, int caret_y, int caret_w, int caret_h,
                      bool invert_inner_glyph = false) {
  const int stride = frame_w;
  std::vector<uint8_t> frame_a(size_t(frame_w) * frame_h, 24);
  std::vector<uint8_t> frame_b = frame_a;

  // Optionally place a glyph inside the cell so phase B has mixed polarity.
  if (invert_inner_glyph) {
    FillRect(frame_a, stride, caret_x + 2, caret_y + 3, caret_w - 4, caret_h - 6, 220);
    FillRect(frame_b, stride, caret_x, caret_y, caret_w, caret_h, 220);
    FillRect(frame_b, stride, caret_x + 2, caret_y + 3, caret_w - 4, caret_h - 6, 24);
  } else {
    FillRect(frame_b, stride, caret_x, caret_y, caret_w, caret_h, 230);
  }

  CaretBlinkDetector detector;
  CaretBlinkDetector::Display display{int(frame_w / scale), int(frame_h / scale), scale};
  const auto t0 = Clock::now();
  const auto observe = [&](std::vector<uint8_t>& buf, std::chrono::milliseconds offset) {
    CaretBlinkDetector::Sample sample;
    const auto frame = MakeFrame(buf, frame_w, frame_h);
    assert(sample.Capture(frame, display, tap_x, tap_y, t0 + offset));
    return detector.Observe(sample);
  };

  // Baseline settles (>120ms), switches to B, holds for 480ms, switches back to A.
  assert(!observe(frame_a, 0ms));
  assert(!observe(frame_a, 140ms));
  assert(!observe(frame_b, 200ms));
  assert(!observe(frame_b, 460ms));
  return observe(frame_a, 680ms);
}

void TestTerminalAppIdentifiers() {
  // macOS bundle IDs & executable names
  assert(IsKnownTerminalApp("dev.warp.Warp-Stable"));
  assert(IsKnownTerminalApp("dev.warp.Warp-Preview"));
  assert(IsKnownTerminalApp("dev.warp.Warp-Nightly"));
  assert(IsKnownTerminalApp("com.apple.Terminal"));
  assert(IsKnownTerminalApp("com.googlecode.iterm2"));
  assert(IsKnownTerminalApp("com.mitchellh.ghostty"));
  assert(IsKnownTerminalApp("org.alacritty"));
  assert(IsKnownTerminalApp("com.github.wez.wezterm"));
  assert(IsKnownTerminalApp("net.kovidgoyal.kitty"));
  assert(IsKnownTerminalApp("org.tabby"));

  // Windows paths & executables
  assert(IsKnownTerminalApp(R"(C:\Program Files\Warp\warp.exe)"));
  assert(IsKnownTerminalApp(R"(C:\Program Files\WindowsApps\Microsoft.WindowsTerminal\WindowsTerminal.exe)"));
  assert(IsKnownTerminalApp("conhost.exe"));
  assert(IsKnownTerminalApp("OpenConsole.exe"));
  assert(IsKnownTerminalApp("wezterm-gui.exe"));
  assert(IsKnownTerminalApp("mintty.exe"));
  assert(IsKnownTerminalApp("pwsh.exe"));

  // Linux WM_CLASS & app names
  assert(IsKnownTerminalApp("warp-terminal"));
  assert(IsKnownTerminalApp("gnome-terminal-server"));
  assert(IsKnownTerminalApp("konsole"));
  assert(IsKnownTerminalApp("xfce4-terminal"));
  assert(IsKnownTerminalApp("foot"));
  assert(IsKnownTerminalApp("org.wezfurlong.wezterm"));

  // Non-terminal apps must NEVER match
  assert(!IsKnownTerminalApp(""));
  assert(!IsKnownTerminalApp("com.google.Chrome"));
  assert(!IsKnownTerminalApp("com.tencent.qq"));
  assert(!IsKnownTerminalApp("com.microsoft.VSCode"));
  assert(!IsKnownTerminalApp("com.todesktop.230313mzl4w4u92"));  // Cursor
  assert(!IsKnownTerminalApp("chrome.exe"));
  assert(!IsKnownTerminalApp("explorer.exe"));
  assert(!IsKnownTerminalApp("watermark.exe"));
  assert(!IsKnownTerminalApp("determination"));
}

void TestEmbeddedTerminalHints() {
  assert(IsEmbeddedTerminalHint("xterm-helper-textarea"));
  assert(IsEmbeddedTerminalHint("Terminal 1"));
  assert(IsEmbeddedTerminalHint("Terminal input"));
  assert(IsEmbeddedTerminalHint("Integrated Terminal"));
  assert(IsEmbeddedTerminalHint("终端 1"));
  assert(IsEmbeddedTerminalHint("ターミナル"));
  assert(IsEmbeddedTerminalHint("터미널"));
  assert(IsEmbeddedTerminalHint("JBTerminalPanel"));

  assert(!IsEmbeddedTerminalHint(""));
  assert(!IsEmbeddedTerminalHint("Address and search bar"));
  assert(!IsEmbeddedTerminalHint("Search"));
  assert(!IsEmbeddedTerminalHint("Message input"));
}

void TestTerminalContentRect() {
  // Window [100, 50, 900, 650] at 1x scale:
  // Top chrome inset = 44 (y >= 94), edge = 6 (x in [106, 894), y < 644).
  assert(!IsPointInTerminalContentRect(400, 70, 100, 50, 900, 650, 1.0f));   // titlebar/tabs
  assert(!IsPointInTerminalContentRect(400, 93, 100, 50, 900, 650, 1.0f));   // top chrome boundary
  assert(IsPointInTerminalContentRect(400, 94, 100, 50, 900, 650, 1.0f));    // content top
  assert(IsPointInTerminalContentRect(400, 600, 100, 50, 900, 650, 1.0f));   // prompt area
  assert(!IsPointInTerminalContentRect(102, 300, 100, 50, 900, 650, 1.0f));  // left border
  assert(!IsPointInTerminalContentRect(897, 300, 100, 50, 900, 650, 1.0f));  // right border
  assert(!IsPointInTerminalContentRect(400, 646, 100, 50, 900, 650, 1.0f));  // bottom border
  assert(!IsPointInTerminalContentRect(50, 300, 100, 50, 900, 650, 1.0f));   // outside window

  // HiDPI 2x scaling on Windows/Linux (top chrome = 88px, edge = 12px)
  assert(!IsPointInTerminalContentRect(500, 120, 100, 50, 1700, 1250, 2.0f));
  assert(IsPointInTerminalContentRect(500, 140, 100, 50, 1700, 1250, 2.0f));
}

void TestCaretBlinkShapes() {
  // 1. Classic thin vertical I-beam cursor (2x18 at 1x) -> MUST detect.
  assert(RunBlinkSequence(400, 300, 1.0f, 0.5f, 0.5f, 198, 142, 2, 18));

  // 2. Solid monospace block cursor (9x18 at 1x) -> MUST detect.
  assert(RunBlinkSequence(400, 300, 1.0f, 0.5f, 0.5f, 190, 142, 9, 18));

  // 3. Reverse-video block cursor over a glyph (10x20 at 1x) -> MUST detect.
  assert(RunBlinkSequence(400, 300, 1.0f, 0.5f, 0.5f, 192, 140, 10, 20, true));

  // 4. Retina 2x block cursor (18x36 physical = 9x18 logical) -> MUST detect.
  assert(RunBlinkSequence(800, 600, 2.0f, 0.5f, 0.5f, 390, 282, 18, 36));

  // 5. Underline cursor (9x2 at baseline 12pt below tap) -> MUST detect.
  assert(RunBlinkSequence(400, 300, 1.0f, 0.5f, 0.5f, 196, 162, 9, 2));

  // 6. Square 10x10 icon blink (aspect ratio 1:1) -> MUST reject.
  assert(!RunBlinkSequence(400, 300, 1.0f, 0.5f, 0.5f, 195, 145, 10, 10));

  // 7. Large 24x24 animation / spinner -> MUST reject.
  assert(!RunBlinkSequence(400, 300, 1.0f, 0.5f, 0.5f, 190, 140, 24, 24));
}

}  // namespace

int main() {
  TestTerminalAppIdentifiers();
  TestEmbeddedTerminalHints();
  TestTerminalContentRect();
  TestCaretBlinkShapes();
  std::cout << "text_focus_terminal_test passed\n";
  return 0;
}
