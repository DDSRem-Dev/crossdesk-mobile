#ifndef CROSSDESK_DESKTOP_TERMINAL_WINDOW_CONTROLLER_H_
#define CROSSDESK_DESKTOP_TERMINAL_WINDOW_CONTROLLER_H_

#include "crossdesk_ui.h"
#include "config_center.h"
#include "features/terminal/desktop_ssh_store.h"
#include "features/terminal/terminal_pixel_renderer.h"
#include "runtime/remote_session.h"

#include <ssh_terminal/terminal_session_manager.h>

#include <atomic>
#include <chrono>
#include <cstdint>
#include <deque>
#include <filesystem>
#include <functional>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <unordered_map>
#include <vector>

namespace crossdesk::terminal_ui {

class TerminalWindowController {
 public:
  using SendP2pFrameFn = std::function<void(const std::vector<char>&)>;
  using SendP2pOobSignalFn = std::function<void(uint16_t term_num, int32_t signal_code)>;
  using StartHeadlessP2pFn = std::function<bool(const std::string& device_id)>;
  using LookupSessionFn =
      std::function<std::shared_ptr<gui_detail::RemoteSession>(const std::string& device_id)>;
  using CloseHeadlessP2pFn = std::function<void(const std::string& device_id)>;
  using OpenFileDialogFn =
      std::function<void(const std::string& title, std::function<void(std::string)> done)>;
  using SaveFileDialogFn =
      std::function<void(const std::string& title, const std::string& default_name,
                         std::function<void(std::string)> done)>;

  explicit TerminalWindowController(std::filesystem::path config_dir);
  ~TerminalWindowController();

  void SetHeadlessP2pHandlers(StartHeadlessP2pFn start_fn,
                              LookupSessionFn lookup_fn,
                              CloseHeadlessP2pFn close_fn);
  void SetFileDialogHandlers(OpenFileDialogFn open_fn, SaveFileDialogFn save_fn);

  void SetTheme(ThemePreference preference);
  void SetLanguage(int language_index);
  void SetDefaultShell(std::string shell);
  void Show(bool focus_hosts = false);
  bool Visible() const;

  void OpenForDevice(const std::string& device_id, const std::string& device_name,
                     const std::shared_ptr<gui_detail::RemoteSession>& active_session);
  void EditFallbackForDevice(const std::string& device_id, const std::string& device_name);

  // Multi-host P2P bindings keyed by device_id so concurrent P2P hosts never cross-route.
  void BindP2pSession(const std::string& device_id,
                      const std::shared_ptr<gui_detail::RemoteSession>& session,
                      const std::string& device_name,
                      SendP2pFrameFn send_frame,
                      SendP2pOobSignalFn send_signal);
  void HandleInboundP2pFrame(const std::string& device_id, const char* data, std::size_t len);
  void ClearP2pSessionIfMatches(const gui_detail::RemoteSession* session);

  void Tick();
  void Shutdown();

 private:
  struct P2pBinding {
    std::string device_id;
    std::weak_ptr<gui_detail::RemoteSession> session;
    std::string device_name;
    SendP2pFrameFn send_frame;
    SendP2pOobSignalFn send_signal;
  };

  struct PendingHeadlessP2p {
    std::string device_id;
    std::string device_name;
    std::chrono::steady_clock::time_point deadline{};
    std::chrono::steady_clock::time_point host_info_deadline{};
  };

  void BindWindowCallbacks();
  void PostUiTask(std::function<void()> fn);
  void SyncTabsModel();
  void SyncHostsModel();
  void SyncJumpHostOptions(const std::string& exclude_id, const std::string& selected_jump_id);
  void SyncSftpModel();
  void SyncSnippetsModel();
  void SyncForwardsModel();
  void SyncP2pSessionsModel();
  void SyncP2pAvailability();
  void ToggleDrawer();
  void RecalculateViewportGrid(bool immediate);
  void FlushPendingResize();
  void RenderActiveGrid(bool force = false);
  void OpenSshHostRecord(const DesktopSshHost& record);
  void ShowToast(const std::string& msg);
  void ApplyNativeChrome();
  void PersistUiPrefs();
  void ScheduleHeadlessP2pCloseIfIdle(bool wait_for_remote_ack);
  void CompleteHeadlessP2pCloseIfIdle();
  std::string EffectiveP2pShellForController() const;
  std::string ActiveP2pDeviceId() const;
  void TickPendingHeadlessP2p();
  void ClearSelection();
  void CopySelectionOrViewport();
  bool CellFromPixel(float px, float py, int& row_out, int& col_out) const;
  bool DetectUrlAtCell(const ssh_term::VtGridSnapshot& snap, int row, int col,
                       int& start_col_out, int& end_col_out, std::string& url_out) const;
  void ClearHoverUrl();
  void PickOpenFileAsync(const std::string& title, std::function<void(std::string)> done);
  void PickSaveFileAsync(const std::string& title, const std::string& default_name,
                         std::function<void(std::string)> done);
  std::string Tr(const char* key) const;
  std::string Fmt(const char* key, std::initializer_list<std::string_view> args) const;

