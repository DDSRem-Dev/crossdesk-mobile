#include "features/terminal/terminal_window_controller.h"

#include "application/window_presentation.h"
#include "ui/ui_theme.h"

#if defined(__APPLE__)
#include "platform/window_drag.h"
#elif defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include "platform/windows/gui/stream_titlebar.h"
#include "platform/windows/gui/window_icons.h"
#endif

extern unsigned char fa_solid_900_ttf[];
extern unsigned int fa_solid_900_ttf_len;

#include <SDL3/SDL_clipboard.h>
#include <tinyfiledialogs.h>

#include <algorithm>
#include <cmath>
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
  if (p.empty() || p == "." || p == "/") return "/";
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

// Per-host editor shell index: 0=inherit(""), 1..10=presets, 11=custom.
constexpr const char* kEditorShellPresets[] = {
    "", "auto", "system", "pwsh", "powershell", "cmd", "wsl", "git-bash", "zsh", "bash", "fish",
};
constexpr int kEditorShellCustomIndex = 11;

void ApplyShellSpecToEditor(const slint::ComponentHandle<ui::TerminalWindow>& window,
                            const std::string& spec) {
  const std::string trimmed = ssh_term::TrimShellSpec(spec);
  if (trimmed.empty()) {
    window->set_edit_shell_index(0);
    window->set_edit_shell_custom(S(""));
    return;
  }
  const std::string lower = ssh_term::ToLowerAscii(trimmed);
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

}  // namespace

