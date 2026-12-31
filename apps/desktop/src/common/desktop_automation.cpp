#include "desktop_automation.h"

#include <algorithm>
#include <array>
#include <cctype>
#include <cmath>
#include <stdexcept>

namespace crossdesk {
namespace {
std::string NormalizeAsciiLower(std::string_view text) {
  while (!text.empty() && std::isspace(static_cast<unsigned char>(text.front()))) text.remove_prefix(1);
  while (!text.empty() && std::isspace(static_cast<unsigned char>(text.back()))) text.remove_suffix(1);
  std::string out;
  out.reserve(text.size());
  for (unsigned char ch : text) out.push_back(static_cast<char>(std::tolower(ch)));
  return out;
}
}  // namespace

bool IsKnownTerminalApp(std::string_view identifier) {
  if (identifier.empty()) return false;
  // Strip any leading path component (e.g., C:\...\warp.exe or /usr/bin/kitty).
  const auto slash = identifier.find_last_of("/\\");
  if (slash != std::string_view::npos) identifier.remove_prefix(slash + 1);
  std::string name = NormalizeAsciiLower(identifier);
  if (name.size() > 4 && name.compare(name.size() - 4, 4, ".exe") == 0) name.resize(name.size() - 4);
  if (name.empty()) return false;

  // Prefix matches for release channels (stable/preview/nightly/dev).
  if (name.rfind("dev.warp.warp", 0) == 0 || name.rfind("org.wezfurlong.wezterm", 0) == 0 ||
      name.rfind("com.github.wez.wezterm", 0) == 0 || name.rfind("com.termius", 0) == 0 ||
      name.rfind("com.googlecode.iterm2", 0) == 0 || name.rfind("com.mitchellh.ghostty", 0) == 0) {
    return true;
  }

  static constexpr std::string_view kKnownTerminals[] = {
      // macOS bundle IDs & executable names
      "com.apple.terminal",
      "org.alacritty",
      "net.kovidgoyal.kitty",
      "org.tabby",
      "co.zeit.hyper",
      "com.raphaelamorim.rio",
      "dev.commandline.waveterm",
      "com.electerm.electerm",
      "org.electerm.electerm",
      "com.kingtoolbox.windterm",
      "com.panic.prompt",
      "com.panic.prompt3",
      "iterm2",
      "terminal",
      // Cross-platform / Windows / Linux terminal executables & WM_CLASS names
      "warp",
      "warp-stable",
      "warp-preview",
      "warp-nightly",
      "warp-terminal",
      "windowsterminal",
      "conhost",
      "openconsole",
      "cmd",
      "powershell",
      "pwsh",
      "wezterm",
      "wezterm-gui",
      "alacritty",
      "ghostty",
      "kitty",
      "foot",
      "rio",
      "tabby",
      "hyper",
      "waveterm",
      "wave",
      "mintty",
      "conemu",
      "conemu64",
      "conemuc",
      "cmder",
      "fluentterminal",
      "mobaxterm",
      "xshell",
      "xshellcore",
      "finalshell",
      "electerm",
      "windterm",
      "termius",
      "putty",
      "securecrt",
      "gnome-terminal",
      "gnome-terminal-server",
      "kgx",
      "gnome-console",
      "ptyxis",
      "konsole",
      "yakuake",
      "xfce4-terminal",
      "mate-terminal",
      "lxterminal",
      "qterminal",
      "tilix",
      "terminator",
      "guake",
      "tilda",
      "sakura",
      "terminology",
      "st",
      "xterm",
      "uxterm",
      "urxvt",
      "rxvt",
  };
  for (const auto candidate : kKnownTerminals) {
    if (name == candidate) return true;
  }
  return false;
}

bool IsEmbeddedTerminalHint(std::string_view label) {
  if (label.empty()) return false;
  const std::string lower = NormalizeAsciiLower(label);
  if (lower.find("xterm") != std::string::npos || lower.find("jbterminal") != std::string::npos ||
      lower.find("integrated terminal") != std::string::npos ||
      lower.find("terminal input") != std::string::npos ||
      lower.find("终端") != std::string::npos ||
      lower.find("ターミナル") != std::string::npos ||
      lower.find("터미널") != std::string::npos) {
    return true;
  }
  if (lower == "terminal" || lower.rfind("terminal ", 0) == 0 ||
      lower.rfind("terminal:", 0) == 0 || lower.rfind("terminal-", 0) == 0) {
    return true;
  }
  return false;
}

bool IsPointInTerminalContentRect(int x, int y, int left, int top, int right, int bottom,
                                  float scale) {
  const int width = right - left;
  const int height = bottom - top;
  if (width <= 0 || height <= 0) return false;
  const float s = (std::isfinite(scale) && scale > 0.25f && scale <= 8.0f) ? scale : 1.0f;
  const int edge = std::max(0, int(std::lround(6.0f * s)));
  const int top_chrome = std::max(0, int(std::lround(44.0f * s)));
  const int min_content_w = std::max(1, int(std::lround(40.0f * s)));
  const int min_content_h = std::max(1, int(std::lround(24.0f * s)));

  const int inset_x = (width >= 2 * edge + min_content_w) ? edge : 0;
  const int inset_top = (height >= top_chrome + edge + min_content_h) ? top_chrome : 0;
  const int inset_bottom = (height >= inset_top + edge + min_content_h) ? edge : 0;
  return x >= left + inset_x && x < right - inset_x &&
         y >= top + inset_top && y < bottom - inset_bottom;
}

using nlohmann::json;
std::string DesktopText(std::string text, size_t limit) {
  if (text.size() > limit) {
    while (limit && (static_cast<unsigned char>(text[limit]) & 0xc0) == 0x80) --limit;
    text.resize(limit);
  }
  for (auto& character : text) if (static_cast<unsigned char>(character) < 32 && character != '\n') character = ' ';
  return json::parse(json(text).dump(-1, ' ', false, json::error_handler_t::replace)).get<std::string>();
}
json DesktopAutomation::Execute(const std::string& owner, const json& request) {
  const auto now = std::chrono::steady_clock::now();
  while (!snapshots_.empty() && snapshots_.front().expires <= now) snapshots_.pop_front();
  const auto operation = request.at("operation").get<std::string>();
  if (operation == "capabilities") return DesktopCapabilities();
  if (operation == "launch" || operation == "open_url") {
    const auto value = request.at(operation == "launch" ? "application" : "url").get<std::string>();
    if (value.empty() || value.size() > 4096 || value.find_first_of("\r\n") != std::string::npos ||
        value.find('\0') != std::string::npos) throw std::invalid_argument("INVALID_ARGUMENT");
    if (operation == "launch") return DesktopLaunch(value);
    if (value.rfind("https://", 0) != 0 && value.rfind("http://", 0) != 0)
      throw std::invalid_argument("INVALID_URL");
    return DesktopOpenUrl(value);
  }
  DesktopItem item;
  auto found = snapshots_.end();
  if (request.contains("snapshot_id")) {
    const auto id = request.at("snapshot_id").get<std::string>();
    found = std::find_if(snapshots_.begin(), snapshots_.end(), [&](const auto& snapshot) {
      return snapshot.id == id && snapshot.owner == owner;
    });
    if (found == snapshots_.end()) throw std::invalid_argument("STALE_UI_SNAPSHOT");
    const int index = request.at("element_id").get<int>();
    if (index < 0 || size_t(index) >= found->content.items.size()) throw std::invalid_argument("INVALID_ELEMENT");
    item = found->content.items[size_t(index)];
  }
  if (operation == "windows" || operation == "tree") {
    const int limit = request.value("max_nodes", 128), depth = request.value("max_depth", 8);
    const int pid = request.value("pid", 0);
    if (limit < 1 || limit > 128 || depth < 0 || depth > 16 || pid < 0)
      throw std::invalid_argument("INVALID_ARGUMENT");
    DesktopSnapshot content;
    if (operation == "windows") content = DesktopWindows();
    else if (found != snapshots_.end()) {
      if (!item.inspect) throw std::invalid_argument("UNSUPPORTED_OPERATION");
      content = item.inspect(limit, depth);
    } else content = DesktopTree(pid, limit, depth);
    json elements = json::array();
    size_t bytes = 0;
    for (size_t index = 0; index < content.items.size(); ++index) {
      auto data = content.items[index].data;
      data["element_id"] = index;
      bytes += data.dump(-1, ' ', false, json::error_handler_t::replace).size();
      if (bytes > 48000 || index >= 128) { content.truncated = true; content.items.resize(index); break; }
      elements.push_back(std::move(data));
    }
    const auto id = "ui_" + std::to_string(++sequence_);
    if (snapshots_.size() >= 8) snapshots_.pop_front();
    const bool truncated = content.truncated;
    snapshots_.push_back({id, owner, now + std::chrono::seconds(30), std::move(content)});
    return {{"snapshot_id", id}, {"expires_in_ms", 30000}, {"elements", elements},
      {"truncated", truncated}, {"coordinate_space", "desktop_native"}};
  }
  if (operation != "activate" && operation != "press" && operation != "focus" && operation != "set_value")
    throw std::invalid_argument("UNSUPPORTED_OPERATION");
  if (found == snapshots_.end() || !item.perform) throw std::invalid_argument("INVALID_ELEMENT");
  const auto value = request.value("value", std::string{});
  if (value.size() > 16384 || value.find('\0') != std::string::npos) throw std::invalid_argument("INVALID_ARGUMENT");
  if (item.data.value("secure", false)) throw std::invalid_argument("SECURE_ELEMENT");
  // The next operation must inspect the resulting UI again, even if an OS
  // provider returns an uncertain result after accepting a mutation.
  snapshots_.erase(found);
  return item.perform(operation, value);
}
#if defined(__OHOS__)
json DesktopCapabilities() { return {{"available", false}}; }
DesktopSnapshot DesktopWindows() { throw std::runtime_error("UI_AUTOMATION_UNSUPPORTED"); }
DesktopSnapshot DesktopTree(int, int, int) { throw std::runtime_error("UI_AUTOMATION_UNSUPPORTED"); }
json DesktopLaunch(const std::string&) { throw std::runtime_error("UI_AUTOMATION_UNSUPPORTED"); }
json DesktopOpenUrl(const std::string&) { throw std::runtime_error("UI_AUTOMATION_UNSUPPORTED"); }
#endif
} // namespace crossdesk