  DesktopSshStore store_;
  ssh_term::TerminalSessionManager mgr_;
  TerminalPixelRenderer renderer_;
  slint::ComponentHandle<ui::TerminalWindow> window_ = ui::TerminalWindow::create();
  std::shared_ptr<std::atomic<bool>> alive_ = std::make_shared<std::atomic<bool>>(true);
  std::shared_ptr<std::atomic<int>> language_ = std::make_shared<std::atomic<int>>(0);

  StartHeadlessP2pFn start_headless_p2p_;
  LookupSessionFn lookup_session_;
  CloseHeadlessP2pFn close_headless_p2p_;
  OpenFileDialogFn open_file_dialog_;
  SaveFileDialogFn save_file_dialog_;
  std::optional<PendingHeadlessP2p> pending_headless_;

  std::mutex ui_tasks_mutex_;
  std::deque<std::function<void()>> ui_tasks_;

  mutable std::mutex p2p_mutex_;
  std::unordered_map<std::string, P2pBinding> p2p_bindings_;
  std::string active_p2p_device_id_;

  std::atomic<bool> grid_dirty_{false};
  std::atomic<bool> tabs_dirty_{false};

  int32_t active_tab_id_ = 0;
  int32_t font_size_px_ = 14;
  int32_t last_viewport_w_ = 0;
  int32_t last_viewport_h_ = 0;
  int32_t last_cols_ = 100;
  int32_t last_rows_ = 30;
  int32_t pending_resize_cols_ = 100;
  int32_t pending_resize_rows_ = 30;
  bool has_pending_resize_ = false;
  bool initial_resize_applied_ = false;
  std::chrono::steady_clock::time_point pending_resize_at_{};
  uint64_t last_rendered_revision_ = 0;
  int32_t last_rendered_tab_id_ = 0;
  int32_t last_rendered_scroll_ = -1;
  bool last_rendered_light_ = false;
  bool last_rendered_focused_ = false;
  bool last_rendered_cursor_dim_ = false;
  float last_scale_factor_ = 1.0f;

  // Hover URL state (Cmd/Ctrl + hover)
  bool hover_url_active_ = false;
  int hover_url_row_ = -1;
  int hover_url_start_col_ = 0;
  int hover_url_end_col_ = -1;
  std::string hover_url_;

  // Canvas mouse selection & scroll accumulator
  bool selecting_ = false;
  bool has_selection_ = false;
  int sel_anchor_row_ = 0;
  int sel_anchor_col_ = 0;
  int sel_end_row_ = 0;
  int sel_end_col_ = 0;
  int click_streak_ = 0;
  int last_click_row_ = -1;
  int last_click_col_ = -1;
  std::chrono::steady_clock::time_point last_click_at_{};
  float scroll_px_accum_ = 0.0f;

  // Per-tab & drawer UI states
  std::unordered_map<int32_t, int32_t> scroll_offsets_;
  std::unordered_map<int32_t, std::string> tab_host_ids_;
  std::unordered_map<int32_t, bool> status_overlay_dismissed_;
  std::vector<std::string> edit_jump_ids_;  // index 0 = "" (direct), 1..N = saved host ids
  std::string last_drawer_ = "hosts";
  std::string host_filter_;
  std::string sftp_filter_;
  std::string snippet_filter_;
  int32_t sftp_loaded_tab_id_ = 0;
  int32_t sftp_transfer_tab_id_ = 0;
  std::vector<ssh_term::SftpEntry> all_sftp_entries_;
  std::shared_ptr<std::atomic<bool>> sftp_transfer_cancel_;

  // TOFU & 2FA pending state
  std::string pending_tofu_fp_;
  std::string pending_tofu_host_;
  uint16_t pending_tofu_port_ = 22;
  int32_t pending_tofu_jump_idx_ = -1;
  int32_t pending_tofu_tab_id_ = 0;
  int32_t pending_auth_tab_id_ = 0;
  int pending_auth_prompt_count_ = 0;

  bool show_pending_ = false;
  bool native_chrome_applied_ = false;
  std::string default_shell_ = "auto";
  std::optional<std::chrono::steady_clock::time_point> pending_headless_close_at_;
  std::chrono::steady_clock::time_point toast_clear_at_{};
  std::chrono::steady_clock::time_point last_forwards_poll_at_{};
};

}  // namespace crossdesk::terminal_ui

#endif  // CROSSDESK_DESKTOP_TERMINAL_WINDOW_CONTROLLER_H_