TerminalWindowController::TerminalWindowController(std::filesystem::path config_dir)
    : store_(std::move(config_dir)) {
  ssh_term::TerminalManagerCallbacks cbs;
  cbs.on_grid_dirty = [this](int32_t) { grid_dirty_.store(true); };
  cbs.on_tab_updated = [this](const ssh_term::TerminalTabInfo&) {
    tabs_dirty_.store(true);
    grid_dirty_.store(true);
  };
  cbs.on_osc_clipboard = [this](int32_t, const std::string& text) {
    PostUiTask([this, text] {
      SDL_SetClipboardText(text.c_str());
      ShowToast("已通过 OSC 52 同步远端剪贴板");
    });
  };
  cbs.on_send_p2p_frame = [this](const std::vector<char>& frame) {
    SendP2pFrameFn fn;
    {
      std::lock_guard lock(p2p_mutex_);
      fn = send_p2p_frame_;
    }
    if (fn) fn(frame);
  };
  cbs.on_send_p2p_oob_signal = [this](uint16_t term_num, int32_t sig) {
    SendP2pOobSignalFn fn;
    {
      std::lock_guard lock(p2p_mutex_);
      fn = send_p2p_signal_;
    }
    if (fn) fn(term_num, sig);
  };
  mgr_.SetCallbacks(std::move(cbs));

  window_->window().window_handle().register_font_from_data(
      fa_solid_900_ttf, fa_solid_900_ttf_len);
  window_->window().set_size(slint::LogicalSize({1080, 700}));
#if defined(__APPLE__)
  window_->set_shortcut_mod(S("⌘"));
#else
  window_->set_shortcut_mod(S("Ctrl+Shift+"));
#endif
  window_->set_active_grid_size(S(std::to_string(last_cols_) + "×" + std::to_string(last_rows_)));
  window_->window().on_close_requested([this] {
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
  for (const auto& t : mgr_.ListTabs()) {
    mgr_.CloseTab(t.tab_id, false);
  }
  show_pending_ = false;
  window_->hide();
}

void TerminalWindowController::SetTheme(ThemePreference preference) {
  ui_theme::Apply(window_, preference);
#if defined(_WIN32)
  ConfigureWindowsWindowIcons(window_->window().win32_hwnd());
  ConfigureWindowsNativeTitlebar(window_);
#endif
}

void TerminalWindowController::SetDefaultShell(std::string shell) {
  const std::string trimmed = ssh_term::TrimShellSpec(shell);
  default_shell_ = trimmed.empty() ? "auto" : trimmed;
}

std::string TerminalWindowController::EffectiveP2pShellForController() const {
  // Always let the remote controlled host apply its own OS-detected default
  // terminal shell setting rather than pushing this desktop's local host path.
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
  const auto remaining = mgr_.ListTabs();
  const bool any_p2p = std::any_of(remaining.begin(), remaining.end(), [](const auto& t) {
    return t.track == ssh_term::TerminalTrackKind::P2p;
  });
  if (any_p2p || !close_headless_p2p_) {
    pending_headless_close_at_.reset();
    return;
  }
  // Keep headless tunnel open briefly so outbound Opcode::Close flushes over SCTP.
  const auto delay = wait_for_remote_ack ? std::chrono::milliseconds(1200)
                                         : std::chrono::milliseconds(250);
  pending_headless_close_at_ = std::chrono::steady_clock::now() + delay;
}

void TerminalWindowController::CompleteHeadlessP2pCloseIfIdle() {
  pending_headless_close_at_.reset();
  if (!close_headless_p2p_) return;
  const auto remaining = mgr_.ListTabs();
  const bool any_p2p = std::any_of(remaining.begin(), remaining.end(), [](const auto& t) {
    return t.track == ssh_term::TerminalTrackKind::P2p;
  });
  if (any_p2p) return;
  // Keep the headless tunnel alive while the user is actively managing the P2P drawer.
  if (Visible() && std::string(window_->get_active_drawer()) == "p2p") return;
  std::string close_id;
  {
    std::lock_guard lock(p2p_mutex_);
    if (auto s = bound_session_.lock(); s && s->terminal_only_.load()) {
      close_id = s->remote_id_;
    }
  }
  if (!close_id.empty()) close_headless_p2p_(close_id);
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
  // When empty, keep the right drawer collapsed so the centered Quick Launchpad stays clean.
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
  std::string next = last_drawer_.empty() ? "hosts" : last_drawer_;
  if ((next == "sftp" || next == "forwards") && !window_->get_active_is_ssh()) {
    next = "hosts";
  } else if (next == "p2p" && !window_->get_p2p_available()) {
    next = "hosts";
  }
  window_->set_active_drawer(S(next));
  if (next == "p2p") mgr_.RequestP2pSessionList();
}

void TerminalWindowController::RecalculateViewportGrid(bool immediate) {
  if (last_viewport_w_ < 80 || last_viewport_h_ < 60) return;
  const double char_w = std::max(6.0, font_size_px_ * 0.61);
  const double line_h = std::max(14.0, static_cast<double>(font_size_px_ + 5));
  const int cols = std::clamp(static_cast<int>((last_viewport_w_ - 24) / char_w), 24, 260);
  const int rows = std::clamp(static_cast<int>((last_viewport_h_ - 24) / line_h), 8, 100);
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
  // Debounce SIGWINCH so smooth 200ms drawer transitions emit a single resize after settling.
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

void TerminalWindowController::SetHeadlessP2pHandlers(StartHeadlessP2pFn start_fn,
                                                      LookupSessionFn lookup_fn,
                                                      CloseHeadlessP2pFn close_fn) {
  start_headless_p2p_ = std::move(start_fn);
  lookup_session_ = std::move(lookup_fn);
  close_headless_p2p_ = std::move(close_fn);
}

void TerminalWindowController::BindP2pSession(
    const std::shared_ptr<gui_detail::RemoteSession>& session,
    const std::string& device_name,
    SendP2pFrameFn send_frame,
    SendP2pOobSignalFn send_signal) {
  {
    std::lock_guard lock(p2p_mutex_);
    bound_session_ = session;
    bound_device_name_ = device_name;
    send_p2p_frame_ = std::move(send_frame);
    send_p2p_signal_ = std::move(send_signal);
  }
  const bool avail = session && !session->closing_ && !session->view_only_ &&
                     session->connection_status_ == MiniRtcConnectionConnected &&
                     session->remote_terminal_supported_.load();
  window_->set_p2p_available(avail);
  window_->set_p2p_device_name(S(device_name));
  if (avail) mgr_.RequestP2pSessionList();
}

void TerminalWindowController::HandleInboundP2pFrame(const char* data, std::size_t len) {
  mgr_.HandleInboundP2pFrame(data, len);
  PostUiTask([this] {
    SyncP2pSessionsModel();
    tabs_dirty_.store(true);
    grid_dirty_.store(true);
  });
}

void TerminalWindowController::ClearP2pSessionIfMatches(const gui_detail::RemoteSession* session) {
  bool cleared = false;
  {
    std::lock_guard lock(p2p_mutex_);
    if (auto cur = bound_session_.lock(); !cur || cur.get() == session) {
      bound_session_.reset();
      send_p2p_frame_ = nullptr;
      send_p2p_signal_ = nullptr;
      cleared = true;
    }
  }
  if (cleared) {
    window_->set_p2p_available(false);
  }
}

void TerminalWindowController::OpenForDevice(
    const std::string& device_id, const std::string& device_name,
    const std::shared_ptr<gui_detail::RemoteSession>& active_session) {
  const auto fb = store_.FindFallbackForDevice(device_id);
  // A2 Policy:
  // 1. If the user explicitly set "Prefer SSH" for this host, open SSH immediately.
  if (fb && fb->prefer_ssh) {
    OpenSshHostRecord(*fb);
    return;
  }

  // 2. If already connected via P2P to this host (non-view-only):
  if (active_session && !active_session->closing_ && !active_session->view_only_ &&
      active_session->connection_status_ == MiniRtcConnectionConnected) {
    if (active_session->remote_terminal_supported_.load()) {
      const std::string title = device_name.empty() ? device_id : device_name;
      active_tab_id_ = mgr_.OpenP2pTab(title, EffectiveP2pShellForController(), "",
                                       last_cols_, last_rows_, true);
      window_->set_active_drawer(S(""));
      Show(false);
      mgr_.RequestP2pSessionList();
      return;
    }
    if (fb && fb->auto_fallback) {
      OpenSshHostRecord(*fb);
      ShowToast("该主机未启用免 SSH 终端，已自动切换至 SSH 通道");
      return;
    }
    EditFallbackForDevice(device_id, device_name);
    return;
  }

  // 3. Default: launch headless (terminal-only) P2P tunnel without popping open a video window.
  if (start_headless_p2p_ && start_headless_p2p_(device_id)) {
    PendingHeadlessP2p p;
    p.device_id = device_id;
    p.device_name = device_name.empty() ? device_id : device_name;
    p.deadline = std::chrono::steady_clock::now() + std::chrono::seconds(12);
    pending_headless_ = std::move(p);
    window_->set_active_drawer(S(""));
    Show(false);
    ShowToast("正在通过 CrossDesk 免 SSH 隧道直连主机终端…");
    return;
  }

  if (fb && fb->auto_fallback) {
    OpenSshHostRecord(*fb);
    ShowToast("P2P 不可达，已自动切换至 SSH 通道");
    return;
  }
  EditFallbackForDevice(device_id, device_name);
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
    window_->set_edit_passphrase(S(store_.LoadSecret(fb->id, "passphrase")));
    ApplyShellSpecToEditor(window_, fb->preferred_shell);
    window_->set_edit_startup_cmd(S(fb->startup_command));
    window_->set_edit_jump_host_id(S(fb->jump_host_id));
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
    window_->set_edit_passphrase(S(""));
    ApplyShellSpecToEditor(window_, "");
    window_->set_edit_startup_cmd(S(""));
    window_->set_edit_jump_host_id(S(""));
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
    window_->set_editor_open(false);
    window_->set_active_drawer(S(""));
    Show(false);
  }
}

void TerminalWindowController::BindWindowCallbacks() {
  window_->on_select_tab([this](int id) {
    active_tab_id_ = id;
    SyncTabsModel();
    SyncForwardsModel();
    RenderActiveGrid(true);
  });

  window_->on_close_tab([this](int id, bool terminate_remote) {
    mgr_.CloseTab(id, terminate_remote);
    scroll_offsets_.erase(id);
    tab_host_ids_.erase(id);
    if (active_tab_id_ == id) active_tab_id_ = 0;
    SyncTabsModel();
    SyncP2pSessionsModel();
    RenderActiveGrid(true);
    ScheduleHeadlessP2pCloseIfIdle(terminate_remote);
  });

  window_->on_new_p2p_tab([this] {
    pending_headless_close_at_.reset();
    std::string title;
    {
      std::lock_guard lock(p2p_mutex_);
      title = bound_device_name_.empty() ? "P2P 终端" : bound_device_name_;
    }
    const int32_t id = mgr_.OpenP2pTab(title, EffectiveP2pShellForController(), "",
                                       last_cols_, last_rows_, true);
    if (id > 0) {
      active_tab_id_ = id;
      window_->set_active_drawer(S(""));
      SyncTabsModel();
      RenderActiveGrid(true);
    }
  });

  window_->on_attach_p2p_session([this](slint::SharedString tid, int tnum, slint::SharedString title) {
    pending_headless_close_at_.reset();
    const int32_t id = mgr_.AttachP2pTab(std::string(tid), static_cast<uint16_t>(tnum),
                                         std::string(title), 0, last_cols_, last_rows_);
    if (id > 0) {
      active_tab_id_ = id;
      window_->set_active_drawer(S(""));
      SyncTabsModel();
      SyncP2pSessionsModel();
      RenderActiveGrid(true);
    }
  });

  window_->on_terminate_p2p_session([this](int tnum) {
    if (tnum <= 0) return;
    mgr_.TerminateRemoteP2pSession(static_cast<uint16_t>(tnum));
    SyncTabsModel();
    SyncP2pSessionsModel();
    RenderActiveGrid(true);
    ShowToast("已终止并删除远端持久化会话 #" + std::to_string(tnum));
    // Keep headless P2P alive while P2P drawer is visible so Opcode::Close
    // flushes and the user can manage other sessions; defer teardown otherwise.
    if (std::string(window_->get_active_drawer()) != "p2p") {
      ScheduleHeadlessP2pCloseIfIdle(true);
    }
  });

  window_->on_terminate_detached_p2p_sessions([this] {
    std::unordered_set<uint16_t> attached;
    for (const auto& t : mgr_.ListTabs()) {
      if (t.track == ssh_term::TerminalTrackKind::P2p && t.remote_term_num > 0) {
        attached.insert(t.remote_term_num);
      }
    }
    int count = 0;
    for (const auto& s : mgr_.RemoteP2pSessions()) {
      if (s.term_num > 0 && attached.find(s.term_num) == attached.end()) {
        mgr_.TerminateRemoteP2pSession(s.term_num);
        ++count;
      }
    }
    SyncTabsModel();
    SyncP2pSessionsModel();
    RenderActiveGrid(true);
    if (count > 0) {
      ShowToast("已清理 " + std::to_string(count) + " 个未打开的后台会话");
    }
  });

  window_->on_refresh_p2p_sessions([this] {
    mgr_.RequestP2pSessionList();
    SyncP2pSessionsModel();
  });

  window_->on_canvas_theme_changed([this] { RenderActiveGrid(true); });

  window_->on_viewport_resized([this](int w, int h) {
    if (w < 80 || h < 60) return;
    last_viewport_w_ = w;
    last_viewport_h_ = h;
    RecalculateViewportGrid(false);
  });

  window_->on_adjust_font_size([this](int delta) {
    font_size_px_ = std::clamp(font_size_px_ + delta, 11, 24);
    window_->set_font_size_px(font_size_px_);
    RecalculateViewportGrid(true);
    RenderActiveGrid(true);
  });

  window_->on_reset_font_size([this] {
    font_size_px_ = 14;
    window_->set_font_size_px(font_size_px_);
    RecalculateViewportGrid(true);
    RenderActiveGrid(true);
    ShowToast("字号已重置为 14pt");
  });

  window_->on_send_ctrl_c([this] {
    if (active_tab_id_ <= 0) return;
    scroll_offsets_[active_tab_id_] = 0;
    window_->set_scroll_offset(0);
    mgr_.SendSignal(active_tab_id_, 2);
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
      ShowToast("无法识别，请输入 user@host:port 或 ssh -p 22 user@host");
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
    ShowToast("已解析连接目标，请补充认证凭据后连接");
  });

  window_->on_scroll_wheel([this](int lines) {
    if (active_tab_id_ <= 0) return;
    const auto snap = mgr_.SnapshotGrid(active_tab_id_, scroll_offsets_[active_tab_id_]);
    if (!snap) return;
    if (snap->alt_screen) {
      const auto key = lines > 0 ? ssh_term::SpecialKey::Up : ssh_term::SpecialKey::Down;
      for (int i = 0; i < std::min(3, std::abs(lines)); ++i) mgr_.SendSpecialKey(active_tab_id_, key);
    } else {
      const int next = std::clamp(scroll_offsets_[active_tab_id_] + lines, 0, snap->scrollback_lines);
      scroll_offsets_[active_tab_id_] = next;
      window_->set_scroll_offset(next);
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
        mgr_.PasteText(active_tab_id_, clip);
      }
      SDL_free(clip);
    }
  });

  window_->on_copy_viewport([this] {
    if (active_tab_id_ <= 0) return;
    const auto txt = mgr_.ExtractText(active_tab_id_, scroll_offsets_[active_tab_id_],
                                      0, 0, last_rows_ - 1, last_cols_ - 1);
    if (!txt.empty()) {
      SDL_SetClipboardText(txt.c_str());
      ShowToast("已复制终端屏幕文本");
    }
  });

  window_->on_clear_terminal([this] {
    if (active_tab_id_ <= 0) return;
    scroll_offsets_[active_tab_id_] = 0;
    window_->set_scroll_offset(0);
    mgr_.ClearTab(active_tab_id_);
    RenderActiveGrid(true);
  });

  window_->on_reconnect_active([this] {
    if (active_tab_id_ <= 0) return;
    mgr_.ReconnectSshTab(active_tab_id_);
    SyncTabsModel();
  });

  // Full keyboard routing (Desktop Shortcuts + VT / xterm / 0ms OOB SIGINT)
  window_->on_key_input([this](slint::SharedString text_s, bool ctrl, bool alt, bool shift, bool meta) {
    const std::string t(text_s);
    if (t.empty()) return;

#if defined(__APPLE__)
    const bool app_mod = meta && !ctrl && !alt;
    const bool zoom_mod = meta && !ctrl && !alt;
    const bool tab_num_mod = meta && !ctrl && !alt;
#else
    const bool app_mod = ctrl && shift && !alt;
    const bool zoom_mod = ctrl && !alt;
    const bool tab_num_mod = (ctrl && shift && !alt) || (alt && !ctrl && !meta);
#endif

    // Global workbench shortcuts (conflict-free with UNIX Ctrl+C/B/W/K/T)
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
    if (zoom_mod && t == "0") {
      window_->invoke_reset_font_size();
      return;
    }
    if (tab_num_mod && t.size() == 1 && t[0] >= '1' && t[0] <= '9') {
      const auto tabs = mgr_.ListTabs();
      const std::size_t idx = static_cast<std::size_t>(t[0] - '1');
      if (idx < tabs.size()) {
        window_->invoke_select_tab(tabs[idx].tab_id);
      }
      return;
    }
    if ((meta && shift && (t == "c" || t == "C")) || (ctrl && shift && (t == "c" || t == "C"))) {
      if (active_tab_id_ > 0) window_->invoke_copy_viewport();
      return;
    }

    if (active_tab_id_ <= 0) return;

    // Platform paste shortcut (Cmd+V on macOS, Ctrl+Shift+V everywhere)
    if ((meta && (t == "v" || t == "V")) || (ctrl && shift && (t == "v" || t == "V"))) {
      if (char* clip = SDL_GetClipboardText()) {
        if (*clip) {
          scroll_offsets_[active_tab_id_] = 0;
          window_->set_scroll_offset(0);
          mgr_.PasteText(active_tab_id_, clip);
        }
        SDL_free(clip);
      }
      return;
    }

    scroll_offsets_[active_tab_id_] = 0;
    window_->set_scroll_offset(0);

    uint32_t mods = 0;
    if (shift) mods |= ssh_term::kModShift;
    if (alt) mods |= ssh_term::kModAlt;
    if (ctrl) mods |= ssh_term::kModCtrl;

    if (ctrl && (t == "c" || t == "C" || t == "\x03")) {
      mgr_.SendSignal(active_tab_id_, 2);  // 0ms OOB SIGINT on P2P, 0x03 on SSH
      return;
    }

    // Slint special key UTF-8 codepoints (Private Use Area U+F700.. / ASCII controls)
    using SK = ssh_term::SpecialKey;
    if (t == "\n" || t == "\r") {
      mgr_.SendSpecialKey(active_tab_id_, shift ? SK::ShiftEnter : SK::Enter, mods);
      return;
    }
    if (t == "\x1b") { mgr_.SendSpecialKey(active_tab_id_, SK::Escape, mods); return; }
    if (t == "\t") { mgr_.SendSpecialKey(active_tab_id_, shift ? SK::ShiftTab : SK::Tab, mods); return; }
    if (t == "\x08" || t == "\x7f") { mgr_.SendSpecialKey(active_tab_id_, SK::Backspace, mods); return; }
    if (t == "\xef\x9c\x80") { mgr_.SendSpecialKey(active_tab_id_, SK::Up, mods); return; }
    if (t == "\xef\x9c\x81") { mgr_.SendSpecialKey(active_tab_id_, SK::Down, mods); return; }
    if (t == "\xef\x9c\x82") { mgr_.SendSpecialKey(active_tab_id_, SK::Left, mods); return; }
    if (t == "\xef\x9c\x83") { mgr_.SendSpecialKey(active_tab_id_, SK::Right, mods); return; }
    if (t == "\xef\x9c\xa8") { mgr_.SendSpecialKey(active_tab_id_, SK::Delete, mods); return; }
    if (t == "\xef\x9c\xa9") { mgr_.SendSpecialKey(active_tab_id_, SK::Home, mods); return; }
    if (t == "\xef\x9c\xab") { mgr_.SendSpecialKey(active_tab_id_, SK::End, mods); return; }
    if (t == "\xef\x9c\xac") { mgr_.SendSpecialKey(active_tab_id_, SK::PageUp, mods); return; }
    if (t == "\xef\x9c\xad") { mgr_.SendSpecialKey(active_tab_id_, SK::PageDown, mods); return; }
    if (t == "\xef\x9c\xa7") { mgr_.SendSpecialKey(active_tab_id_, SK::Insert, mods); return; }
    // F1..F12: U+F704..U+F70F -> UTF-8 \xef\x9c\x84 .. \xef\x9c\x8f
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
    window_->set_edit_passphrase(S(""));
    ApplyShellSpecToEditor(window_, "");
    window_->set_edit_startup_cmd(S(""));
    window_->set_edit_jump_host_id(S(""));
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
    window_->set_edit_passphrase(S(store_.LoadSecret(h->id, "passphrase")));
    ApplyShellSpecToEditor(window_, h->preferred_shell);
    window_->set_edit_startup_cmd(S(h->startup_command));
    window_->set_edit_jump_host_id(S(h->jump_host_id));
    window_->set_edit_pinned_fp(S(h->pinned_fingerprint_sha256));
    window_->set_edit_test_result(S(""));
  });

  window_->on_delete_saved_host([this](slint::SharedString id) {
    store_.DeleteHost(std::string(id));
    SyncHostsModel();
  });

  window_->on_parse_quick_target([this](slint::SharedString raw) {
    const auto parsed = ssh_term::ParseSshQuickTarget(std::string(raw));
    if (!parsed) {
      window_->set_edit_test_ok(false);
      window_->set_edit_test_result(S("无法识别，请使用 user@host:port 或 ssh -p 22 user@host"));
      return;
    }
    if (!parsed->host.empty()) window_->set_edit_host(S(parsed->host));
    if (!parsed->username.empty()) window_->set_edit_username(S(parsed->username));
    if (parsed->port > 0) window_->set_edit_port(S(std::to_string(parsed->port)));
    if (window_->get_edit_name().empty() && !parsed->host.empty()) {
      window_->set_edit_name(S(parsed->host));
    }
    window_->set_edit_quick_parse(S(""));
  });

  window_->on_browse_pem_file([this] {
    if (const char* path = tinyfd_openFileDialog("选择 SSH 私钥文件", "", 0, nullptr, nullptr, 0)) {
      std::ifstream in(path, std::ios::binary);
      if (in.is_open()) {
        std::ostringstream ss;
        ss << in.rdbuf();
        window_->set_edit_pem(S(ss.str()));
      }
    }
  });

  window_->on_reset_editor_fingerprint([this] { window_->set_edit_pinned_fp(S("")); });

  auto collect_draft = [this]() -> DesktopSshHost {
    DesktopSshHost h;
    h.id = std::string(window_->get_edit_host_id());
    h.linked_device_id = std::string(window_->get_edit_linked_device_id());
    h.name = std::string(window_->get_edit_name());
    h.host = std::string(window_->get_edit_host());
    try {
      const int p = std::stoi(std::string(window_->get_edit_port()));
      h.port = (p >= 1 && p <= 65535) ? static_cast<uint16_t>(p) : 22;
    } catch (...) {
      h.port = 22;
    }
    h.username = std::string(window_->get_edit_username());
    const int ak = window_->get_edit_auth_kind();
    h.auth_kind = ak == 1 ? ssh_term::SshAuthKind::PrivateKey
                          : (ak == 2 ? ssh_term::SshAuthKind::KeyboardInteractive
                                     : ssh_term::SshAuthKind::Password);
    h.preferred_shell = ReadShellSpecFromEditor(window_);
    h.startup_command = std::string(window_->get_edit_startup_cmd());
    h.jump_host_id = std::string(window_->get_edit_jump_host_id());
    h.pinned_fingerprint_sha256 = std::string(window_->get_edit_pinned_fp());
    h.prefer_ssh = window_->get_edit_prefer_ssh();
    h.auto_fallback = window_->get_edit_auto_fallback();
    return h;
  };

  window_->on_test_editor_connection([this, collect_draft] {
    const auto draft = collect_draft();
    if (draft.host.empty() || draft.username.empty()) {
      window_->set_edit_test_ok(false);
      window_->set_edit_test_result(S("请先填写主机地址与用户名"));
      return;
    }
    const auto cfg = store_.BuildConnectConfig(
        draft, std::string(window_->get_edit_password()), std::string(window_->get_edit_pem()),
        std::string(window_->get_edit_passphrase()), draft.pinned_fingerprint_sha256, 80, 24,
        default_shell_);
    window_->set_edit_testing(true);
    window_->set_edit_test_result(S("正在测试 SSH 握手与认证…"));
    std::thread([this, cfg] {
      const auto res = ssh_term::SshTransport::TestConnection(cfg);
      PostUiTask([this, res] {
        window_->set_edit_testing(false);
        if (res.ok) {
          window_->set_edit_test_ok(true);
          if (!res.fingerprint_sha256.empty()) {
            window_->set_edit_pinned_fp(S(res.fingerprint_sha256));
          }
          window_->set_edit_test_result(S("✓ 连接与认证成功 · 延迟 " +
                                          std::to_string(res.latency_ms) + " ms (" + res.algorithm +
                                          ")"));
        } else if (res.host_key_prompt.has_value()) {
          window_->set_edit_test_ok(false);
          window_->set_edit_pinned_fp(S(res.host_key_prompt->fingerprint_sha256));
          window_->set_edit_test_result(S("已获取主机指纹 (" + res.host_key_prompt->algorithm +
                                          ")，请核对后再次点击测试或直接保存连接"));
        } else {
          window_->set_edit_test_ok(false);
          window_->set_edit_test_result(S("✕ " + (res.error.empty() ? "连接失败" : res.error)));
        }
      });
    }).detach();
  });

  window_->on_save_editor_host([this, collect_draft](bool connect_now) {
    auto draft = collect_draft();
    if (draft.host.empty() || draft.username.empty()) {
      window_->set_edit_test_ok(false);
      window_->set_edit_test_result(S("请填写主机与用户名"));
      return;
    }
    const std::string pwd(window_->get_edit_password());
    const std::string pem(window_->get_edit_pem());
    const std::string pass(window_->get_edit_passphrase());
    if (draft.id.empty()) {
      draft.id = "ssh-" + std::to_string(
                              std::chrono::steady_clock::now().time_since_epoch().count());
    }
    store_.UpsertHost(draft, draft.auth_kind != ssh_term::SshAuthKind::PrivateKey ? std::optional(pwd) : std::optional(std::string{}),
                      draft.auth_kind == ssh_term::SshAuthKind::PrivateKey ? std::optional(pem) : std::optional(std::string{}),
                      draft.auth_kind == ssh_term::SshAuthKind::PrivateKey ? std::optional(pass) : std::optional(std::string{}));
    SyncHostsModel();
    window_->set_editor_open(false);
    if (connect_now) {
      OpenSshHostRecord(draft);
    } else {
      window_->set_active_drawer(S("hosts"));
      ShowToast("SSH 主机配置已加密保存");
    }
  });

  // TOFU callbacks
  window_->on_tofu_accept([this] {
    if (pending_tofu_tab_id_ > 0 && !pending_tofu_fp_.empty()) {
      if (auto it = tab_host_ids_.find(pending_tofu_tab_id_); it != tab_host_ids_.end()) {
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

  // SFTP callbacks
  auto run_sftp_list = [this](std::string path) {
    if (active_tab_id_ <= 0) return;
    const int32_t tab_id = active_tab_id_;
    window_->set_sftp_loading(true);
    window_->set_sftp_error(S(""));
    std::thread([this, tab_id, path = std::move(path)] {
      std::vector<ssh_term::SftpEntry> entries;
      std::string err;
      const bool ok = mgr_.SftpListDir(tab_id, path, entries, err);
      PostUiTask([this, ok, path, entries = std::move(entries), err = std::move(err)] {
        window_->set_sftp_loading(false);
        if (!ok) {
          window_->set_sftp_error(S(err.empty() ? "SFTP 目录读取失败" : err));
          return;
        }
        window_->set_sftp_path(S(path));
        all_sftp_entries_ = std::move(entries);
        sftp_filter_.clear();
        window_->set_sftp_search(S(""));
        SyncSftpModel();
      });
    }).detach();
  };

  window_->on_sftp_navigate([run_sftp_list](slint::SharedString path) {
    run_sftp_list(std::string(path));
  });

  window_->on_sftp_up([this, run_sftp_list] {
    run_sftp_list(ParentPath(std::string(window_->get_sftp_path())));
  });

  window_->on_sftp_upload([this, run_sftp_list] {
    if (active_tab_id_ <= 0) return;
    const char* local = tinyfd_openFileDialog("选择要通过 SFTP 上传的文件", "", 0, nullptr, nullptr, 0);
    if (!local || !*local) return;
    const std::string local_path(local);
    const std::string dir(window_->get_sftp_path());
    const std::string fname = std::filesystem::path(local_path).filename().string();
    const std::string remote_path = (!dir.empty() && dir.back() == '/') ? (dir + fname) : (dir + "/" + fname);
    const int32_t tab_id = active_tab_id_;
    window_->set_sftp_loading(true);
    std::thread([this, tab_id, local_path, remote_path, dir, run_sftp_list] {
      std::string err;
      const bool ok = mgr_.SftpUploadFile(tab_id, local_path, remote_path, nullptr, nullptr, err);
      PostUiTask([this, ok, err, dir, run_sftp_list] {
        window_->set_sftp_loading(false);
        if (ok) {
          ShowToast("SFTP 上传完成");
          run_sftp_list(dir);
        } else {
          window_->set_sftp_error(S(err.empty() ? "上传失败" : err));
        }
      });
    }).detach();
  });

  window_->on_sftp_download([this](slint::SharedString remote_path, slint::SharedString name) {
    if (active_tab_id_ <= 0) return;
    const char* dest = tinyfd_saveFileDialog("保存 SFTP 下载文件", std::string(name).c_str(), 0, nullptr, nullptr);
    if (!dest || !*dest) return;
    const int32_t tab_id = active_tab_id_;
    const std::string rpath(remote_path);
    const std::string lpath(dest);
    window_->set_sftp_loading(true);
    std::thread([this, tab_id, rpath, lpath] {
      std::string err;
      const bool ok = mgr_.SftpDownloadFile(tab_id, rpath, lpath, nullptr, nullptr, err);
      PostUiTask([this, ok, err] {
        window_->set_sftp_loading(false);
        if (ok) ShowToast("SFTP 下载完成");
        else window_->set_sftp_error(S(err.empty() ? "下载失败" : err));
      });
    }).detach();
  });

  window_->on_sftp_mkdir([this, run_sftp_list](slint::SharedString name) {
    if (active_tab_id_ <= 0 || name.empty()) return;
    const std::string dir(window_->get_sftp_path());
    const std::string target = (!dir.empty() && dir.back() == '/') ? (dir + std::string(name)) : (dir + "/" + std::string(name));
    const int32_t tab_id = active_tab_id_;
    window_->set_sftp_mkdir_name(S(""));
    std::thread([this, tab_id, target, dir, run_sftp_list] {
      std::string err;
      const bool ok = mgr_.SftpMkdir(tab_id, target, err);
      PostUiTask([this, ok, err, dir, run_sftp_list] {
        if (ok) run_sftp_list(dir);
        else window_->set_sftp_error(S(err));
      });
    }).detach();
  });

  window_->on_sftp_remove([this, run_sftp_list](slint::SharedString path, bool is_dir) {
    if (active_tab_id_ <= 0) return;
    const std::string dir(window_->get_sftp_path());
    const int32_t tab_id = active_tab_id_;
    std::thread([this, tab_id, p = std::string(path), is_dir, dir, run_sftp_list] {
      std::string err;
      const bool ok = mgr_.SftpRemove(tab_id, p, is_dir, err);
      PostUiTask([this, ok, err, dir, run_sftp_list] {
        if (ok) run_sftp_list(dir);
        else window_->set_sftp_error(S(err));
      });
    }).detach();
  });

  // Live -L Port Forwarding callbacks
  window_->on_add_port_forward(
      [this](slint::SharedString lp_s, slint::SharedString rh_s, slint::SharedString rp_s) {
        if (active_tab_id_ <= 0) return;
        try {
          ssh_term::PortForwardRule rule;
          rule.id = "pf-" + std::to_string(
                                std::chrono::steady_clock::now().time_since_epoch().count());
          rule.local_host = "127.0.0.1";
          rule.local_port = static_cast<uint16_t>(std::stoi(std::string(lp_s)));
          rule.remote_host = std::string(rh_s);
          rule.remote_port = static_cast<uint16_t>(std::stoi(std::string(rp_s)));
          rule.auto_start = true;
          std::string err;
          if (!mgr_.AddPortForward(active_tab_id_, rule, err)) {
            window_->set_pf_error(S(err.empty() ? "启动端口转发失败" : err));
          } else {
            window_->set_pf_error(S(""));
            ShowToast("已开启本地端口转发 -L");
          }
          SyncForwardsModel();
        } catch (...) {
          window_->set_pf_error(S("请输入有效的端口号 (1–65535)"));
        }
      });

  window_->on_remove_port_forward([this](slint::SharedString rid) {
    if (active_tab_id_ <= 0) return;
    mgr_.RemovePortForward(active_tab_id_, std::string(rid));
    SyncForwardsModel();
  });

  // Snippets callbacks
  window_->on_run_snippet([this](slint::SharedString id) {
    if (active_tab_id_ <= 0) return;
    for (const auto& sn : store_.AllSnippets()) {
      if (sn.id == std::string(id)) {
        const std::string payload = sn.auto_enter ? (sn.command + "\r") : sn.command;
        mgr_.SendRaw(active_tab_id_, payload);
        return;
      }
    }
  });

  window_->on_add_snippet([this](slint::SharedString title, slint::SharedString cmd) {
    store_.AddCustomSnippet(std::string(title), std::string(cmd), true);
    window_->set_new_snippet_title(S(""));
    window_->set_new_snippet_cmd(S(""));
    SyncSnippetsModel();
  });

  window_->on_delete_snippet([this](slint::SharedString id) {
    store_.DeleteCustomSnippet(std::string(id));
    SyncSnippetsModel();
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
    window_->set_active_status_badge(S("就绪 · 输入目标或选择主机"));
    window_->set_tofu_visible(false);
    return;
  }

  window_->set_active_is_ssh(active_info->track == ssh_term::TerminalTrackKind::Ssh);
  window_->set_active_is_p2p(active_info->track == ssh_term::TerminalTrackKind::P2p);
  window_->set_active_state(static_cast<int>(active_info->state));
  {
    const std::string proto = active_info->track == ssh_term::TerminalTrackKind::P2p ? "P2P" : "SSH";
    const std::string name = active_info->title.empty() ? active_info->subtitle : active_info->title;
    std::string st_label = "连接中";
    if (active_info->state == ssh_term::TerminalTabState::Connected) st_label = "已连接";
    else if (active_info->state == ssh_term::TerminalTabState::HostKeyVerify) st_label = "核对指纹";
    else if (active_info->state == ssh_term::TerminalTabState::Disconnected) st_label = "已断开";
    else if (active_info->state == ssh_term::TerminalTabState::Exited) st_label = "已退出";
    window_->set_active_status_badge(S(proto + " · " + name + " · " + st_label));
    window_->set_active_grid_size(S(std::to_string(last_cols_) + "×" + std::to_string(last_rows_)));
  }
  if (active_info->state == ssh_term::TerminalTabState::Connecting) {
    window_->set_active_status_title(S("正在建立终端连接…"));
    window_->set_active_status_detail(S(active_info->subtitle));
  } else if (active_info->state == ssh_term::TerminalTabState::Disconnected) {
    window_->set_active_status_title(
        S(active_info->last_error.empty() ? "终端已断开" : "终端连接失败"));
    window_->set_active_status_detail(
        S(active_info->last_error.empty() ? "请检查网络后点击重连" : active_info->last_error));
  } else if (active_info->state == ssh_term::TerminalTabState::Exited) {
    const std::string code_str = active_info->exit_code.has_value()
        ? ("退出码: " + std::to_string(*active_info->exit_code))
        : "远端 Shell 进程已结束";
    window_->set_active_status_title(S("终端会话已退出"));
    window_->set_active_status_detail(S(code_str));
  }
  if (active_info->state == ssh_term::TerminalTabState::HostKeyVerify &&
      active_info->host_key_prompt.has_value()) {
    const auto& p = *active_info->host_key_prompt;
    pending_tofu_tab_id_ = active_info->tab_id;
    pending_tofu_fp_ = p.fingerprint_sha256;
    window_->set_tofu_changed(p.is_changed);
    window_->set_tofu_host_port(S(p.host + ":" + std::to_string(p.port)));
    window_->set_tofu_algorithm(S(p.algorithm));
    window_->set_tofu_expected_fp(S(p.expected_fingerprint_sha256));
    window_->set_tofu_observed_fp(S(p.fingerprint_sha256));
    window_->set_tofu_visible(true);
  } else {
    window_->set_tofu_visible(false);
  }
  SyncForwardsModel();
}

void TerminalWindowController::SyncHostsModel() {
  auto model = std::make_shared<slint::VectorModel<ui::TermHostItem>>();
  for (const auto& h : store_.StandaloneHosts()) {
    const std::string display = h.DisplayName();
    const std::string ep = h.EndpointSummary();
    if (!host_filter_.empty() &&
        !ContainsInsensitive(display, host_filter_) &&
        !ContainsInsensitive(ep, host_filter_)) {
      continue;
    }
    model->push_back(ui::TermHostItem{
        S(h.id), S(display), S(ep),
        !h.jump_host_id.empty(), !h.pinned_fingerprint_sha256.empty(),
    });
  }
  window_->set_saved_hosts(model);
}

void TerminalWindowController::SyncSftpModel() {
  auto model = std::make_shared<slint::VectorModel<ui::TermSftpItem>>();
  for (const auto& e : all_sftp_entries_) {
    if (!sftp_filter_.empty() && !ContainsInsensitive(e.name, sftp_filter_)) {
      continue;
    }
    model->push_back(ui::TermSftpItem{
        S(e.name), S(e.path), e.is_dir,
        S(e.is_dir ? "目录" : FormatBytes(e.size)),
    });
  }
  window_->set_sftp_entries(model);
}

void TerminalWindowController::SyncSnippetsModel() {
  auto model = std::make_shared<slint::VectorModel<ui::TermSnippetItem>>();
  for (const auto& s : store_.AllSnippets()) {
    if (!snippet_filter_.empty() &&
        !ContainsInsensitive(s.title, snippet_filter_) &&
        !ContainsInsensitive(s.command, snippet_filter_) &&
        !ContainsInsensitive(s.category, snippet_filter_)) {
      continue;
    }
    model->push_back(ui::TermSnippetItem{S(s.id), S(s.title), S(s.command), S(s.category), s.builtin});
  }
  window_->set_snippets(model);
}

void TerminalWindowController::SyncForwardsModel() {
  auto model = std::make_shared<slint::VectorModel<ui::TermForwardItem>>();
  if (active_tab_id_ > 0) {
    for (const auto& pf : mgr_.ListPortForwards(active_tab_id_)) {
      const std::string summary = pf.local_host + ":" + std::to_string(pf.local_port) + " → " +
                                  pf.remote_host + ":" + std::to_string(pf.remote_port);
      const std::string stats = "连接:" + std::to_string(pf.active_connections) + " ↑" +
                                FormatBytes(pf.bytes_tx) + " ↓" + FormatBytes(pf.bytes_rx);
      model->push_back(ui::TermForwardItem{S(pf.rule_id), S(summary), S(stats), pf.listening});
    }
  }
  window_->set_port_forwards(model);
}

void TerminalWindowController::SyncP2pSessionsModel() {
  std::unordered_set<uint16_t> attached_nums;
  for (const auto& t : mgr_.ListTabs()) {
    if (t.track == ssh_term::TerminalTrackKind::P2p && t.remote_term_num > 0) {
      attached_nums.insert(t.remote_term_num);
    }
  }
  auto model = std::make_shared<slint::VectorModel<ui::TermP2pItem>>();
  int detached = 0;
  for (const auto& s : mgr_.RemoteP2pSessions()) {
    const bool is_attached = attached_nums.find(s.term_num) != attached_nums.end();
    if (!is_attached) ++detached;
    const std::string title = s.title.empty() ? ("Terminal #" + std::to_string(s.term_num)) : s.title;
    const std::string state_cn = (s.state == "running") ? "运行中" : "已退出";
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
    window_->set_rows(std::make_shared<slint::VectorModel<ui::TermRow>>());
    last_rendered_tab_id_ = 0;
    return;
  }
  const int32_t offset = scroll_offsets_[active_tab_id_];
  const auto snap = mgr_.SnapshotGrid(active_tab_id_, offset);
  if (!snap) return;
  if (!force && active_tab_id_ == last_rendered_tab_id_ &&
      snap->revision == last_rendered_revision_ && snap->scroll_offset == last_rendered_scroll_) {
    return;
  }
  last_rendered_tab_id_ = active_tab_id_;
  last_rendered_revision_ = snap->revision;
  last_rendered_scroll_ = snap->scroll_offset;

  const bool light_canvas = window_->get_canvas_light();
  const uint32_t default_fg = light_canvas ? 0xFF1C2940u : 0xFFECEDEFu;
  const uint32_t default_bg = light_canvas ? 0xFFFFFFFFu : 0xFF111214u;

  auto rows_model = std::make_shared<slint::VectorModel<ui::TermRow>>();
  for (int r = 0; r < snap->rows; ++r) {
    auto runs_model = std::make_shared<slint::VectorModel<ui::TermRun>>();
    std::string run_text;
    uint32_t run_fg = 0;
    uint32_t run_bg = 0;
    bool run_bold = false;
    bool run_underline = false;
    bool run_cursor = false;
    bool has_run = false;

    auto flush = [&] {
      if (!has_run || run_text.empty()) return;
      runs_model->push_back(ui::TermRun{
          S(run_text), ArgbColor(run_fg), ArgbColor(run_bg),
          run_bold, run_underline, run_cursor,
      });
      run_text.clear();
      has_run = false;
    };

    const int row_base = r * snap->cols;
    for (int c = 0; c < snap->cols; ++c) {
      const auto& cell = snap->cells[static_cast<std::size_t>(row_base + c)];
      if (cell.width == 0) continue;  // CJK wide continuation cell

      const bool reverse = (cell.attrs & ssh_term::kAttrReverse) != 0;
      const bool bold = (cell.attrs & ssh_term::kAttrBold) != 0;
      const bool underline = (cell.attrs & ssh_term::kAttrUnderline) != 0;
      uint32_t fg = (cell.fg_argb == 0 || cell.fg_argb == ssh_term::VtEngine::kDefaultFgArgb)
                        ? default_fg
                        : cell.fg_argb;
      uint32_t bg = cell.bg_argb;  // 0 = transparent
      if (reverse) {
        const uint32_t tmp = fg;
        fg = bg ? bg : default_bg;
        bg = tmp;
      }
      const bool is_cursor = snap->cursor_visible && snap->scroll_offset == 0 &&
                             r == snap->cursor_row && c == snap->cursor_col;

      if (has_run && (fg != run_fg || bg != run_bg || bold != run_bold ||
                      underline != run_underline || is_cursor != run_cursor)) {
        flush();
      }
      if (!has_run) {
        run_fg = fg;
        run_bg = bg;
        run_bold = bold;
        run_underline = underline;
        run_cursor = is_cursor;
        has_run = true;
      }
      run_text += cell.utf8.empty() ? " " : cell.utf8;
      if (is_cursor) flush();
    }
    flush();
    rows_model->push_back(ui::TermRow{runs_model});
  }
  window_->set_rows(rows_model);
}

void TerminalWindowController::TickPendingHeadlessP2p() {
  if (!pending_headless_.has_value() || !lookup_session_) return;
  const auto now = std::chrono::steady_clock::now();
  const auto pending = *pending_headless_;
  auto session = lookup_session_(pending.device_id);

  auto finish_with_fallback = [&](const std::string& reason) {
    pending_headless_.reset();
    if (session && session->terminal_only_.load() && close_headless_p2p_) {
      close_headless_p2p_(session->remote_id_);
    }
    if (auto fb = store_.FindFallbackForDevice(pending.device_id); fb && fb->auto_fallback) {
      OpenSshHostRecord(*fb);
      ShowToast("P2P 不可达（" + reason + "），已自动切换至 SSH 通道");
    } else {
      ShowToast("免 SSH 终端不可用：" + reason + "，可配置 SSH 通道");
      EditFallbackForDevice(pending.device_id, pending.device_name);
    }
  };

  if (!session) {
    if (now >= pending.deadline) finish_with_fallback("连接超时");
    return;
  }
  if (session->connection_auth_.Get().password_required) {
    // Pause timeout while the user is actively entering the host password.
    pending_headless_->deadline = now + std::chrono::seconds(15);
    return;
  }
  const auto st = session->connection_status_.load();
  if (session->closing_ || st == MiniRtcConnectionFailed ||
      st == MiniRtcConnectionRemoteUnavailable || st == MiniRtcConnectionNoSuchTransmissionId ||
      st == MiniRtcConnectionIncorrectPassword || st == MiniRtcConnectionProxyRelayUnavailable) {
    finish_with_fallback("远端离线或鉴权未通过");
    return;
  }
  if (st == MiniRtcConnectionConnected) {
    if (session->remote_terminal_supported_.load()) {
      pending_headless_.reset();
      active_tab_id_ = mgr_.OpenP2pTab(pending.device_name, EffectiveP2pShellForController(), "",
                                       last_cols_, last_rows_, true);
      window_->set_active_drawer(S(""));
      Show(false);
      mgr_.RequestP2pSessionList();
      return;
    }
    bool host_info_done = false;
    {
      std::lock_guard lock(session->remote_version_mutex_);
      host_info_done = session->remote_host_info_received_;
    }
    if (host_info_done) {
      finish_with_fallback("宿主机未启用免 SSH 终端");
      return;
    }
    if (pending_headless_->host_info_deadline == std::chrono::steady_clock::time_point{}) {
      pending_headless_->host_info_deadline = now + std::chrono::seconds(3);
    } else if (now >= pending_headless_->host_info_deadline) {
      finish_with_fallback("宿主机版本暂不支持免 SSH 终端");
      return;
    }
  } else if (now >= pending.deadline) {
    finish_with_fallback("P2P 建链超时");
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

  if (pending_headless_close_at_.has_value() &&
      std::chrono::steady_clock::now() >= *pending_headless_close_at_) {
    CompleteHeadlessP2pCloseIfIdle();
  }

  if (has_pending_resize_ && std::chrono::steady_clock::now() >= pending_resize_at_) {
    FlushPendingResize();
  }

  if (toast_clear_at_ != std::chrono::steady_clock::time_point{} &&
      std::chrono::steady_clock::now() >= toast_clear_at_) {
    toast_clear_at_ = {};
    window_->set_toast_visible(false);
  }

  if (!Visible()) return;
  if (!native_chrome_applied_) ApplyNativeChrome();
  if (tabs_dirty_.exchange(false)) {
    SyncTabsModel();
    SyncP2pSessionsModel();
  }
  if (grid_dirty_.exchange(false)) RenderActiveGrid(false);
}

}  // namespace crossdesk::terminal_ui
