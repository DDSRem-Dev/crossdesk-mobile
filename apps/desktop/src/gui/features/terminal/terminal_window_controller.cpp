#include "features/terminal/terminal_window_controller.h"

#include "application/window_presentation.h"
#include "ui/ui_localization.h"
#include "ui/ui_theme.h"

#if defined(__APPLE__)
#include "platform/window_drag.h"
#include <spawn.h>
#include <sys/wait.h>
extern char** environ;
#elif defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <shellapi.h>
#include "platform/windows/gui/stream_titlebar.h"
#include "platform/windows/gui/window_icons.h"
#else
#include <spawn.h>
extern char** environ;
#endif

extern unsigned char fa_solid_900_ttf[];
extern unsigned int fa_solid_900_ttf_len;

#include <SDL3/SDL_clipboard.h>
#include <tinyfiledialogs.h>

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <sstream>
#include <thread>
#include <unordered_set>

namespace crossdesk::terminal_ui {

namespace {

slint::SharedString S(std::string_view v) { return slint::SharedString(v); }

slint::Color ArgbColor(uint32_t argb) {
  return slint::Color::from_argb_encoded(argb);
}

std::string FormatBytes(uint64_t bytes) {
  const char* units[] = {"B", "KB", "MB", "GB"};
  double val = static_cast<double>(bytes);
  int u = 0;
  while (val >= 1024.0 && u < 3) {
    val /= 1024.0;
    ++u;
  }
  char buf[64];
  std::snprintf(buf, sizeof(buf), u ? "%.1f %s" : "%.0f %s", val, units[u]);
  return buf;
}

std::string ParentPath(const std::string& p) {
  if (p.empty() || p == "." || p == "/" || p == "~") return "/";
  std::string s = p;
  while (s.size() > 1 && s.back() == '/') s.pop_back();
  const auto slash = s.find_last_of('/');
  if (slash == std::string::npos || slash == 0) return "/";
  return s.substr(0, slash);
}

bool ContainsInsensitive(std::string_view haystack, std::string_view needle) {
  if (needle.empty()) return true;
  const std::string h = ssh_term::ToLowerAscii(haystack);
  const std::string n = ssh_term::ToLowerAscii(needle);
  return h.find(n) != std::string::npos;
}

std::string AuthKindLabel(ssh_term::SshAuthKind kind, int lang) {
  switch (kind) {
    case ssh_term::SshAuthKind::PrivateKey: return localization::LiteralOrKey("私钥", lang);
    case ssh_term::SshAuthKind::KeyboardInteractive: return "2FA";
    case ssh_term::SshAuthKind::Agent: return "Agent";
    case ssh_term::SshAuthKind::Password:
    default: return localization::LiteralOrKey("密码", lang);
  }
}

void OpenExternalUrlSafe(const std::string& url) {
  if (url.rfind("http://", 0) != 0 && url.rfind("https://", 0) != 0) return;
  for (unsigned char ch : url) {
    if (ch <= 0x20 || ch == 0x7F || ch == '"' || ch == '\'' || ch == '`' || ch == '$') return;
  }
#if defined(_WIN32)
  ShellExecuteA(nullptr, "open", url.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
#elif defined(__APPLE__)
  pid_t pid = 0;
  char cmd[] = "/usr/bin/open";
  std::string copy = url;
  char* argv[] = {cmd, copy.data(), nullptr};
  (void)posix_spawn(&pid, cmd, nullptr, nullptr, argv, environ);
#else
  pid_t pid = 0;
  char cmd[] = "xdg-open";
  std::string copy = url;
  char* argv[] = {cmd, copy.data(), nullptr};
  (void)posix_spawnp(&pid, cmd, nullptr, nullptr, argv, environ);
#endif
}

bool IsWordChar(const std::string& utf8) {
  if (utf8.empty()) return false;
  if (utf8.size() > 1) return true;  // Treat non-ASCII / CJK as word chars
  const unsigned char c = static_cast<unsigned char>(utf8[0]);
  return std::isalnum(c) || c == '_' || c == '-' || c == '.' || c == '/' || c == ':' || c == '@';
}

// Per-host editor shell index: 0=auto(""), 1..10=presets, 11=custom (Decision 3A: no dangling global SSH shell).
constexpr const char* kEditorShellPresets[] = {
    "", "system", "pwsh", "powershell", "cmd", "wsl", "git-bash", "zsh", "bash", "fish", "sh",
};
constexpr int kEditorShellCustomIndex = 11;

void ApplyShellSpecToEditor(const slint::ComponentHandle<ui::TerminalWindow>& window,
                            const std::string& spec) {
  const std::string trimmed = ssh_term::TrimShellSpec(spec);
  const std::string lower = ssh_term::ToLowerAscii(trimmed);
  if (lower.empty() || lower == "auto") {
    window->set_edit_shell_index(0);
    window->set_edit_shell_custom(S(""));
    return;
  }
  for (int i = 1; i < kEditorShellCustomIndex; ++i) {
    if (lower == kEditorShellPresets[i]) {
      window->set_edit_shell_index(i);
      window->set_edit_shell_custom(S(""));
      return;
    }
  }
  window->set_edit_shell_index(kEditorShellCustomIndex);
  window->set_edit_shell_custom(S(trimmed));
}

std::string ReadShellSpecFromEditor(const slint::ComponentHandle<ui::TerminalWindow>& window) {
  const int idx = window->get_edit_shell_index();
  if (idx <= 0) return {};
  if (idx < kEditorShellCustomIndex) return kEditorShellPresets[idx];
  return ssh_term::TrimShellSpec(std::string(window->get_edit_shell_custom()));
}

bool IsValidRemoteLeafName(const std::string& name) {
  if (name.empty() || name == "." || name == "..") return false;
  for (char c : name) {
    if (c == '/' || c == '\\' || c == '\0') return false;
  }
  return true;
}

bool IsStandaloneModifierKey(const std::string& t) {
  if (t.size() == 1) {
    const unsigned char b = static_cast<unsigned char>(t[0]);
    if (b >= 0x10 && b <= 0x18) return true;  // Slint Shift/Control/Alt/Meta/CapsLock codes
  }
  // Slint Private-Use modifier keys U+F72F..U+F74F (UTF-8: EF 9C AF .. EF 9D 8F)
  if (t.size() == 3 && static_cast<unsigned char>(t[0]) == 0xEF) {
    const unsigned char b1 = static_cast<unsigned char>(t[1]);
    const unsigned char b2 = static_cast<unsigned char>(t[2]);
    if ((b1 == 0x9C && b2 >= 0xAF) || (b1 == 0x9D && b2 <= 0x8F)) return true;
  }
  return false;
}

int DigitFromShiftedKey(char c) {
  if (c >= '1' && c <= '9') return c - '1';
  switch (c) {
    case '!': return 0;
    case '@': return 1;
    case '#': return 2;
    case '$': return 3;
    case '%': return 4;
    case '^': return 5;
    case '&': return 6;
    case '*': return 7;
    case '(': return 8;
    default: return -1;
  }
}

}  // namespace

TerminalWindowController::TerminalWindowController(std::filesystem::path config_dir)
    : store_(std::move(config_dir)) {
  const auto prefs = store_.UiPrefs();
  font_size_px_ = std::clamp(prefs.font_size_px, 11, 24);

  ssh_term::TerminalManagerCallbacks cbs;
  cbs.on_grid_dirty = [this](int32_t) { grid_dirty_.store(true); };
  cbs.on_tab_updated = [this](const ssh_term::TerminalTabInfo&) {
    tabs_dirty_.store(true);
    grid_dirty_.store(true);
  };
  cbs.on_osc_clipboard = [this, alive = alive_](int32_t, const std::string& text) {
    if (!alive->load()) return;
    PostUiTask([this, alive, text] {
      if (!alive->load()) return;
      SDL_SetClipboardText(text.c_str());
      ShowToast(Tr("已通过 OSC 52 同步远端剪贴板"));
    });
  };
  cbs.on_send_p2p_frame_for_device = [this](const std::string& device_id,
                                            const std::vector<char>& frame) {
    SendP2pFrameFn fn;
    {
      std::lock_guard lock(p2p_mutex_);
      const std::string key = device_id.empty() ? active_p2p_device_id_ : device_id;
      if (auto it = p2p_bindings_.find(key); it != p2p_bindings_.end()) {
        fn = it->second.send_frame;
      } else if (device_id.empty() && !p2p_bindings_.empty()) {
        // Only fall back when caller explicitly did not scope a device_id (never cross-route!).
        fn = p2p_bindings_.begin()->second.send_frame;
      }
    }
    if (fn) fn(frame);
  };
  cbs.on_send_p2p_oob_signal_for_device = [this](const std::string& device_id,
                                                 uint16_t term_num, int32_t sig) {
    SendP2pOobSignalFn fn;
    {
      std::lock_guard lock(p2p_mutex_);
      const std::string key = device_id.empty() ? active_p2p_device_id_ : device_id;
      if (auto it = p2p_bindings_.find(key); it != p2p_bindings_.end()) {
        fn = it->second.send_signal;
      } else if (device_id.empty() && !p2p_bindings_.empty()) {
        fn = p2p_bindings_.begin()->second.send_signal;
      }
    }
    if (fn) fn(term_num, sig);
  };
  cbs.on_p2p_list_updated = [this, alive = alive_](const std::string&) {
    if (!alive->load()) return;
    PostUiTask([this, alive] {
      if (!alive->load()) return;
      SyncP2pSessionsModel();
    });
  };
  mgr_.SetCallbacks(std::move(cbs));

  last_scale_factor_ = std::max(1.0f, window_->window().scale_factor());
  renderer_.ConfigureFont(font_size_px_, last_scale_factor_);

  window_->window().window_handle().register_font_from_data(
      fa_solid_900_ttf, fa_solid_900_ttf_len);
  window_->window().set_size(slint::LogicalSize(
      {static_cast<float>(std::clamp(prefs.window_width, 760, 3840)),
       static_cast<float>(std::clamp(prefs.window_height, 480, 2160))}));
  window_->set_font_size_px(font_size_px_);
#if defined(__APPLE__)
  window_->set_shortcut_mod(S("⌘"));
#else
  window_->set_shortcut_mod(S("Ctrl+Shift+"));
#endif
  window_->set_active_grid_size(S(std::to_string(last_cols_) + "×" + std::to_string(last_rows_)));
  window_->window().on_close_requested([this] {
    PersistUiPrefs();
    // Cancel any pending headless P2P negotiation so the window never pops back up 12s later!
    if (pending_headless_.has_value()) {
      const std::string pending_id = pending_headless_->device_id;
      pending_headless_.reset();
      window_->set_headless_connecting_label(S(""));
      if (lookup_session_ && close_headless_p2p_) {
        if (auto s = lookup_session_(pending_id); s && s->terminal_only_.load()) {
          close_headless_p2p_(s->remote_id_);
        }
      }
    }
    show_pending_ = false;
    window_->hide();
    ScheduleHeadlessP2pCloseIfIdle(false);
    return slint::CloseRequestResponse::KeepWindowShown;
  });

  BindWindowCallbacks();
  SyncHostsModel();
  SyncSnippetsModel();
  SyncTabsModel();
}

TerminalWindowController::~TerminalWindowController() { Shutdown(); }

void TerminalWindowController::Shutdown() {
  alive_->store(false);
  ssh_term::SetMessageTranslator({});
  if (sftp_transfer_cancel_) sftp_transfer_cancel_->store(true);
  PersistUiPrefs();
  for (const auto& t : mgr_.ListTabs()) {
    mgr_.CloseTab(t.tab_id, false);
  }
  show_pending_ = false;
  window_->hide();
}

void TerminalWindowController::PersistUiPrefs() {
  TerminalUiPrefs p = store_.UiPrefs();
  p.font_size_px = font_size_px_;
  const auto sz = window_->window().size();
  const float sf = std::max(0.5f, window_->window().scale_factor());
  const int logical_w = static_cast<int>(std::round(static_cast<float>(sz.width) / sf));
  const int logical_h = static_cast<int>(std::round(static_cast<float>(sz.height) / sf));
  if (logical_w >= 760 && logical_h >= 480) {
    p.window_width = logical_w;
    p.window_height = logical_h;
  }
  store_.SaveUiPrefs(p);
}

void TerminalWindowController::SetTheme(ThemePreference preference) {
  ui_theme::Apply(window_, preference);
#if defined(_WIN32)
  ConfigureWindowsWindowIcons(window_->window().win32_hwnd());
  ConfigureWindowsNativeTitlebar(window_);
#endif
  renderer_.InvalidateCache();
  RenderActiveGrid(true);
}

std::string TerminalWindowController::Tr(const char* key) const {
  return localization::LiteralOrKey(key, language_->load());
}

std::string TerminalWindowController::Fmt(
    const char* key, std::initializer_list<std::string_view> args) const {
  return localization::Format(key, language_->load(), args);
}

void TerminalWindowController::SetLanguage(int language_index) {
  const int lang = ui_localization::ApplyTerminalWindowStrings(window_, language_index);
  language_->store(lang);
  auto lang_ref = language_;
  ssh_term::SetMessageTranslator([lang_ref](const std::string& key) {
    return localization::LiteralOrKey(key, lang_ref->load());
  });
  SyncTabsModel();
  SyncHostsModel();
  SyncSftpModel();
  SyncSnippetsModel();
  SyncForwardsModel();
  SyncP2pSessionsModel();
}

void TerminalWindowController::SetDefaultShell(std::string shell) {
  const std::string trimmed = ssh_term::TrimShellSpec(shell);
  default_shell_ = trimmed.empty() ? "auto" : trimmed;
}

void TerminalWindowController::SetFileDialogHandlers(OpenFileDialogFn open_fn,
                                                     SaveFileDialogFn save_fn) {
  open_file_dialog_ = std::move(open_fn);
  save_file_dialog_ = std::move(save_fn);
}

void TerminalWindowController::PickOpenFileAsync(const std::string& title,
                                                 std::function<void(std::string)> done) {
  if (open_file_dialog_) {
    auto alive = alive_;
    open_file_dialog_(title, [this, alive, done = std::move(done)](std::string path) mutable {
      if (!alive->load()) return;
      PostUiTask([alive, done = std::move(done), path = std::move(path)]() mutable {
        if (!alive->load()) return;
        done(std::move(path));
      });
    });
    return;
  }
  auto alive = alive_;
  std::thread([this, alive, title, done = std::move(done)]() mutable {
    const char* p = tinyfd_openFileDialog(title.c_str(), "", 0, nullptr, nullptr, 0);
    std::string result = p ? p : "";
    if (!alive->load()) return;
    PostUiTask([alive, done = std::move(done), result = std::move(result)]() mutable {
      if (!alive->load()) return;
      done(std::move(result));
    });
  }).detach();
}

void TerminalWindowController::PickSaveFileAsync(const std::string& title,
                                                 const std::string& default_name,
                                                 std::function<void(std::string)> done) {
  if (save_file_dialog_) {
    auto alive = alive_;
    save_file_dialog_(title, default_name,
                      [this, alive, done = std::move(done)](std::string path) mutable {
                        if (!alive->load()) return;
                        PostUiTask([alive, done = std::move(done), path = std::move(path)]() mutable {
                          if (!alive->load()) return;
                          done(std::move(path));
                        });
                      });
    return;
  }
  auto alive = alive_;
  std::thread([this, alive, title, default_name, done = std::move(done)]() mutable {
    const char* p =
        tinyfd_saveFileDialog(title.c_str(), default_name.c_str(), 0, nullptr, nullptr);
    std::string result = p ? p : "";
    if (!alive->load()) return;
    PostUiTask([alive, done = std::move(done), result = std::move(result)]() mutable {
      if (!alive->load()) return;
      done(std::move(result));
    });
  }).detach();
}

std::string TerminalWindowController::EffectiveP2pShellForController() const {
  // Always let the remote controlled host apply its own OS-detected default
  // terminal shell setting rather than pushing this desktop's local host path.
  return {};
}

std::string TerminalWindowController::ActiveP2pDeviceId() const {
  if (active_tab_id_ > 0) {
    if (auto info = mgr_.GetTabInfo(active_tab_id_);
        info && info->track == ssh_term::TerminalTrackKind::P2p && !info->p2p_device_id.empty()) {
      return info->p2p_device_id;
    }
  }
  std::lock_guard lock(p2p_mutex_);
  if (!active_p2p_device_id_.empty() && p2p_bindings_.count(active_p2p_device_id_)) {
    return active_p2p_device_id_;
  }
  if (!p2p_bindings_.empty()) return p2p_bindings_.begin()->first;
  return {};
}

void TerminalWindowController::ApplyNativeChrome() {
  if (!NativeWindowReady(window_->window())) return;
#if defined(__APPLE__)
  if (!ConfigureOpaqueWindowChrome(window_->window().appkit_view())) return;
#elif defined(_WIN32)
  ConfigureWindowsWindowIcons(window_->window().win32_hwnd());
  ConfigureWindowsNativeTitlebar(window_);
#endif
  native_chrome_applied_ = true;
}

void TerminalWindowController::ScheduleHeadlessP2pCloseIfIdle(bool wait_for_remote_ack) {
  if (!close_headless_p2p_) {
    pending_headless_close_at_.reset();
    return;
  }
  // Check per-device idleness rather than blocking cleanup whenever ANY other P2P tab exists!
  std::unordered_set<std::string> active_p2p_devices;
  for (const auto& t : mgr_.ListTabs()) {
    if (t.track == ssh_term::TerminalTrackKind::P2p) {
      active_p2p_devices.insert(t.p2p_device_id);
    }
  }
  bool any_idle_headless = false;
  {
    std::lock_guard lock(p2p_mutex_);
    for (const auto& [dev_id, binding] : p2p_bindings_) {
      if (active_p2p_devices.count(dev_id)) continue;
      if (auto s = binding.session.lock(); s && s->terminal_only_.load()) {
        any_idle_headless = true;
        break;
      }
    }
  }
  if (!any_idle_headless) {
    pending_headless_close_at_.reset();
    return;
  }
  const auto delay = wait_for_remote_ack ? std::chrono::milliseconds(1200)
                                         : std::chrono::milliseconds(250);
  pending_headless_close_at_ = std::chrono::steady_clock::now() + delay;
}

void TerminalWindowController::CompleteHeadlessP2pCloseIfIdle() {
  pending_headless_close_at_.reset();
  if (!close_headless_p2p_) return;
  // Keep headless tunnels alive while user is actively viewing the P2P drawer.
  if (Visible() && std::string(window_->get_active_drawer()) == "p2p") return;

  std::unordered_set<std::string> active_p2p_devices;
  for (const auto& t : mgr_.ListTabs()) {
    if (t.track == ssh_term::TerminalTrackKind::P2p) {
      active_p2p_devices.insert(t.p2p_device_id);
    }
  }
  std::vector<std::string> to_close;
  {
    std::lock_guard lock(p2p_mutex_);
    for (const auto& [dev_id, binding] : p2p_bindings_) {
      if (active_p2p_devices.count(dev_id) || active_p2p_devices.count("")) continue;
      if (auto s = binding.session.lock(); s && s->terminal_only_.load()) {
        to_close.push_back(s->remote_id_);
      }
    }
  }
  for (const auto& id : to_close) close_headless_p2p_(id);
}

void TerminalWindowController::PostUiTask(std::function<void()> fn) {
  std::lock_guard lock(ui_tasks_mutex_);
  ui_tasks_.push_back(std::move(fn));
}

bool TerminalWindowController::Visible() const { return window_->window().is_visible(); }

void TerminalWindowController::Show(bool focus_hosts) {
  (void)focus_hosts;
  SyncHostsModel();
  SyncSnippetsModel();
  SyncTabsModel();
  SyncP2pAvailability();
  if (active_tab_id_ == 0) {
    window_->set_active_drawer(S(""));
  }
  if (Visible()) {
    window_->window().set_minimized(false);
    if (!native_chrome_applied_) ApplyNativeChrome();
  } else {
    show_pending_ = true;
    ApplyNativeChrome();
    window_->show();
    if (!native_chrome_applied_) ApplyNativeChrome();
    show_pending_ = false;
  }
  grid_dirty_.store(true);
}

void TerminalWindowController::ShowToast(const std::string& msg) {
  window_->set_toast_message(S(msg));
  window_->set_toast_visible(true);
  toast_clear_at_ = std::chrono::steady_clock::now() + std::chrono::milliseconds(2600);
}

void TerminalWindowController::ToggleDrawer() {
  const std::string cur(window_->get_active_drawer());
  if (!cur.empty()) {
    last_drawer_ = cur;
    window_->set_active_drawer(S(""));
    return;
  }
  if (active_tab_id_ <= 0) {
    return;
  }
  std::string next = last_drawer_.empty() ? "hosts" : last_drawer_;
  if ((next == "sftp" || next == "forwards") && !window_->get_active_is_ssh()) {
    next = "hosts";
  } else if (next == "p2p" && !window_->get_p2p_available()) {
    next = "hosts";
  }
  window_->set_active_drawer(S(next));
  if (next == "p2p") mgr_.RequestP2pSessionList(ActiveP2pDeviceId());
}

void TerminalWindowController::RecalculateViewportGrid(bool immediate) {
  if (last_viewport_w_ < 80 || last_viewport_h_ < 60) return;
  const float sf = std::max(0.75f, window_->window().scale_factor());
  if (renderer_.ConfigureFont(font_size_px_, sf)) {
    last_scale_factor_ = sf;
  }
  int cols = 80;
  int rows = 24;
  renderer_.ComputeGridDimensions(last_viewport_w_, last_viewport_h_, cols, rows);
  window_->set_active_grid_size(S(std::to_string(cols) + "×" + std::to_string(rows)));
  if (cols == last_cols_ && rows == last_rows_ && !has_pending_resize_) return;
  if (immediate || !initial_resize_applied_) {
    initial_resize_applied_ = true;
    has_pending_resize_ = false;
    last_cols_ = cols;
    last_rows_ = rows;
    pending_resize_cols_ = cols;
    pending_resize_rows_ = rows;
    if (active_tab_id_ > 0) mgr_.ResizeTab(active_tab_id_, cols, rows);
    return;
  }
  pending_resize_cols_ = cols;
  pending_resize_rows_ = rows;
  has_pending_resize_ = true;
  pending_resize_at_ = std::chrono::steady_clock::now() + std::chrono::milliseconds(220);
}

void TerminalWindowController::FlushPendingResize() {
  if (!has_pending_resize_) return;
  has_pending_resize_ = false;
  if (pending_resize_cols_ == last_cols_ && pending_resize_rows_ == last_rows_) return;
  last_cols_ = pending_resize_cols_;
  last_rows_ = pending_resize_rows_;
  if (active_tab_id_ > 0) {
    mgr_.ResizeTab(active_tab_id_, last_cols_, last_rows_);
    RenderActiveGrid(true);
  }
}

void TerminalWindowController::ClearSelection() {
  if (!has_selection_ && !selecting_) return;
  selecting_ = false;
  has_selection_ = false;
  window_->set_has_selection(false);
  RenderActiveGrid(true);
}

void TerminalWindowController::CopySelectionOrViewport() {
  if (active_tab_id_ <= 0) return;
  const int32_t offset = scroll_offsets_[active_tab_id_];
  if (has_selection_) {
    int r0 = sel_anchor_row_;
    int c0 = sel_anchor_col_;
    int r1 = sel_end_row_;
    int c1 = sel_end_col_;
    if (r0 > r1 || (r0 == r1 && c0 > c1)) {
      std::swap(r0, r1);
      std::swap(c0, c1);
    }
    const auto txt = mgr_.ExtractText(active_tab_id_, offset, r0, c0, r1, c1);
    ClearSelection();
    if (!txt.empty()) {
      SDL_SetClipboardText(txt.c_str());
      ShowToast(Tr("已复制选中文本"));
    }
    return;
  }
  const auto txt = mgr_.ExtractText(active_tab_id_, offset, 0, 0, last_rows_ - 1, last_cols_ - 1);
  if (!txt.empty()) {
    SDL_SetClipboardText(txt.c_str());
    ShowToast(Tr("已复制终端屏幕文本"));
  }
}

bool TerminalWindowController::CellFromPixel(float px, float py, int& row_out, int& col_out) const {
  renderer_.CellFromLogicalPixel(px, py, last_cols_, last_rows_, row_out, col_out);
  return true;
}

void TerminalWindowController::ClearHoverUrl() {
  if (!hover_url_active_) return;
  hover_url_active_ = false;
  hover_url_row_ = -1;
  hover_url_start_col_ = 0;
  hover_url_end_col_ = -1;
  hover_url_.clear();
  window_->set_hover_url_active(false);
  RenderActiveGrid(true);
}

bool TerminalWindowController::DetectUrlAtCell(const ssh_term::VtGridSnapshot& snap,
                                               int row, int col,
                                               int& start_col_out, int& end_col_out,
                                               std::string& url_out) const {
  if (row < 0 || row >= snap.rows || col < 0 || col >= snap.cols) return false;
  std::string line;
  std::vector<int> byte_to_col;
  line.reserve(static_cast<std::size_t>(snap.cols));
  byte_to_col.reserve(static_cast<std::size_t>(snap.cols));
  const int base = row * snap.cols;
  for (int c = 0; c < snap.cols; ++c) {
    const auto& cell = snap.cells[static_cast<std::size_t>(base + c)];
    if (cell.width == 0) continue;
    const std::string& ch = cell.utf8.empty() ? std::string(" ") : cell.utf8;
    for (std::size_t k = 0; k < ch.size(); ++k) {
      line.push_back(ch[k]);
      byte_to_col.push_back(c);
    }
  }
  auto search_scheme = [&](const char* scheme) -> bool {
    std::size_t pos = 0;
    while ((pos = line.find(scheme, pos)) != std::string::npos) {
      std::size_t end = pos;
      while (end < line.size()) {
        const unsigned char ch = static_cast<unsigned char>(line[end]);
        if (ch <= 0x20 || ch == 0x7F || ch == '<' || ch == '>' || ch == '"' || ch == '\'' ||
            ch == '`' || ch == '{' || ch == '}' || ch == '[' || ch == ']') {
          break;
        }
        ++end;
      }
      while (end > pos &&
             (line[end - 1] == '.' || line[end - 1] == ',' || line[end - 1] == ';' ||
              line[end - 1] == ')' || line[end - 1] == ':')) {
        --end;
      }
      if (end > pos + std::strlen(scheme)) {
        const int sc = byte_to_col[pos];
        const int ec = byte_to_col[end - 1];
        if (col >= sc && col <= ec) {
          start_col_out = sc;
          end_col_out = ec;
          url_out = line.substr(pos, end - pos);
          return true;
        }
      }
      pos = end;
    }
    return false;
  };
  return search_scheme("https://") || search_scheme("http://");
}

void TerminalWindowController::SetHeadlessP2pHandlers(StartHeadlessP2pFn start_fn,
                                                      LookupSessionFn lookup_fn,
                                                      CloseHeadlessP2pFn close_fn) {
  start_headless_p2p_ = std::move(start_fn);
  lookup_session_ = std::move(lookup_fn);
  close_headless_p2p_ = std::move(close_fn);
}

void TerminalWindowController::SyncP2pAvailability() {
  const std::string dev_id = ActiveP2pDeviceId();
  bool avail = false;
  std::string dev_name;
  {
    std::lock_guard lock(p2p_mutex_);
    auto it = p2p_bindings_.find(dev_id);
    if (it != p2p_bindings_.end()) {
      auto s = it->second.session.lock();
      avail = s && !s->closing_ && !s->view_only_ &&
              s->connection_status_ == MiniRtcConnectionConnected &&
              s->remote_terminal_supported_.load();
      dev_name = it->second.device_name;
    }
  }
  window_->set_p2p_available(avail);
  window_->set_p2p_device_name(S(dev_name));
  if (!avail && std::string(window_->get_active_drawer()) == "p2p") {
    window_->set_active_drawer(S(""));
  }
}

void TerminalWindowController::BindP2pSession(
    const std::string& device_id,
    const std::shared_ptr<gui_detail::RemoteSession>& session,
    const std::string& device_name,
    SendP2pFrameFn send_frame,
    SendP2pOobSignalFn send_signal) {
  {
    std::lock_guard lock(p2p_mutex_);
    P2pBinding b;
    b.device_id = device_id;
    b.session = session;
    b.device_name = device_name;
    b.send_frame = std::move(send_frame);
    b.send_signal = std::move(send_signal);
    p2p_bindings_[device_id] = std::move(b);
    active_p2p_device_id_ = device_id;
  }
  SyncP2pAvailability();
  if (session && !session->closing_ && !session->view_only_ &&
      session->connection_status_ == MiniRtcConnectionConnected &&
      session->remote_terminal_supported_.load()) {
    mgr_.RequestP2pSessionList(device_id);
  }
}

void TerminalWindowController::HandleInboundP2pFrame(const std::string& device_id,
                                                     const char* data, std::size_t len) {
  mgr_.HandleInboundP2pFrame(data, len, device_id);
  auto alive = alive_;
  PostUiTask([this, alive] {
    if (!alive->load()) return;
    SyncP2pSessionsModel();
    tabs_dirty_.store(true);
    grid_dirty_.store(true);
  });
}

void TerminalWindowController::ClearP2pSessionIfMatches(const gui_detail::RemoteSession* session) {
  std::vector<std::string> removed_devices;
  {
    std::lock_guard lock(p2p_mutex_);
    for (auto it = p2p_bindings_.begin(); it != p2p_bindings_.end();) {
      auto cur = it->second.session.lock();
      if (!cur || cur.get() == session) {
        removed_devices.push_back(it->first);
        if (active_p2p_device_id_ == it->first) active_p2p_device_id_.clear();
        it = p2p_bindings_.erase(it);
      } else {
        ++it;
      }
    }
    if (active_p2p_device_id_.empty() && !p2p_bindings_.empty()) {
      active_p2p_device_id_ = p2p_bindings_.begin()->first;
    }
  }
  if (!removed_devices.empty()) {
    for (const auto& dev_id : removed_devices) {
      mgr_.MarkP2pDeviceDisconnected(dev_id, Tr("远端主机 P2P 连接已断开"));
    }
    tabs_dirty_.store(true);
    SyncP2pAvailability();
    SyncP2pSessionsModel();
  }
}

void TerminalWindowController::OpenForDevice(
    const std::string& device_id, const std::string& device_name,
    const std::shared_ptr<gui_detail::RemoteSession>& active_session) {
  // Cancel any stale pending headless P2P negotiation for a different device
  if (pending_headless_.has_value() && pending_headless_->device_id != device_id) {
    const std::string stale_id = pending_headless_->device_id;
    pending_headless_.reset();
    window_->set_headless_connecting_label(S(""));
    if (lookup_session_ && close_headless_p2p_) {
      if (auto s = lookup_session_(stale_id); s && s->terminal_only_.load()) {
        close_headless_p2p_(s->remote_id_);
      }
    }
  }
  const auto fb = store_.FindFallbackForDevice(device_id);
  if (fb && fb->prefer_ssh) {
    OpenSshHostRecord(*fb);
    return;
  }

  if (active_session && !active_session->closing_ && !active_session->view_only_ &&
      active_session->connection_status_ == MiniRtcConnectionConnected) {
    if (active_session->remote_terminal_supported_.load()) {
      const std::string title = device_name.empty() ? device_id : device_name;
      active_p2p_device_id_ = device_id;
      active_tab_id_ = mgr_.OpenP2pTab(title, EffectiveP2pShellForController(), "",
                                       last_cols_, last_rows_, true, device_id);
      window_->set_active_drawer(S(""));
      window_->set_headless_connecting_label(S(""));
      Show(false);
      window_->invoke_focus_terminal();
      mgr_.RequestP2pSessionList(device_id);
      return;
    }
    if (fb && fb->auto_fallback && !fb->host.empty()) {
      OpenSshHostRecord(*fb);
      ShowToast(Tr("该主机未启用免 SSH 终端，已自动切换至 SSH 通道"));
      return;
    }
    EditFallbackForDevice(device_id, device_name);
    return;
  }

  if (start_headless_p2p_ && start_headless_p2p_(device_id)) {
    PendingHeadlessP2p p;
    p.device_id = device_id;
    p.device_name = device_name.empty() ? device_id : device_name;
    p.deadline = std::chrono::steady_clock::now() + std::chrono::seconds(12);
    pending_headless_ = std::move(p);
    window_->set_active_drawer(S(""));
    window_->set_headless_connecting_label(
        S(Fmt("正在通过 CrossDesk 免 SSH P2P 隧道直连 {0}…",
              {device_name.empty() ? device_id : device_name})));
    Show(false);
    ShowToast(Tr("正在通过 CrossDesk 免 SSH 隧道直连主机终端…"));
    return;
  }

  if (fb && fb->auto_fallback && !fb->host.empty()) {
    OpenSshHostRecord(*fb);
    ShowToast(Tr("P2P 不可达，已自动切换至 SSH 通道"));
    return;
  }
  EditFallbackForDevice(device_id, device_name);
}

void TerminalWindowController::SyncJumpHostOptions(const std::string& exclude_id,
                                                   const std::string& selected_jump_id) {
  edit_jump_ids_.clear();
  edit_jump_ids_.push_back("");
  auto model = std::make_shared<slint::VectorModel<slint::SharedString>>();
  model->push_back(S(Tr("直连（无跳板机）")));
  int sel_idx = 0;
  for (const auto& h : store_.StandaloneHosts()) {
    if (!exclude_id.empty() &&
        (h.id == exclude_id || store_.WouldCreateJumpCycle(exclude_id, h.id))) {
      continue;
    }
    edit_jump_ids_.push_back(h.id);
    model->push_back(S(h.DisplayName() + " (" + h.EndpointSummary() + ")"));
    if (!selected_jump_id.empty() && h.id == selected_jump_id) {
      sel_idx = static_cast<int>(edit_jump_ids_.size()) - 1;
    }
  }
  window_->set_edit_jump_options(model);
  window_->set_edit_jump_index(sel_idx);
}

void TerminalWindowController::EditFallbackForDevice(const std::string& device_id,
                                                     const std::string& device_name) {
  auto fb = store_.FindFallbackForDevice(device_id);
  if (fb) {
    window_->set_edit_host_id(S(fb->id));
    window_->set_edit_name(S(fb->name));
    window_->set_edit_host(S(fb->host));
    window_->set_edit_port(S(std::to_string(fb->port)));
    window_->set_edit_username(S(fb->username));
    window_->set_edit_auth_kind(static_cast<int>(fb->auth_kind));
    window_->set_edit_password(S(store_.LoadSecret(fb->id, "password")));
    window_->set_edit_pem(S(store_.LoadSecret(fb->id, "pem")));
    window_->set_edit_pem_path(S(fb->private_key_path));
    window_->set_edit_passphrase(S(store_.LoadSecret(fb->id, "passphrase")));
    ApplyShellSpecToEditor(window_, fb->preferred_shell);
    window_->set_edit_startup_cmd(S(fb->startup_command));
    SyncJumpHostOptions(fb->id, fb->jump_host_id);
    window_->set_edit_pinned_fp(S(fb->pinned_fingerprint_sha256));
    window_->set_edit_prefer_ssh(fb->prefer_ssh);
    window_->set_edit_auto_fallback(fb->auto_fallback);
  } else {
    window_->set_edit_host_id(S(""));
    window_->set_edit_name(S((device_name.empty() ? device_id : device_name) + " SSH"));
    window_->set_edit_host(S(""));
    window_->set_edit_port(S("22"));
    window_->set_edit_username(S("root"));
    window_->set_edit_auth_kind(0);
    window_->set_edit_password(S(""));
    window_->set_edit_pem(S(""));
    window_->set_edit_pem_path(S(""));
    window_->set_edit_passphrase(S(""));
    ApplyShellSpecToEditor(window_, "");
    window_->set_edit_startup_cmd(S(""));
    SyncJumpHostOptions("", "");
    window_->set_edit_pinned_fp(S(""));
    window_->set_edit_prefer_ssh(false);
    window_->set_edit_auto_fallback(true);
  }
  window_->set_edit_linked_device_id(S(device_id));
  window_->set_edit_linked_device_name(S(device_name.empty() ? device_id : device_name));
  window_->set_edit_test_result(S(""));
  window_->set_editor_open(true);
  Show(false);
}

void TerminalWindowController::OpenSshHostRecord(const DesktopSshHost& record) {
  const auto cfg = store_.BuildConnectConfig(record, std::nullopt, std::nullopt, std::nullopt, "",
                                             last_cols_, last_rows_, default_shell_);
  const int32_t tab_id = mgr_.OpenSshTab(record.DisplayName(), cfg);
  if (tab_id > 0) {
    tab_host_ids_[tab_id] = record.id;
    active_tab_id_ = tab_id;
    status_overlay_dismissed_.erase(tab_id);
    sftp_loaded_tab_id_ = 0;
    window_->set_editor_open(false);
    window_->set_active_drawer(S(""));
    Show(false);
    window_->invoke_focus_terminal();
  }
}

void TerminalWindowController::BindWindowCallbacks() {
  // Helper to run SFTP directory listing safely with alive_ & tab_id checks
  auto run_sftp_list = [this](std::string path) {
    if (active_tab_id_ <= 0) return;
    const int32_t tab_id = active_tab_id_;
    auto alive = alive_;
    window_->set_sftp_loading(true);
    window_->set_sftp_error(S(""));
    std::thread([this, alive, tab_id, path = std::move(path)] {
      std::vector<ssh_term::SftpEntry> entries;
      std::string resolved;
      std::string err;
      const bool ok = mgr_.SftpListDir(tab_id, path, entries, resolved, err);
      if (!alive->load()) return;
      PostUiTask([this, alive, tab_id, ok, path, resolved = std::move(resolved),
                  entries = std::move(entries), err = std::move(err)] {
        if (!alive->load() || tab_id != active_tab_id_) return;
        window_->set_sftp_loading(false);
        if (!ok) {
          window_->set_sftp_error(S(err.empty() ? Tr("SFTP 目录读取失败") : err));
          return;
        }
        sftp_loaded_tab_id_ = tab_id;
        window_->set_sftp_path(S(resolved.empty() ? path : resolved));
        all_sftp_entries_ = std::move(entries);
        sftp_filter_.clear();
        window_->set_sftp_search(S(""));
        SyncSftpModel();
      });
    }).detach();
  };

  window_->on_select_tab([this, run_sftp_list](int id) {
    if (active_tab_id_ == id) return;
    active_tab_id_ = id;
    ClearSelection();
    window_->set_scroll_offset(scroll_offsets_[id]);
    window_->set_status_overlay_dismissed(status_overlay_dismissed_[id]);
    // Ensure newly selected tab matches current viewport geometry
    mgr_.ResizeTab(id, last_cols_, last_rows_);
    SyncTabsModel();
    SyncP2pAvailability();
    SyncForwardsModel();
    SyncP2pSessionsModel();
    // Auto-close SSH-only drawers on P2P tab or reload SFTP on another SSH tab
    const std::string drawer(window_->get_active_drawer());
    if ((drawer == "sftp" || drawer == "forwards") && !window_->get_active_is_ssh()) {
      window_->set_active_drawer(S(""));
    } else if (drawer == "sftp" && window_->get_active_is_ssh() && sftp_loaded_tab_id_ != id) {
      window_->set_sftp_path(S("~"));
      run_sftp_list("~");
    }
    RenderActiveGrid(true);
  });

  window_->on_close_tab([this](int id, bool terminate_remote) {
    if (sftp_transfer_tab_id_ == id && sftp_transfer_cancel_) {
      sftp_transfer_cancel_->store(true);
    }
    mgr_.CloseTab(id, terminate_remote);
    scroll_offsets_.erase(id);
    tab_host_ids_.erase(id);
    status_overlay_dismissed_.erase(id);
    if (sftp_loaded_tab_id_ == id) sftp_loaded_tab_id_ = 0;
    if (active_tab_id_ == id) {
      active_tab_id_ = 0;
      ClearSelection();
      ClearHoverUrl();
    }
    SyncTabsModel();
    SyncP2pAvailability();
    SyncP2pSessionsModel();
    RenderActiveGrid(true);
    ScheduleHeadlessP2pCloseIfIdle(terminate_remote);
  });

  window_->on_close_other_tabs([this](int keep_id) {
    for (const auto& t : mgr_.ListTabs()) {
      if (t.tab_id == keep_id) continue;
      mgr_.CloseTab(t.tab_id, false);
      scroll_offsets_.erase(t.tab_id);
      tab_host_ids_.erase(t.tab_id);
      status_overlay_dismissed_.erase(t.tab_id);
    }
    active_tab_id_ = keep_id;
    ClearSelection();
    SyncTabsModel();
    SyncP2pAvailability();
    SyncP2pSessionsModel();
    RenderActiveGrid(true);
    ScheduleHeadlessP2pCloseIfIdle(false);
  });

  window_->on_copy_tab_title([this](int id) {
    if (auto info = mgr_.GetTabInfo(id)) {
      const std::string label = info->dynamic_title.empty() ? info->title : info->dynamic_title;
      SDL_SetClipboardText(label.c_str());
      ShowToast(Tr("已复制标签标题"));
    }
  });

  window_->on_new_p2p_tab([this] {
    pending_headless_close_at_.reset();
    const std::string dev_id = ActiveP2pDeviceId();
    std::string title = Tr("P2P 终端");
    {
      std::lock_guard lock(p2p_mutex_);
      if (auto it = p2p_bindings_.find(dev_id); it != p2p_bindings_.end() &&
                                                !it->second.device_name.empty()) {
        title = it->second.device_name;
      }
    }
    const int32_t id = mgr_.OpenP2pTab(title, EffectiveP2pShellForController(), "",
                                       last_cols_, last_rows_, true, dev_id);
    if (id > 0) {
      active_tab_id_ = id;
      ClearSelection();
      status_overlay_dismissed_.erase(id);
      window_->set_active_drawer(S(""));
      SyncTabsModel();
      RenderActiveGrid(true);
    }
  });

  window_->on_attach_p2p_session([this](slint::SharedString tid, int tnum, slint::SharedString title) {
    pending_headless_close_at_.reset();
    const std::string dev_id = ActiveP2pDeviceId();
    const int32_t id = mgr_.AttachP2pTab(std::string(tid), static_cast<uint16_t>(tnum),
                                         std::string(title), 0, last_cols_, last_rows_, dev_id);
    if (id > 0) {
      active_tab_id_ = id;
      ClearSelection();
      status_overlay_dismissed_.erase(id);
      window_->set_scroll_offset(scroll_offsets_[id]);
      window_->set_active_drawer(S(""));
      SyncTabsModel();
      SyncP2pSessionsModel();
      RenderActiveGrid(true);
    }
  });

  window_->on_terminate_p2p_session([this](int tnum) {
    if (tnum <= 0) return;
    const std::string dev_id = ActiveP2pDeviceId();
    mgr_.TerminateRemoteP2pSession(static_cast<uint16_t>(tnum), dev_id);
    SyncTabsModel();
    SyncP2pSessionsModel();
    RenderActiveGrid(true);
    ShowToast(Fmt("已终止并删除远端持久化会话 #{0}", {std::to_string(tnum)}));
    if (std::string(window_->get_active_drawer()) != "p2p") {
      ScheduleHeadlessP2pCloseIfIdle(true);
    }
  });

  window_->on_terminate_detached_p2p_sessions([this] {
    const std::string dev_id = ActiveP2pDeviceId();
    std::unordered_set<uint16_t> attached;
    for (const auto& t : mgr_.ListTabs()) {
      if (t.track == ssh_term::TerminalTrackKind::P2p && t.p2p_device_id == dev_id &&
          t.remote_term_num > 0) {
        attached.insert(t.remote_term_num);
      }
    }
    int count = 0;
    for (const auto& s : mgr_.RemoteP2pSessions(dev_id)) {
      if (s.term_num > 0 && attached.find(s.term_num) == attached.end()) {
        mgr_.TerminateRemoteP2pSession(s.term_num, dev_id);
        ++count;
      }
    }
    SyncTabsModel();
    SyncP2pSessionsModel();
    RenderActiveGrid(true);
    if (count > 0) {
      ShowToast(Fmt("已清理 {0} 个未打开的后台会话", {std::to_string(count)}));
    }
  });

  window_->on_refresh_p2p_sessions([this] {
    mgr_.RequestP2pSessionList(ActiveP2pDeviceId());
    SyncP2pSessionsModel();
  });

  window_->on_canvas_theme_changed([this] {
    renderer_.InvalidateCache();
    RenderActiveGrid(true);
  });

  window_->on_cursor_blink_changed([this] {
    RenderActiveGrid(true);
  });

  window_->on_terminal_focus_changed([this](bool focused) {
    if (active_tab_id_ > 0) {
      mgr_.SendFocus(active_tab_id_, focused);
      RenderActiveGrid(true);
    }
  });

  window_->on_ime_commit([this](slint::SharedString utf8_s) {
    if (active_tab_id_ <= 0) return;
    const std::string text(utf8_s);
    if (text.empty()) return;
    scroll_offsets_[active_tab_id_] = 0;
    window_->set_scroll_offset(0);
    ClearSelection();
    ClearHoverUrl();
    mgr_.SendText(active_tab_id_, text, ssh_term::kModNone);
  });

  window_->on_scroll_to_offset([this](int target) {
    if (active_tab_id_ <= 0) return;
    const auto snap = mgr_.SnapshotGrid(active_tab_id_, scroll_offsets_[active_tab_id_]);
    if (!snap) return;
    const int clamped = std::clamp(target, 0, std::max(0, snap->scrollback_lines));
    if (clamped == scroll_offsets_[active_tab_id_]) return;
    scroll_offsets_[active_tab_id_] = clamped;
    window_->set_scroll_offset(clamped);
    ClearSelection();
    ClearHoverUrl();
    RenderActiveGrid(true);
  });

  window_->on_viewport_resized([this](int w, int h) {
    if (w < 80 || h < 60) return;
    last_viewport_w_ = w;
    last_viewport_h_ = h;
    RecalculateViewportGrid(false);
  });

  window_->on_adjust_font_size([this](int delta) {
    font_size_px_ = std::clamp(font_size_px_ + delta, 11, 24);
    window_->set_font_size_px(font_size_px_);
    PersistUiPrefs();
    RecalculateViewportGrid(true);
    RenderActiveGrid(true);
  });

  window_->on_reset_font_size([this] {
    font_size_px_ = 14;
    window_->set_font_size_px(font_size_px_);
    PersistUiPrefs();
    RecalculateViewportGrid(true);
    RenderActiveGrid(true);
    ShowToast(Tr("字号已重置为 14pt"));
  });

  window_->on_send_ctrl_c([this] {
    if (active_tab_id_ <= 0) return;
    scroll_offsets_[active_tab_id_] = 0;
    window_->set_scroll_offset(0);
    mgr_.SendSignal(active_tab_id_, 2);
  });

  window_->on_dismiss_status_overlay([this] {
    if (active_tab_id_ <= 0) return;
    status_overlay_dismissed_[active_tab_id_] = true;
    window_->set_status_overlay_dismissed(true);
  });

  // Canvas mouse selection, URL Cmd/Ctrl+Click, & 1-based TUI mouse forwarding
  window_->on_canvas_pointer_down([this](float px, float py, int button, bool shift, bool link_mod) {
    if (active_tab_id_ <= 0) return;
    int row = 0, col = 0;
    CellFromPixel(px, py, row, col);
    const auto snap = mgr_.SnapshotGrid(active_tab_id_, scroll_offsets_[active_tab_id_]);

    if (button == 0 && link_mod && snap) {
      int u_start = 0, u_end = -1;
      std::string url;
      if (DetectUrlAtCell(*snap, row, col, u_start, u_end, url)) {
        OpenExternalUrlSafe(url);
        return;
      }
    }

    if (snap && snap->mouse_mode > 0 && !shift) {
      // libvterm expects 1-based mouse buttons (1=left, 2=middle, 3=right).
      mgr_.SendMouseEvent(active_tab_id_, row, col, button + 1, true);
      return;
    }
    if (button == 1) {
      // Middle-click paste
      window_->invoke_paste_clipboard();
      return;
    }
    if (button != 0) return;

    const auto now = std::chrono::steady_clock::now();
    const bool same_cell = (row == last_click_row_ && col == last_click_col_ &&
                            (now - last_click_at_) < std::chrono::milliseconds(380));
    click_streak_ = same_cell ? std::min(3, click_streak_ + 1) : 1;
    last_click_row_ = row;
    last_click_col_ = col;
    last_click_at_ = now;

    if (click_streak_ == 2 && snap && row < snap->rows) {
      // Double-click: select contiguous word, handling width==0 CJK continuation cells cleanly!
      const int row_base = row * snap->cols;
      auto is_word_col = [&](int c) -> bool {
        if (c < 0 || c >= snap->cols) return false;
        const auto& cell = snap->cells[static_cast<std::size_t>(row_base + c)];
        if (cell.width == 0) {
          return c > 0 && IsWordChar(snap->cells[static_cast<std::size_t>(row_base + c - 1)].utf8);
        }
        return IsWordChar(cell.utf8);
      };
      int anchor = col;
      if (anchor > 0 && snap->cells[static_cast<std::size_t>(row_base + anchor)].width == 0) {
        --anchor;
      }
      int c_start = anchor;
      int c_end = anchor;
      if (is_word_col(anchor)) {
        while (c_start > 0 && is_word_col(c_start - 1)) --c_start;
        while (c_end + 1 < snap->cols && is_word_col(c_end + 1)) ++c_end;
      } else if (anchor + 1 < snap->cols &&
                 snap->cells[static_cast<std::size_t>(row_base + anchor)].width == 2) {
        c_end = anchor + 1;
      }
      selecting_ = false;
      sel_anchor_row_ = row;
      sel_anchor_col_ = c_start;
      sel_end_row_ = row;
      sel_end_col_ = c_end;
      has_selection_ = true;
      window_->set_has_selection(true);
      RenderActiveGrid(true);
      return;
    }
    if (click_streak_ == 3 && snap) {
      // Triple-click: select whole row
      selecting_ = false;
      sel_anchor_row_ = row;
      sel_anchor_col_ = 0;
      sel_end_row_ = row;
      sel_end_col_ = std::max(0, snap->cols - 1);
      has_selection_ = true;
      window_->set_has_selection(true);
      RenderActiveGrid(true);
      return;
    }

    selecting_ = true;
    sel_anchor_row_ = row;
    sel_anchor_col_ = col;
    sel_end_row_ = row;
    sel_end_col_ = col;
    if (has_selection_) {
      has_selection_ = false;
      window_->set_has_selection(false);
      RenderActiveGrid(true);
    }
  });

  window_->on_canvas_pointer_move([this](float px, float py, bool shift, bool link_mod) {
    if (active_tab_id_ <= 0) return;
    int row = 0, col = 0;
    CellFromPixel(px, py, row, col);
    if (!selecting_) {
      const auto snap = mgr_.SnapshotGrid(active_tab_id_, scroll_offsets_[active_tab_id_]);
      if (link_mod && snap) {
        int us = 0, ue = -1;
        std::string url;
        if (DetectUrlAtCell(*snap, row, col, us, ue, url)) {
          if (!hover_url_active_ || hover_url_row_ != row || hover_url_start_col_ != us ||
              hover_url_end_col_ != ue) {
            hover_url_active_ = true;
            hover_url_row_ = row;
            hover_url_start_col_ = us;
            hover_url_end_col_ = ue;
            hover_url_ = std::move(url);
            window_->set_hover_url_active(true);
            RenderActiveGrid(true);
          }
          return;
        }
      }
      ClearHoverUrl();
      if (snap && snap->mouse_mode > 0 && !shift) {
        mgr_.SendMouseMove(active_tab_id_, row, col);
      }
      return;
    }
    if (row == sel_end_row_ && col == sel_end_col_) return;
    sel_end_row_ = row;
    sel_end_col_ = col;
    has_selection_ = (sel_end_row_ != sel_anchor_row_ || sel_end_col_ != sel_anchor_col_);
    window_->set_has_selection(has_selection_);
    RenderActiveGrid(true);
  });

  window_->on_canvas_pointer_up([this](float px, float py, int button, bool shift, bool) {
    if (active_tab_id_ <= 0) return;
    int row = 0, col = 0;
    CellFromPixel(px, py, row, col);
    const auto snap = mgr_.SnapshotGrid(active_tab_id_, scroll_offsets_[active_tab_id_]);
    if (snap && snap->mouse_mode > 0 && !shift && !selecting_) {
      mgr_.SendMouseEvent(active_tab_id_, row, col, button + 1, false);
      return;
    }
    selecting_ = false;
  });

  window_->on_scroll_wheel_px([this](float delta_y) {
    if (active_tab_id_ <= 0) return;
    const auto snap = mgr_.SnapshotGrid(active_tab_id_, scroll_offsets_[active_tab_id_]);
    if (!snap) return;
    const float line_h = renderer_.LogicalCellHeight();
    scroll_px_accum_ += delta_y;
    const int lines = static_cast<int>(scroll_px_accum_ / line_h);
    if (lines == 0) return;
    scroll_px_accum_ -= static_cast<float>(lines) * line_h;

    if (snap->mouse_mode > 0 && (snap->alt_screen || snap->scrollback_lines == 0)) {
      // libvterm wheel buttons: 4 = scroll up (0x40), 5 = scroll down (0x41)
      const int btn = lines > 0 ? 4 : 5;
      for (int i = 0; i < std::min(4, std::abs(lines)); ++i) {
        mgr_.SendMouseEvent(active_tab_id_, snap->rows / 2, snap->cols / 2, btn, true);
      }
    } else if (snap->alt_screen) {
      const auto key = lines > 0 ? ssh_term::SpecialKey::Up : ssh_term::SpecialKey::Down;
      for (int i = 0; i < std::min(4, std::abs(lines)); ++i) {
        mgr_.SendSpecialKey(active_tab_id_, key);
      }
    } else {
      const int next = std::clamp(scroll_offsets_[active_tab_id_] + lines, 0, snap->scrollback_lines);
      scroll_offsets_[active_tab_id_] = next;
      window_->set_scroll_offset(next);
      ClearSelection();
      ClearHoverUrl();
      RenderActiveGrid(true);
    }
  });

  window_->on_scroll_to_bottom([this] {
    if (active_tab_id_ <= 0) return;
    scroll_offsets_[active_tab_id_] = 0;
    window_->set_scroll_offset(0);
    RenderActiveGrid(true);
  });

  window_->on_paste_clipboard([this] {
    if (active_tab_id_ <= 0) return;
    if (char* clip = SDL_GetClipboardText()) {
      if (*clip) {
        scroll_offsets_[active_tab_id_] = 0;
        window_->set_scroll_offset(0);
        ClearSelection();
        mgr_.PasteText(active_tab_id_, clip);
      }
      SDL_free(clip);
    }
  });

  window_->on_copy_viewport([this] { CopySelectionOrViewport(); });

  window_->on_clear_terminal([this] {
    if (active_tab_id_ <= 0) return;
    scroll_offsets_[active_tab_id_] = 0;
    window_->set_scroll_offset(0);
    ClearSelection();
    mgr_.ClearTab(active_tab_id_);
    RenderActiveGrid(true);
  });

  window_->on_reconnect_active([this] {
    if (active_tab_id_ <= 0) return;
    status_overlay_dismissed_.erase(active_tab_id_);
    window_->set_status_overlay_dismissed(false);
    const auto info = mgr_.GetTabInfo(active_tab_id_);
    if (info && info->track == ssh_term::TerminalTrackKind::P2p) {
      if (window_->get_p2p_available()) {
        const int32_t old_id = active_tab_id_;
        window_->invoke_new_p2p_tab();
        mgr_.CloseTab(old_id, false);
        SyncTabsModel();
      } else {
        ShowToast(Tr("当前 P2P 会话已离线，请先重新连接远端主机"));
      }
      return;
    }
    mgr_.ReconnectSshTab(active_tab_id_);
    SyncTabsModel();
  });

  window_->on_host_search_changed([this](slint::SharedString q) {
    host_filter_ = ssh_term::TrimShellSpec(std::string(q));
    SyncHostsModel();
  });

  window_->on_sftp_search_changed([this](slint::SharedString q) {
    sftp_filter_ = ssh_term::TrimShellSpec(std::string(q));
    SyncSftpModel();
  });

  window_->on_snippet_search_changed([this](slint::SharedString q) {
    snippet_filter_ = ssh_term::TrimShellSpec(std::string(q));
    SyncSnippetsModel();
  });

  window_->on_quick_launch_submit([this](slint::SharedString raw_s) {
    const std::string raw = ssh_term::TrimShellSpec(std::string(raw_s));
    if (raw.empty()) {
      window_->invoke_start_new_host();
      window_->set_editor_open(true);
      return;
    }
    const auto hosts = store_.StandaloneHosts();
    const std::string raw_lower = ssh_term::ToLowerAscii(raw);
    for (const auto& h : hosts) {
      if (ssh_term::ToLowerAscii(h.DisplayName()) == raw_lower ||
          ssh_term::ToLowerAscii(h.EndpointSummary()) == raw_lower) {
        window_->set_quick_launch_input(S(""));
        OpenSshHostRecord(h);
        return;
      }
    }
    const auto parsed = ssh_term::ParseSshQuickTarget(raw);
    if (!parsed || parsed->host.empty()) {
      ShowToast(Tr("无法识别，请输入 user@host:port 或 ssh -p 22 user@host"));
      return;
    }
    const uint16_t target_port = parsed->port > 0 ? parsed->port : 22;
    const std::string target_host_lower = ssh_term::ToLowerAscii(parsed->host);
    const std::string target_user_lower = ssh_term::ToLowerAscii(parsed->username);
    for (const auto& h : hosts) {
      if (ssh_term::ToLowerAscii(h.host) == target_host_lower && h.port == target_port &&
          (target_user_lower.empty() || ssh_term::ToLowerAscii(h.username) == target_user_lower)) {
        window_->set_quick_launch_input(S(""));
        OpenSshHostRecord(h);
        return;
      }
    }
    window_->set_quick_launch_input(S(""));
    window_->invoke_start_new_host();
    window_->set_edit_name(S(parsed->host));
    window_->set_edit_host(S(parsed->host));
    window_->set_edit_port(S(std::to_string(target_port)));
    window_->set_edit_username(S(parsed->username.empty() ? "root" : parsed->username));
    window_->set_editor_open(true);
    ShowToast(Tr("已解析连接目标，请补充认证凭据后连接"));
  });

  // Full keyboard routing (macOS Slint Cmd<->Ctrl fix + modifier key filter + VT / 0ms OOB SIGINT)
  window_->on_key_input([this](slint::SharedString text_s, bool ctrl, bool alt, bool shift, bool meta) {
    const std::string t(text_s);
    if (t.empty() || IsStandaloneModifierKey(t)) return;

#if defined(__APPLE__)
    // CRITICAL: Slint on macOS maps Command (⌘) -> modifiers.control and Control (⌃) -> modifiers.meta!
    const bool cmd_key = ctrl;
    const bool ctrl_key = meta;
    const bool app_mod = cmd_key && !ctrl_key && !alt;
    const bool zoom_mod = cmd_key && !ctrl_key && !alt;
    const bool tab_num_mod = cmd_key && !ctrl_key && !alt;
#else
    const bool cmd_key = meta;
    const bool ctrl_key = ctrl;
    const bool app_mod = ctrl_key && shift && !alt && !cmd_key;
    const bool zoom_mod = ctrl_key && shift && !alt && !cmd_key;
    const bool tab_num_mod = ctrl_key && shift && !alt && !cmd_key;
#endif

    if (app_mod && (t == "t" || t == "T")) {
#if defined(__APPLE__)
      if (shift && window_->get_p2p_available()) {
        window_->invoke_new_p2p_tab();
        return;
      }
#endif
      window_->invoke_start_new_host();
      window_->set_editor_open(true);
      return;
    }
    if (app_mod && (t == "b" || t == "B")) {
      ToggleDrawer();
      return;
    }
    if (app_mod && (t == "w" || t == "W")) {
      if (active_tab_id_ > 0) window_->invoke_close_tab(active_tab_id_, false);
      return;
    }
    if (app_mod && (t == "k" || t == "K")) {
      if (active_tab_id_ > 0) window_->invoke_clear_terminal();
      return;
    }
    if (zoom_mod && (t == "=" || t == "+")) {
      window_->invoke_adjust_font_size(1);
      return;
    }
    if (zoom_mod && (t == "-" || t == "_")) {
      window_->invoke_adjust_font_size(-1);
      return;
    }
    if (zoom_mod && (t == "0" || t == ")")) {
      window_->invoke_reset_font_size();
      return;
    }
    if (tab_num_mod && t.size() == 1) {
      const int idx = DigitFromShiftedKey(t[0]);
      if (idx >= 0) {
        const auto tabs = mgr_.ListTabs();
        if (static_cast<std::size_t>(idx) < tabs.size()) {
          window_->invoke_select_tab(tabs[static_cast<std::size_t>(idx)].tab_id);
        }
        return;
      }
    }
    // Copy: macOS Cmd+C (when selection exists) or Cmd+Shift+C / Win+Linux Ctrl+Shift+C
#if defined(__APPLE__)
    if (cmd_key && !ctrl_key && !alt && (t == "c" || t == "C")) {
      if (active_tab_id_ > 0 && (has_selection_ || shift)) {
        CopySelectionOrViewport();
      }
      return;
    }
#endif
    if (ctrl_key && shift && !alt && !cmd_key && (t == "c" || t == "C")) {
      if (active_tab_id_ > 0) CopySelectionOrViewport();
      return;
    }

    if (active_tab_id_ <= 0) return;

    // Platform paste shortcut
    if ((cmd_key && !ctrl_key && !alt && (t == "v" || t == "V")) ||
        (ctrl_key && shift && !alt && !cmd_key && (t == "v" || t == "V"))) {
      window_->invoke_paste_clipboard();
      return;
    }

    // Never leak unhandled Command/Super shortcuts (Cmd+Q/H/M/S/etc.) into remote shell!
    if (cmd_key) return;

    scroll_offsets_[active_tab_id_] = 0;
    window_->set_scroll_offset(0);
    ClearSelection();
    ClearHoverUrl();

    uint32_t mods = 0;
    if (shift) mods |= ssh_term::kModShift;
    if (alt) mods |= ssh_term::kModAlt;
    if (ctrl_key) mods |= ssh_term::kModCtrl;

    if (ctrl_key && !alt && (t == "c" || t == "C" || t == "\x03")) {
      mgr_.SendSignal(active_tab_id_, 2);  // 0ms OOB SIGINT on P2P, 0x03 on SSH
      return;
    }

    using SK = ssh_term::SpecialKey;
    if (t == "\n" || t == "\r") {
      mgr_.SendSpecialKey(active_tab_id_, shift ? SK::ShiftEnter : SK::Enter, mods);
      return;
    }
    if (t == "\x1b") { mgr_.SendSpecialKey(active_tab_id_, SK::Escape, mods); return; }
    if (t == "\t") { mgr_.SendSpecialKey(active_tab_id_, shift ? SK::ShiftTab : SK::Tab, mods); return; }
    if (t == "\x19") { mgr_.SendSpecialKey(active_tab_id_, SK::ShiftTab, mods); return; }  // Slint Key.Backtab
    if (t == "\x08") { mgr_.SendSpecialKey(active_tab_id_, SK::Backspace, mods); return; }
    if (t == "\x7f" || t == "\xef\x9c\xa8") { mgr_.SendSpecialKey(active_tab_id_, SK::Delete, mods); return; }
    if (t == "\xef\x9c\x80") { mgr_.SendSpecialKey(active_tab_id_, SK::Up, mods); return; }
    if (t == "\xef\x9c\x81") { mgr_.SendSpecialKey(active_tab_id_, SK::Down, mods); return; }
    if (t == "\xef\x9c\x82") { mgr_.SendSpecialKey(active_tab_id_, SK::Left, mods); return; }
    if (t == "\xef\x9c\x83") { mgr_.SendSpecialKey(active_tab_id_, SK::Right, mods); return; }
    if (t == "\xef\x9c\xa9") { mgr_.SendSpecialKey(active_tab_id_, SK::Home, mods); return; }
    if (t == "\xef\x9c\xab") { mgr_.SendSpecialKey(active_tab_id_, SK::End, mods); return; }
    if (t == "\xef\x9c\xac") { mgr_.SendSpecialKey(active_tab_id_, SK::PageUp, mods); return; }
    if (t == "\xef\x9c\xad") { mgr_.SendSpecialKey(active_tab_id_, SK::PageDown, mods); return; }
    if (t == "\xef\x9c\xa7") { mgr_.SendSpecialKey(active_tab_id_, SK::Insert, mods); return; }
    if (t.size() == 3 && static_cast<unsigned char>(t[0]) == 0xef &&
        static_cast<unsigned char>(t[1]) == 0x9c &&
        static_cast<unsigned char>(t[2]) >= 0x84 && static_cast<unsigned char>(t[2]) <= 0x8f) {
      const int idx = static_cast<unsigned char>(t[2]) - 0x84;
      mgr_.SendSpecialKey(active_tab_id_, static_cast<SK>(static_cast<int>(SK::F1) + idx), mods);
      return;
    }

    mgr_.SendText(active_tab_id_, t, mods);
  });

  // Saved Hosts & Editor callbacks
  window_->on_connect_saved_host([this](slint::SharedString id) {
    if (auto h = store_.FindById(std::string(id))) OpenSshHostRecord(*h);
  });

  window_->on_import_openssh_config([this] {
    const int imported = store_.ImportFromOpenSshConfig();
    SyncHostsModel();
    if (imported > 0) {
      ShowToast(Fmt("已从 ~/.ssh/config 导入 {0} 台主机", {std::to_string(imported)}));
    } else {
      ShowToast(Tr("未在 ~/.ssh/config 中发现可导入的新主机"));
    }
  });

  window_->on_start_new_host([this] {
    window_->set_edit_host_id(S(""));
    window_->set_edit_linked_device_id(S(""));
    window_->set_edit_linked_device_name(S(""));
    window_->set_edit_quick_parse(S(""));
    window_->set_edit_name(S(""));
    window_->set_edit_host(S(""));
    window_->set_edit_port(S("22"));
    window_->set_edit_username(S("root"));
    window_->set_edit_auth_kind(0);
    window_->set_edit_password(S(""));
    window_->set_edit_pem(S(""));
    window_->set_edit_pem_path(S(""));
    window_->set_edit_passphrase(S(""));
    ApplyShellSpecToEditor(window_, "");
    window_->set_edit_startup_cmd(S(""));
    SyncJumpHostOptions("", "");
    window_->set_edit_pinned_fp(S(""));
    window_->set_edit_test_result(S(""));
  });

  window_->on_start_edit_host([this](slint::SharedString id) {
    auto h = store_.FindById(std::string(id));
    if (!h) return;
    window_->set_edit_host_id(S(h->id));
    window_->set_edit_linked_device_id(S(h->linked_device_id));
    window_->set_edit_linked_device_name(S(""));
    window_->set_edit_name(S(h->name));
    window_->set_edit_host(S(h->host));
    window_->set_edit_port(S(std::to_string(h->port)));
    window_->set_edit_username(S(h->username));
    window_->set_edit_auth_kind(static_cast<int>(h->auth_kind));
    window_->set_edit_password(S(store_.LoadSecret(h->id, "password")));
    window_->set_edit_pem(S(store_.LoadSecret(h->id, "pem")));
    window_->set_edit_pem_path(S(h->private_key_path));
    window_->set_edit_passphrase(S(store_.LoadSecret(h->id, "passphrase")));
    ApplyShellSpecToEditor(window_, h->preferred_shell);
    window_->set_edit_startup_cmd(S(h->startup_command));
    SyncJumpHostOptions(h->id, h->jump_host_id);
    window_->set_edit_pinned_fp(S(h->pinned_fingerprint_sha256));
    window_->set_edit_test_result(S(""));
  });

  window_->on_delete_saved_host([this](slint::SharedString id) {
    store_.DeleteHost(std::string(id));
    SyncHostsModel();
    ShowToast(Tr("已删除 SSH 主机配置"));
  });

  window_->on_parse_quick_target([this](slint::SharedString raw) {
    const auto parsed = ssh_term::ParseSshQuickTarget(std::string(raw));
    if (!parsed) {
      window_->set_edit_test_ok(false);
      window_->set_edit_test_result(S(Tr("无法识别，请使用 user@host:port 或 ssh -p 22 user@host")));
      return;
    }
    if (!parsed->host.empty()) window_->set_edit_host(S(parsed->host));
    if (!parsed->username.empty()) window_->set_edit_username(S(parsed->username));
    if (parsed->port > 0) window_->set_edit_port(S(std::to_string(parsed->port)));
    if (window_->get_edit_name().empty() && !parsed->host.empty()) {
      window_->set_edit_name(S(parsed->host));
    }
    window_->set_edit_quick_parse(S(""));
    window_->set_edit_test_ok(true);
    window_->set_edit_test_result(S(Tr("已自动填充主机、端口与用户名")));
  });

  window_->on_browse_pem_file([this] {
    PickOpenFileAsync(Tr("选择 SSH 私钥文件"), [this](std::string path) {
      if (path.empty()) return;
      std::ifstream in(std::filesystem::path(path), std::ios::binary);
      if (in.is_open()) {
        std::ostringstream ss;
        ss << in.rdbuf();
        window_->set_edit_pem(S(ss.str()));
        window_->set_edit_pem_path(S(path));
      } else {
        ShowToast(Fmt("无法读取私钥文件：{0}", {path}));
      }
    });
  });

  window_->on_reset_editor_fingerprint([this] { window_->set_edit_pinned_fp(S("")); });

  auto collect_draft = [this](std::string& validation_error, bool allow_p2p_only) -> std::optional<DesktopSshHost> {
    DesktopSshHost h;
    const std::string existing_id = std::string(window_->get_edit_host_id());
    if (!existing_id.empty()) {
      if (auto cur = store_.FindById(existing_id)) {
        // Preserve favorite, port_forwards, etc. when editing!
        h = *cur;
      }
    }
    h.id = existing_id;
    h.linked_device_id = std::string(window_->get_edit_linked_device_id());
    h.name = ssh_term::TrimShellSpec(std::string(window_->get_edit_name()));
    h.host = ssh_term::TrimShellSpec(std::string(window_->get_edit_host()));
    h.username = ssh_term::TrimShellSpec(std::string(window_->get_edit_username()));
    h.prefer_ssh = window_->get_edit_prefer_ssh();
    h.auto_fallback = window_->get_edit_auto_fallback();
    const bool p2p_only_policy =
        allow_p2p_only && !h.linked_device_id.empty() && !h.prefer_ssh && !h.auto_fallback;
    if (!p2p_only_policy && (h.host.empty() || h.username.empty())) {
      validation_error = Tr("请填写主机地址与用户名");
      return std::nullopt;
    }
    const std::string port_str = ssh_term::TrimShellSpec(std::string(window_->get_edit_port()));
    if (!port_str.empty() || !p2p_only_policy) {
      try {
        std::size_t consumed = 0;
        const int p = std::stoi(port_str, &consumed);
        if (consumed != port_str.size() || p < 1 || p > 65535) {
          validation_error = Tr("端口必须为 1–65535 之间的整数");
          return std::nullopt;
        }
        h.port = static_cast<uint16_t>(p);
      } catch (...) {
        validation_error = Tr("端口必须为 1–65535 之间的整数");
        return std::nullopt;
      }
    }
    const int ak = window_->get_edit_auth_kind();
    switch (ak) {
      case 1: h.auth_kind = ssh_term::SshAuthKind::PrivateKey; break;
      case 2: h.auth_kind = ssh_term::SshAuthKind::KeyboardInteractive; break;
      case 3: h.auth_kind = ssh_term::SshAuthKind::Agent; break;
      default: h.auth_kind = ssh_term::SshAuthKind::Password; break;
    }
    h.private_key_path = ssh_term::TrimShellSpec(std::string(window_->get_edit_pem_path()));
    h.preferred_shell = ReadShellSpecFromEditor(window_);
    h.startup_command = std::string(window_->get_edit_startup_cmd());
    const int jidx = window_->get_edit_jump_index();
    h.jump_host_id = (jidx > 0 && static_cast<std::size_t>(jidx) < edit_jump_ids_.size())
                         ? edit_jump_ids_[static_cast<std::size_t>(jidx)]
                         : std::string{};
    if (!h.id.empty() && !h.jump_host_id.empty() &&
        store_.WouldCreateJumpCycle(h.id, h.jump_host_id)) {
      validation_error = Tr("所选跳板机会形成循环跳转，请重新选择");
      return std::nullopt;
    }
    h.pinned_fingerprint_sha256 = std::string(window_->get_edit_pinned_fp());
    return h;
  };

  window_->on_test_editor_connection([this, collect_draft] {
    std::string verr;
    const auto draft = collect_draft(verr, /*allow_p2p_only=*/false);
    if (!draft) {
      window_->set_edit_test_ok(false);
      window_->set_edit_test_result(S(verr));
      return;
    }
    // Pass empty accept_fingerprint so TOFU checks draft->pinned_fingerprint_sha256 cleanly.
    const auto cfg = store_.BuildConnectConfig(
        *draft, std::string(window_->get_edit_password()), std::string(window_->get_edit_pem()),
        std::string(window_->get_edit_passphrase()), "", 80, 24, default_shell_);
    window_->set_edit_testing(true);
    window_->set_edit_test_result(S(Tr("正在测试 SSH 握手与认证…")));
    auto alive = alive_;
    std::thread([this, alive, cfg] {
      const auto res = ssh_term::SshTransport::TestConnection(cfg);
      if (!alive->load()) return;
      PostUiTask([this, alive, res] {
        if (!alive->load()) return;
        window_->set_edit_testing(false);
        if (res.ok) {
          window_->set_edit_test_ok(true);
          if (!res.fingerprint_sha256.empty()) {
            window_->set_edit_pinned_fp(S(res.fingerprint_sha256));
          }
          window_->set_edit_test_result(
              S(Fmt("✓ 连接与认证成功 · 延迟 {0} ms ({1})",
                    {std::to_string(res.latency_ms), res.algorithm})));
        } else if (res.host_key_prompt.has_value()) {
          const auto& prompt = *res.host_key_prompt;
          window_->set_edit_test_ok(false);
          if (prompt.jump_hop_index >= 0) {
            // NEVER write a jump hop's fingerprint into the target host's edit_pinned_fp!
            const std::string ep = prompt.host + ":" + std::to_string(prompt.port);
            window_->set_edit_test_result(S(Fmt(
                prompt.is_changed
                    ? "⚠ 跳板机 #{0} ({1}) 公钥指纹已变更，请先单独测试/连接该跳板机或在保存后通过 TOFU 弹窗核对"
                    : "⚠ 跳板机 #{0} ({1}) 尚未信任公钥指纹，请先单独测试/连接该跳板机或在保存后通过 TOFU 弹窗核对",
                {std::to_string(prompt.jump_hop_index + 1), ep})));
          } else if (prompt.is_changed) {
            window_->set_edit_test_result(S(Fmt(
                "⚠ 主机公钥指纹已变更 ({0})，如需信任请先点击上方「重置」指纹或保存后在 TOFU 弹窗核对",
                {prompt.algorithm})));
          } else {
            window_->set_edit_test_result(S(Fmt(
                "首次发现目标主机指纹 ({0} · {1})，请保存后连接并在 TOFU 弹窗核对确认",
                {prompt.algorithm, prompt.fingerprint_sha256})));
          }
        } else {
          window_->set_edit_test_ok(false);
          window_->set_edit_test_result(S("✕ " + (res.error.empty() ? Tr("连接失败") : res.error)));
        }
      });
    }).detach();
  });

  window_->on_save_editor_host([this, collect_draft](bool connect_now) {
    std::string verr;
    auto draft_opt = collect_draft(verr, /*allow_p2p_only=*/!connect_now);
    if (!draft_opt) {
      window_->set_edit_test_ok(false);
      window_->set_edit_test_result(S(verr));
      return;
    }
    auto draft = std::move(*draft_opt);
    const std::string pwd(window_->get_edit_password());
    const std::string pem(window_->get_edit_pem());
    const std::string pass(window_->get_edit_passphrase());
    if (draft.id.empty()) {
      draft.id = "ssh-" + std::to_string(
                              std::chrono::steady_clock::now().time_since_epoch().count());
    }
    const bool uses_pwd = (draft.auth_kind == ssh_term::SshAuthKind::Password ||
                           draft.auth_kind == ssh_term::SshAuthKind::KeyboardInteractive);
    const bool uses_pem = (draft.auth_kind == ssh_term::SshAuthKind::PrivateKey);
    store_.UpsertHost(draft, uses_pwd ? std::optional(pwd) : std::nullopt,
                      uses_pem ? std::optional(pem) : std::nullopt,
                      uses_pem ? std::optional(pass) : std::nullopt);
    SyncHostsModel();
    window_->set_editor_open(false);
    if (connect_now && !draft.host.empty()) {
      OpenSshHostRecord(draft);
    } else {
      if (draft.IsStandalone()) {
        window_->set_active_drawer(S("hosts"));
      }
      ShowToast(Tr("SSH 主机配置已加密保存"));
    }
  });

  // TOFU callbacks (resolves exact jump hop ID via ResolveJumpChain instead of FindByEndpoint!)
  window_->on_tofu_accept([this] {
    if (pending_tofu_tab_id_ > 0 && !pending_tofu_fp_.empty()) {
      if (pending_tofu_jump_idx_ >= 0) {
        std::string jump_host_id;
        if (auto it = tab_host_ids_.find(pending_tofu_tab_id_); it != tab_host_ids_.end()) {
          if (auto target_rec = store_.FindById(it->second)) {
            const auto chain = store_.ResolveJumpChain(*target_rec);
            if (static_cast<std::size_t>(pending_tofu_jump_idx_) < chain.size()) {
              jump_host_id = chain[static_cast<std::size_t>(pending_tofu_jump_idx_)].id;
            }
          }
        }
        if (jump_host_id.empty()) {
          if (auto fallback_rec = store_.FindByEndpoint(pending_tofu_host_, pending_tofu_port_)) {
            jump_host_id = fallback_rec->id;
          }
        }
        if (!jump_host_id.empty()) {
          store_.PinFingerprint(jump_host_id, pending_tofu_fp_);
          SyncHostsModel();
        }
      } else if (auto it = tab_host_ids_.find(pending_tofu_tab_id_); it != tab_host_ids_.end()) {
        store_.PinFingerprint(it->second, pending_tofu_fp_);
        SyncHostsModel();
      }
      mgr_.ReconnectSshTab(pending_tofu_tab_id_, pending_tofu_fp_);
    }
    window_->set_tofu_visible(false);
    SyncTabsModel();
  });

  window_->on_tofu_reject([this] {
    if (pending_tofu_tab_id_ > 0) {
      mgr_.CloseTab(pending_tofu_tab_id_, false);
    }
    window_->set_tofu_visible(false);
    SyncTabsModel();
  });

  // 2FA / Keyboard-Interactive Auth Challenge callbacks (supports up to 3 prompts)
  window_->on_submit_auth_challenge(
      [this](slint::SharedString a1, slint::SharedString a2, slint::SharedString a3) {
        if (pending_auth_tab_id_ <= 0) return;
        std::vector<std::string> answers;
        answers.push_back(std::string(a1));
        if (pending_auth_prompt_count_ >= 2) answers.push_back(std::string(a2));
        if (pending_auth_prompt_count_ >= 3) answers.push_back(std::string(a3));
        mgr_.SubmitAuthChallenge(pending_auth_tab_id_, std::move(answers));
        window_->set_auth_answer_1(S(""));
        window_->set_auth_answer_2(S(""));
        window_->set_auth_answer_3(S(""));
        window_->set_auth_challenge_visible(false);
        pending_auth_tab_id_ = 0;
      });

  window_->on_cancel_auth_challenge([this] {
    if (pending_auth_tab_id_ > 0) {
      mgr_.CancelAuthChallenge(pending_auth_tab_id_);
    }
    window_->set_auth_answer_1(S(""));
    window_->set_auth_answer_2(S(""));
    window_->set_auth_answer_3(S(""));
    window_->set_auth_challenge_visible(false);
    pending_auth_tab_id_ = 0;
  });

  // SFTP callbacks
  window_->on_sftp_navigate([run_sftp_list](slint::SharedString path) {
    run_sftp_list(std::string(path));
  });

  window_->on_sftp_home([run_sftp_list] { run_sftp_list("~"); });

  window_->on_sftp_refresh([this, run_sftp_list] {
    run_sftp_list(std::string(window_->get_sftp_path()));
  });

  window_->on_sftp_up([this, run_sftp_list] {
    run_sftp_list(ParentPath(std::string(window_->get_sftp_path())));
  });

  window_->on_sftp_cancel_transfer([this] {
    if (sftp_transfer_cancel_) {
      sftp_transfer_cancel_->store(true);
      ShowToast(Tr("正在取消 SFTP 传输…"));
    }
  });

  window_->on_sftp_upload([this, run_sftp_list] {
    if (active_tab_id_ <= 0 || window_->get_sftp_transfer_active()) return;
    const int32_t tab_id = active_tab_id_;
    const std::string dir(window_->get_sftp_path());
    PickOpenFileAsync(Tr("选择要通过 SFTP 上传的文件"), [this, tab_id, dir, run_sftp_list](std::string local_path) {
      if (local_path.empty() || tab_id != active_tab_id_ || window_->get_sftp_transfer_active()) return;
      const std::string fname = std::filesystem::path(local_path).filename().string();
      const std::string remote_path = (!dir.empty() && dir.back() == '/') ? (dir + fname) : (dir + "/" + fname);
      auto cancel = std::make_shared<std::atomic<bool>>(false);
      sftp_transfer_cancel_ = cancel;
      sftp_transfer_tab_id_ = tab_id;
      auto alive = alive_;
      window_->set_sftp_error(S(""));
      window_->set_sftp_transfer_active(true);
      window_->set_sftp_transfer_label(S(Fmt("上传 {0}", {fname})));
      window_->set_sftp_transfer_pct(0);
      std::thread([this, alive, cancel, tab_id, local_path, remote_path, fname, dir, run_sftp_list] {
        std::string err;
        auto last_ui = std::chrono::steady_clock::now();
        const bool ok = mgr_.SftpUploadFile(
            tab_id, local_path, remote_path,
            [this, alive, fname, &last_ui](const ssh_term::SftpTransferProgress& p) {
              const auto now = std::chrono::steady_clock::now();
              if (p.transferred < p.total &&
                  (now - last_ui) < std::chrono::milliseconds(80)) {
                return;
              }
              last_ui = now;
              const int pct = p.total > 0
                                  ? static_cast<int>((p.transferred * 100) / p.total)
                                  : 0;
              const std::string lbl = Fmt("上传 {0}", {fname}) + " (" + FormatBytes(p.transferred) +
                                      "/" + FormatBytes(p.total) + ")";
              PostUiTask([this, alive, pct, lbl] {
                if (!alive->load()) return;
                window_->set_sftp_transfer_label(S(lbl));
                window_->set_sftp_transfer_pct(std::clamp(pct, 0, 100));
              });
            },
            cancel.get(), err);
        if (!alive->load()) return;
        PostUiTask([this, alive, tab_id, ok, err, dir, run_sftp_list] {
          if (!alive->load()) return;
          window_->set_sftp_transfer_active(false);
          sftp_transfer_cancel_.reset();
          sftp_transfer_tab_id_ = 0;
          if (ok) {
            ShowToast(Tr("SFTP 上传完成"));
            if (tab_id == active_tab_id_) run_sftp_list(dir);
          } else if (tab_id == active_tab_id_) {
            window_->set_sftp_error(S(err.empty() ? Tr("上传失败") : err));
          }
        });
      }).detach();
    });
  });

  window_->on_sftp_download([this](slint::SharedString remote_path, slint::SharedString name) {
    if (active_tab_id_ <= 0 || window_->get_sftp_transfer_active()) return;
    const int32_t tab_id = active_tab_id_;
    const std::string rpath(remote_path);
    const std::string fname(name);
    PickSaveFileAsync(Tr("保存 SFTP 下载文件"), fname, [this, tab_id, rpath, fname](std::string lpath) {
      if (lpath.empty() || tab_id != active_tab_id_ || window_->get_sftp_transfer_active()) return;
      auto cancel = std::make_shared<std::atomic<bool>>(false);
      sftp_transfer_cancel_ = cancel;
      sftp_transfer_tab_id_ = tab_id;
      auto alive = alive_;
      window_->set_sftp_error(S(""));
      window_->set_sftp_transfer_active(true);
      window_->set_sftp_transfer_label(S(Fmt("下载 {0}", {fname})));
      window_->set_sftp_transfer_pct(0);
      std::thread([this, alive, cancel, tab_id, rpath, lpath, fname] {
        std::string err;
        auto last_ui = std::chrono::steady_clock::now();
        const bool ok = mgr_.SftpDownloadFile(
            tab_id, rpath, lpath,
            [this, alive, fname, &last_ui](const ssh_term::SftpTransferProgress& p) {
              const auto now = std::chrono::steady_clock::now();
              if (p.transferred < p.total &&
                  (now - last_ui) < std::chrono::milliseconds(80)) {
                return;
              }
              last_ui = now;
              const int pct = p.total > 0
                                  ? static_cast<int>((p.transferred * 100) / p.total)
                                  : 0;
              const std::string lbl = Fmt("下载 {0}", {fname}) + " (" + FormatBytes(p.transferred) +
                                      "/" + FormatBytes(p.total) + ")";
              PostUiTask([this, alive, pct, lbl] {
                if (!alive->load()) return;
                window_->set_sftp_transfer_label(S(lbl));
                window_->set_sftp_transfer_pct(std::clamp(pct, 0, 100));
              });
            },
            cancel.get(), err);
        if (!alive->load()) return;
        PostUiTask([this, alive, tab_id, ok, err] {
          if (!alive->load()) return;
          window_->set_sftp_transfer_active(false);
          sftp_transfer_cancel_.reset();
          sftp_transfer_tab_id_ = 0;
          if (ok) ShowToast(Tr("SFTP 下载完成"));
          else if (tab_id == active_tab_id_) window_->set_sftp_error(S(err.empty() ? Tr("下载失败") : err));
        });
      }).detach();
    });
  });

  window_->on_sftp_mkdir([this, run_sftp_list](slint::SharedString name) {
    if (active_tab_id_ <= 0 || name.empty()) return;
    const std::string leaf = ssh_term::TrimShellSpec(std::string(name));
    if (!IsValidRemoteLeafName(leaf)) {
      window_->set_sftp_error(S(Tr("文件夹名不能包含 /、\\ 或 ..")));
      return;
    }
    const std::string dir(window_->get_sftp_path());
    const std::string target = (!dir.empty() && dir.back() == '/') ? (dir + leaf)
                                                                    : (dir + "/" + leaf);
    const int32_t tab_id = active_tab_id_;
    auto alive = alive_;
    window_->set_sftp_mkdir_name(S(""));
    std::thread([this, alive, tab_id, target, dir, run_sftp_list] {
      std::string err;
      const bool ok = mgr_.SftpMkdir(tab_id, target, err);
      if (!alive->load()) return;
      PostUiTask([this, alive, tab_id, ok, err, dir, run_sftp_list] {
        if (!alive->load() || tab_id != active_tab_id_) return;
        if (ok) run_sftp_list(dir);
        else window_->set_sftp_error(S(err));
      });
    }).detach();
  });

  window_->on_sftp_rename([this, run_sftp_list](slint::SharedString old_path_s,
                                                slint::SharedString new_name_s) {
    if (active_tab_id_ <= 0) return;
    const std::string old_path(old_path_s);
    const std::string new_name = ssh_term::TrimShellSpec(std::string(new_name_s));
    if (old_path.empty() || !IsValidRemoteLeafName(new_name)) {
      window_->set_sftp_error(S(Tr("新名称不能包含 /、\\ 或 ..")));
      return;
    }
    const std::string dir = ParentPath(old_path);
    const std::string new_path = (dir == "/") ? ("/" + new_name) : (dir + "/" + new_name);
    const std::string cur_dir(window_->get_sftp_path());
    const int32_t tab_id = active_tab_id_;
    auto alive = alive_;
    window_->set_sftp_rename_path(S(""));
    window_->set_sftp_rename_input(S(""));
    std::thread([this, alive, tab_id, old_path, new_path, cur_dir, run_sftp_list] {
      std::string err;
      const bool ok = mgr_.SftpRename(tab_id, old_path, new_path, err);
      if (!alive->load()) return;
      PostUiTask([this, alive, tab_id, ok, err, cur_dir, run_sftp_list] {
        if (!alive->load() || tab_id != active_tab_id_) return;
        if (ok) {
          ShowToast(Tr("重命名成功"));
          run_sftp_list(cur_dir);
        } else {
          window_->set_sftp_error(S(err.empty() ? Tr("重命名失败") : err));
        }
      });
    }).detach();
  });

  window_->on_sftp_remove([this, run_sftp_list](slint::SharedString path, bool is_dir) {
    if (active_tab_id_ <= 0) return;
    const std::string dir(window_->get_sftp_path());
    const int32_t tab_id = active_tab_id_;
    auto alive = alive_;
    std::thread([this, alive, tab_id, p = std::string(path), is_dir, dir, run_sftp_list] {
      std::string err;
      const bool ok = mgr_.SftpRemove(tab_id, p, is_dir, err);
      if (!alive->load()) return;
      PostUiTask([this, alive, tab_id, ok, err, dir, run_sftp_list] {
        if (!alive->load() || tab_id != active_tab_id_) return;
        if (ok) {
          ShowToast(Tr("已删除远端条目"));
          run_sftp_list(dir);
        } else {
          window_->set_sftp_error(S(err));
        }
      });
    }).detach();
  });

  // Live -L Port Forwarding callbacks
  window_->on_add_port_forward(
      [this](slint::SharedString lp_s, slint::SharedString rh_s, slint::SharedString rp_s) {
        if (active_tab_id_ <= 0) return;
        try {
          const int lp = std::stoi(std::string(lp_s));
          const int rp = std::stoi(std::string(rp_s));
          if (lp < 1 || lp > 65535 || rp < 1 || rp > 65535) {
            window_->set_pf_error(S(Tr("请输入有效的端口号 (1–65535)")));
            return;
          }
          ssh_term::PortForwardRule rule;
          rule.id = "pf-" + std::to_string(
                                std::chrono::steady_clock::now().time_since_epoch().count());
          rule.local_host = "127.0.0.1";
          rule.local_port = static_cast<uint16_t>(lp);
          rule.remote_host = ssh_term::TrimShellSpec(std::string(rh_s));
          if (rule.remote_host.empty()) rule.remote_host = "127.0.0.1";
          rule.remote_port = static_cast<uint16_t>(rp);
          rule.auto_start = true;
          std::string err;
          if (!mgr_.AddPortForward(active_tab_id_, rule, err)) {
            window_->set_pf_error(S(err.empty() ? Tr("启动端口转发失败") : err));
          } else {
            window_->set_pf_error(S(""));
            window_->set_pf_local_port(S(""));
            window_->set_pf_remote_port(S(""));
            ShowToast(Fmt("已开启本地端口转发 127.0.0.1:{0}", {std::to_string(lp)}));
          }
          SyncForwardsModel();
        } catch (...) {
          window_->set_pf_error(S(Tr("请输入有效的端口号 (1–65535)")));
        }
      });

  window_->on_remove_port_forward([this](slint::SharedString rid) {
    if (active_tab_id_ <= 0) return;
    mgr_.RemovePortForward(active_tab_id_, std::string(rid));
    SyncForwardsModel();
  });

  window_->on_copy_text([this](slint::SharedString txt) {
    SDL_SetClipboardText(std::string(txt).c_str());
    ShowToast(Tr("已复制到剪贴板"));
  });

  window_->on_open_url([](slint::SharedString url) {
    OpenExternalUrlSafe(std::string(url));
  });

  // Snippets callbacks
  window_->on_run_snippet([this](slint::SharedString id) {
    if (active_tab_id_ <= 0) {
      ShowToast(Tr("请先打开或连接一个终端标签页"));
      return;
    }
    for (const auto& sn : store_.AllSnippets()) {
      if (sn.id == std::string(id)) {
        const std::string payload = sn.auto_enter ? (sn.command + "\r") : sn.command;
        mgr_.SendRaw(active_tab_id_, payload);
        return;
      }
    }
  });

  window_->on_save_snippet([this](slint::SharedString id_s, slint::SharedString title_s,
                                  slint::SharedString cmd_s, bool auto_enter) {
    const std::string id(id_s);
    const std::string title = ssh_term::TrimShellSpec(std::string(title_s));
    const std::string cmd = ssh_term::TrimShellSpec(std::string(cmd_s));
    if (title.empty() || cmd.empty()) {
      ShowToast(Tr("请填写片段标题与命令内容"));
      return;
    }
    if (id.empty()) {
      store_.AddCustomSnippet(title, cmd, auto_enter);
      ShowToast(Tr("已保存快捷片段"));
    } else {
      store_.UpdateCustomSnippet(id, title, cmd, auto_enter);
      ShowToast(Tr("已更新快捷片段"));
    }
    window_->set_edit_snippet_id(S(""));
    window_->set_new_snippet_title(S(""));
    window_->set_new_snippet_cmd(S(""));
    window_->set_new_snippet_auto_enter(true);
    SyncSnippetsModel();
  });

  window_->on_delete_snippet([this](slint::SharedString id) {
    if (std::string(window_->get_edit_snippet_id()) == std::string(id)) {
      window_->set_edit_snippet_id(S(""));
      window_->set_new_snippet_title(S(""));
      window_->set_new_snippet_cmd(S(""));
    }
    store_.DeleteCustomSnippet(std::string(id));
    SyncSnippetsModel();
    ShowToast(Tr("已删除自定义片段"));
  });
}

void TerminalWindowController::SyncTabsModel() {
  const auto tabs = mgr_.ListTabs();
  if (tabs.empty()) {
    active_tab_id_ = 0;
  } else {
    const bool found = std::any_of(tabs.begin(), tabs.end(),
                                   [this](const auto& t) { return t.tab_id == active_tab_id_; });
    if (!found) active_tab_id_ = tabs.back().tab_id;
  }

  auto model = std::make_shared<slint::VectorModel<ui::TermTabItem>>();
  std::optional<ssh_term::TerminalTabInfo> active_info;
  for (const auto& t : tabs) {
    const bool active = (t.tab_id == active_tab_id_);
    if (active) active_info = t;
    model->push_back(ui::TermTabItem{
        t.tab_id,
        S(t.title.empty() ? t.subtitle : t.title),
        S(t.dynamic_title),
        S(t.cwd),
        S(t.subtitle),
        t.track == ssh_term::TerminalTrackKind::P2p,
        static_cast<int>(t.state),
        active,
    });
  }
  window_->set_tabs(model);
  window_->set_active_tab_id(active_tab_id_);

  if (!active_info) {
    window_->set_active_is_ssh(false);
    window_->set_active_is_p2p(false);
    window_->set_active_state(0);
    window_->set_active_cwd(S(""));
    window_->set_window_title(S("CrossDesk Terminal"));
    window_->set_active_status_badge(S(Tr("就绪 · 输入目标或选择主机")));
    window_->set_tofu_visible(false);
    window_->set_auth_challenge_visible(false);
    pending_auth_tab_id_ = 0;
    return;
  }

  window_->set_active_is_ssh(active_info->track == ssh_term::TerminalTrackKind::Ssh);
  window_->set_active_is_p2p(active_info->track == ssh_term::TerminalTrackKind::P2p);
  window_->set_active_state(static_cast<int>(active_info->state));
  window_->set_status_overlay_dismissed(status_overlay_dismissed_[active_info->tab_id]);
  window_->set_active_cwd(S(active_info->cwd));
  {
    const std::string proto = active_info->track == ssh_term::TerminalTrackKind::P2p ? "P2P" : "SSH";
    const std::string name = active_info->title.empty() ? active_info->subtitle : active_info->title;
    std::string st_label = Tr("连接中");
    if (active_info->state == ssh_term::TerminalTabState::Connected) st_label = Tr("已连接");
    else if (active_info->state == ssh_term::TerminalTabState::HostKeyVerify) st_label = Tr("核对指纹");
    else if (active_info->state == ssh_term::TerminalTabState::AuthChallenge) st_label = Tr("等待 2FA 验证");
    else if (active_info->state == ssh_term::TerminalTabState::Disconnected) st_label = Tr("已断开");
    else if (active_info->state == ssh_term::TerminalTabState::Exited) st_label = Tr("已退出");

    std::string badge = proto + " · " + name + " · " + st_label;
    if (!active_info->dynamic_title.empty() && active_info->dynamic_title != name) {
      badge += " — " + active_info->dynamic_title;
    }
    window_->set_active_status_badge(S(badge));
    window_->set_window_title(S(name + " — CrossDesk Terminal"));
    window_->set_active_grid_size(S(std::to_string(last_cols_) + "×" + std::to_string(last_rows_)));
  }

  if (active_info->state == ssh_term::TerminalTabState::Connecting) {
    window_->set_active_status_title(S(Tr("正在建立终端连接…")));
    window_->set_active_status_detail(S(active_info->subtitle));
  } else if (active_info->state == ssh_term::TerminalTabState::Disconnected) {
    window_->set_active_status_title(
        S(Tr(active_info->last_error.empty() ? "终端已断开" : "终端连接失败")));
    window_->set_active_status_detail(
        S(active_info->last_error.empty() ? Tr("请检查网络后点击重连") : active_info->last_error));
  } else if (active_info->state == ssh_term::TerminalTabState::Exited) {
    const std::string code_str = active_info->exit_code.has_value()
        ? Fmt("退出码: {0}", {std::to_string(*active_info->exit_code)})
        : Tr("远端 Shell 进程已结束");
    window_->set_active_status_title(S(Tr("终端会话已退出")));
    window_->set_active_status_detail(S(code_str));
  }

  // Strict TOFU modal
  if (active_info->state == ssh_term::TerminalTabState::HostKeyVerify &&
      active_info->host_key_prompt.has_value()) {
    const auto& p = *active_info->host_key_prompt;
    pending_tofu_tab_id_ = active_info->tab_id;
    pending_tofu_fp_ = p.fingerprint_sha256;
    pending_tofu_host_ = p.host;
    pending_tofu_port_ = p.port;
    pending_tofu_jump_idx_ = p.jump_hop_index;
    window_->set_tofu_changed(p.is_changed);
    window_->set_tofu_jump_hop(p.jump_hop_index);
    window_->set_tofu_host_port(S(p.host + ":" + std::to_string(p.port)));
    window_->set_tofu_algorithm(S(p.algorithm));
    window_->set_tofu_expected_fp(S(p.expected_fingerprint_sha256));
    window_->set_tofu_observed_fp(S(p.fingerprint_sha256));
    window_->set_tofu_visible(true);
  } else {
    window_->set_tofu_visible(false);
  }

  // Live 2FA / Keyboard-Interactive Auth Challenge modal (supports up to 3 prompts + auto-focus)
  if (active_info->state == ssh_term::TerminalTabState::AuthChallenge &&
      active_info->auth_challenge.has_value()) {
    const auto& ch = *active_info->auth_challenge;
    const bool new_challenge =
        (!window_->get_auth_challenge_visible() || pending_auth_tab_id_ != active_info->tab_id);
    pending_auth_tab_id_ = active_info->tab_id;
    pending_auth_prompt_count_ =
        static_cast<int>(std::min<std::size_t>(3, std::max<std::size_t>(1, ch.prompts.size())));
    window_->set_auth_challenge_host(S(ch.host + ":" + std::to_string(ch.port)));
    window_->set_auth_challenge_title(S(ch.name.empty() ? Tr("交互式身份验证 (2FA)") : ch.name));
    window_->set_auth_challenge_instruction(S(ch.instruction));
    window_->set_auth_prompt_count(pending_auth_prompt_count_);
    if (!ch.prompts.empty()) {
      window_->set_auth_prompt_1_label(S(ch.prompts[0].text.empty() ? Tr("验证码") : ch.prompts[0].text));
      window_->set_auth_prompt_1_echo(ch.prompts[0].echo);
    } else {
      window_->set_auth_prompt_1_label(S(Tr("验证码")));
      window_->set_auth_prompt_1_echo(true);
    }
    if (ch.prompts.size() >= 2) {
      window_->set_auth_prompt_2_label(S(ch.prompts[1].text.empty() ? Tr("第二因子") : ch.prompts[1].text));
      window_->set_auth_prompt_2_echo(ch.prompts[1].echo);
    } else {
      window_->set_auth_prompt_2_label(S(""));
      window_->set_auth_prompt_2_echo(false);
    }
    if (ch.prompts.size() >= 3) {
      window_->set_auth_prompt_3_label(S(ch.prompts[2].text.empty() ? Tr("第三因子") : ch.prompts[2].text));
      window_->set_auth_prompt_3_echo(ch.prompts[2].echo);
    } else {
      window_->set_auth_prompt_3_label(S(""));
      window_->set_auth_prompt_3_echo(false);
    }
    if (new_challenge) {
      window_->set_auth_answer_1(S(""));
      window_->set_auth_answer_2(S(""));
      window_->set_auth_answer_3(S(""));
    }
    window_->set_auth_challenge_visible(true);
    if (new_challenge) {
      window_->invoke_focus_auth_input();
    }
  } else {
    window_->set_auth_challenge_visible(false);
    pending_auth_tab_id_ = 0;
  }

  SyncForwardsModel();
}

void TerminalWindowController::SyncHostsModel() {
  auto all_model = std::make_shared<slint::VectorModel<ui::TermHostItem>>();
  auto filtered_model = std::make_shared<slint::VectorModel<ui::TermHostItem>>();
  for (const auto& h : store_.StandaloneHosts()) {
    const std::string display = h.DisplayName();
    const std::string ep = h.EndpointSummary();
    ui::TermHostItem item{
        S(h.id), S(display), S(ep),
        !h.jump_host_id.empty(), !h.pinned_fingerprint_sha256.empty(),
        S(AuthKindLabel(h.auth_kind, language_->load())),
    };
    all_model->push_back(item);
    if (host_filter_.empty() ||
        ContainsInsensitive(display, host_filter_) ||
        ContainsInsensitive(ep, host_filter_)) {
      filtered_model->push_back(std::move(item));
    }
  }
  window_->set_launchpad_hosts(all_model);
  window_->set_saved_hosts(filtered_model);
}

void TerminalWindowController::SyncSftpModel() {
  auto model = std::make_shared<slint::VectorModel<ui::TermSftpItem>>();
  for (const auto& e : all_sftp_entries_) {
    if (!sftp_filter_.empty() && !ContainsInsensitive(e.name, sftp_filter_)) {
      continue;
    }
    std::string detail = e.is_dir ? Tr("目录") : FormatBytes(e.size);
    if (e.is_symlink && !e.link_target.empty()) {
      detail += " → " + e.link_target;
    }
    model->push_back(ui::TermSftpItem{
        S(e.name), S(e.path), e.is_dir, e.is_symlink, S(detail),
    });
  }
  window_->set_sftp_entries(model);
}

void TerminalWindowController::SyncSnippetsModel() {
  auto model = std::make_shared<slint::VectorModel<ui::TermSnippetItem>>();
  for (const auto& s : store_.AllSnippets()) {
    const std::string title = s.builtin ? Tr(s.title.c_str()) : s.title;
    const std::string cat = Tr(s.category.c_str());
    if (!snippet_filter_.empty() &&
        !ContainsInsensitive(title, snippet_filter_) &&
        !ContainsInsensitive(s.title, snippet_filter_) &&
        !ContainsInsensitive(s.command, snippet_filter_) &&
        !ContainsInsensitive(cat, snippet_filter_)) {
      continue;
    }
    model->push_back(ui::TermSnippetItem{
        S(s.id), S(title), S(s.command), S(cat), s.auto_enter, s.builtin,
    });
  }
  window_->set_snippets(model);
}

void TerminalWindowController::SyncForwardsModel() {
  auto model = std::make_shared<slint::VectorModel<ui::TermForwardItem>>();
  if (active_tab_id_ > 0) {
    for (const auto& pf : mgr_.ListPortForwards(active_tab_id_)) {
      const std::string local_ep = pf.local_host + ":" + std::to_string(pf.local_port);
      const std::string summary = local_ep + " → " +
                                  pf.remote_host + ":" + std::to_string(pf.remote_port);
      const std::string stats = Fmt("连接:{0}", {std::to_string(pf.active_connections)}) + " ↑" +
                                FormatBytes(pf.bytes_tx) + " ↓" + FormatBytes(pf.bytes_rx);
      model->push_back(ui::TermForwardItem{S(pf.rule_id), S(summary), S(local_ep), S(stats),
                                           pf.listening});
    }
  }
  window_->set_port_forwards(model);
}

void TerminalWindowController::SyncP2pSessionsModel() {
  const std::string dev_id = ActiveP2pDeviceId();
  std::unordered_set<uint16_t> attached_nums;
  for (const auto& t : mgr_.ListTabs()) {
    if (t.track == ssh_term::TerminalTrackKind::P2p && t.p2p_device_id == dev_id &&
        t.remote_term_num > 0) {
      attached_nums.insert(t.remote_term_num);
    }
  }
  auto model = std::make_shared<slint::VectorModel<ui::TermP2pItem>>();
  int detached = 0;
  for (const auto& s : mgr_.RemoteP2pSessions(dev_id)) {
    const bool is_attached = attached_nums.find(s.term_num) != attached_nums.end();
    if (!is_attached) ++detached;
    const std::string title = s.title.empty() ? ("Terminal #" + std::to_string(s.term_num)) : s.title;
    const std::string state_cn = Tr((s.state == "running") ? "运行中" : "已退出");
    const std::string detail = s.shell + " · " + std::to_string(s.cols) + "×" +
                               std::to_string(s.rows) + " · " + state_cn;
    model->push_back(ui::TermP2pItem{S(s.term_id), static_cast<int>(s.term_num), S(title),
                                     S(detail), s.state == "running", is_attached});
  }
  window_->set_p2p_sessions(model);
  window_->set_p2p_detached_count(detached);
}

void TerminalWindowController::RenderActiveGrid(bool force) {
  if (active_tab_id_ <= 0) {
    window_->set_terminal_frame(slint::Image{});
    window_->set_scrollback_lines(0);
    window_->set_active_mouse_mode(0);
    last_rendered_tab_id_ = 0;
    return;
  }
  const float sf = std::max(0.75f, window_->window().scale_factor());
  if (renderer_.ConfigureFont(font_size_px_, sf)) {
    last_scale_factor_ = sf;
    force = true;
    RecalculateViewportGrid(true);
  }
  const int32_t offset = scroll_offsets_[active_tab_id_];
  const bool light_canvas = window_->get_canvas_light();
  const bool focused = window_->get_stage_focused();
  const bool cursor_dim = window_->get_cursor_blink_dim();
  const auto snap = mgr_.SnapshotGrid(active_tab_id_, offset, light_canvas);
  if (!snap) return;

  window_->set_scrollback_lines(snap->scrollback_lines);
  window_->set_active_rows(snap->rows);
  window_->set_active_mouse_mode(snap->mouse_mode);

  // Sync transparent CJK IME TextInput position with live cursor coordinates
  const float cw = renderer_.LogicalCellWidth();
  const float ch = renderer_.LogicalCellHeight();
  const float pad = TerminalPixelRenderer::kStagePaddingLogical;
  window_->set_ime_cursor_x(pad + static_cast<float>(std::clamp(snap->cursor_col, 0, std::max(0, snap->cols - 1))) * cw);
  window_->set_ime_cursor_y(pad + static_cast<float>(std::clamp(snap->cursor_row, 0, std::max(0, snap->rows - 1))) * ch);
  window_->set_ime_cursor_h(ch);

  const int view_w = last_viewport_w_ > 0 ? last_viewport_w_ : std::max(320, static_cast<int>(std::ceil(snap->cols * cw + pad * 2.0f)));
  const int view_h = last_viewport_h_ > 0 ? last_viewport_h_ : std::max(200, static_cast<int>(std::ceil(snap->rows * ch + pad * 2.0f)));

  if (!force && active_tab_id_ == last_rendered_tab_id_ &&
      snap->revision == last_rendered_revision_ &&
      snap->scroll_offset == last_rendered_scroll_ &&
      light_canvas == last_rendered_light_ &&
      focused == last_rendered_focused_ &&
      cursor_dim == last_rendered_cursor_dim_ &&
      std::fabs(sf - last_scale_factor_) < 0.01f) {
    return;
  }
  const bool force_full = (active_tab_id_ != last_rendered_tab_id_ ||
                           light_canvas != last_rendered_light_ ||
                           std::fabs(sf - last_scale_factor_) >= 0.01f);
  last_rendered_tab_id_ = active_tab_id_;
  last_rendered_revision_ = snap->revision;
  last_rendered_scroll_ = snap->scroll_offset;
  last_rendered_light_ = light_canvas;
  last_rendered_focused_ = focused;
  last_rendered_cursor_dim_ = cursor_dim;
  last_scale_factor_ = sf;

  TerminalRenderOptions opts;
  opts.light_canvas = light_canvas;
  opts.focused = focused;
  opts.cursor_dim = cursor_dim;
  opts.has_selection = has_selection_;
  opts.sel_start_row = sel_anchor_row_;
  opts.sel_start_col = sel_anchor_col_;
  opts.sel_end_row = sel_end_row_;
  opts.sel_end_col = sel_end_col_;
  opts.has_hover_url = hover_url_active_;
  opts.hover_url_row = hover_url_row_;
  opts.hover_url_start_col = hover_url_start_col_;
  opts.hover_url_end_col = hover_url_end_col_;

  window_->set_terminal_frame(
      renderer_.Render(*snap, view_w, view_h, sf, opts, force_full));
}

void TerminalWindowController::TickPendingHeadlessP2p() {
  if (!pending_headless_.has_value() || !lookup_session_) return;
  const auto now = std::chrono::steady_clock::now();
  const auto pending = *pending_headless_;
  auto session = lookup_session_(pending.device_id);

  auto finish_with_fallback = [&](const std::string& reason) {
    pending_headless_.reset();
    window_->set_headless_connecting_label(S(""));
    if (session && session->terminal_only_.load() && close_headless_p2p_) {
      close_headless_p2p_(session->remote_id_);
    }
    if (auto fb = store_.FindFallbackForDevice(pending.device_id); fb && fb->auto_fallback) {
      OpenSshHostRecord(*fb);
      ShowToast(Fmt("P2P 不可达（{0}），已自动切换至 SSH 通道", {reason}));
    } else {
      ShowToast(Fmt("免 SSH 终端不可用：{0}，可配置 SSH 通道", {reason}));
      EditFallbackForDevice(pending.device_id, pending.device_name);
    }
  };

  if (!session) {
    if (now >= pending.deadline) finish_with_fallback(Tr("连接超时"));
    return;
  }
  if (session->connection_auth_.Get().password_required) {
    pending_headless_->deadline = now + std::chrono::seconds(15);
    return;
  }
  const auto st = session->connection_status_.load();
  if (session->closing_ || st == MiniRtcConnectionFailed ||
      st == MiniRtcConnectionRemoteUnavailable || st == MiniRtcConnectionNoSuchTransmissionId ||
      st == MiniRtcConnectionIncorrectPassword || st == MiniRtcConnectionProxyRelayUnavailable) {
    finish_with_fallback(Tr("远端离线或鉴权未通过"));
    return;
  }
  if (st == MiniRtcConnectionConnected) {
    if (session->remote_terminal_supported_.load()) {
      pending_headless_.reset();
      window_->set_headless_connecting_label(S(""));
      active_p2p_device_id_ = pending.device_id;
      active_tab_id_ = mgr_.OpenP2pTab(pending.device_name, EffectiveP2pShellForController(), "",
                                       last_cols_, last_rows_, true, pending.device_id);
      window_->set_active_drawer(S(""));
      Show(false);
      window_->invoke_focus_terminal();
      mgr_.RequestP2pSessionList(pending.device_id);
      return;
    }
    bool host_info_done = false;
    {
      std::lock_guard lock(session->remote_version_mutex_);
      host_info_done = session->remote_host_info_received_;
    }
    if (host_info_done) {
      finish_with_fallback(Tr("宿主机未启用免 SSH 终端"));
      return;
    }
    if (pending_headless_->host_info_deadline == std::chrono::steady_clock::time_point{}) {
      pending_headless_->host_info_deadline = now + std::chrono::seconds(3);
    } else if (now >= pending_headless_->host_info_deadline) {
      finish_with_fallback(Tr("宿主机版本暂不支持免 SSH 终端"));
      return;
    }
  } else if (now >= pending.deadline) {
    finish_with_fallback(Tr("P2P 建链超时"));
  }
}

void TerminalWindowController::Tick() {
  std::deque<std::function<void()>> tasks;
  {
    std::lock_guard lock(ui_tasks_mutex_);
    tasks.swap(ui_tasks_);
  }
  for (auto& fn : tasks) fn();

  TickPendingHeadlessP2p();

  const auto now = std::chrono::steady_clock::now();
  if (pending_headless_close_at_.has_value() && now >= *pending_headless_close_at_) {
    CompleteHeadlessP2pCloseIfIdle();
  }

  if (has_pending_resize_ && now >= pending_resize_at_) {
    FlushPendingResize();
  }

  if (toast_clear_at_ != std::chrono::steady_clock::time_point{} && now >= toast_clear_at_) {
    toast_clear_at_ = {};
    window_->set_toast_visible(false);
  }

  if (!Visible()) return;
  if (!native_chrome_applied_) ApplyNativeChrome();

  // Live 1Hz byte/connection counter polling while Port Forwards drawer is open
  if (active_tab_id_ > 0 && std::string(window_->get_active_drawer()) == "forwards" &&
      (now - last_forwards_poll_at_) >= std::chrono::seconds(1)) {
    last_forwards_poll_at_ = now;
    SyncForwardsModel();
  }

  if (tabs_dirty_.exchange(false)) {
    SyncTabsModel();
    SyncP2pAvailability();
    SyncP2pSessionsModel();
  }
  if (grid_dirty_.exchange(false)) RenderActiveGrid(false);
}

}  // namespace crossdesk::terminal_ui
