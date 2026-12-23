#ifndef CROSSDESK_DESKTOP_TERMINAL_WINDOW_CONTROLLER_H_
#define CROSSDESK_DESKTOP_TERMINAL_WINDOW_CONTROLLER_H_

#include "crossdesk_ui.h"
#include "config_center.h"
#include "features/terminal/desktop_ssh_store.h"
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
#include <string>
#include <unordered_map>

namespace crossdesk::terminal_ui {

class TerminalWindowController {
 public:
  using SendP2pFrameFn = std::function<void(const std::vector<char>&)>;
  using SendP2pOobSignalFn = std::function<void(uint16_t term_num, int32_t signal_code)>;
  using StartHeadlessP2pFn = std::function<bool(const std::string& device_id)>;
  using LookupSessionFn =
      std::function<std::shared_ptr<gui_detail::RemoteSession>(const std::string& device_id)>;
  using CloseHeadlessP2pFn = std::function<void(const std::string& device_id)>;

  explicit TerminalWindowController(std::filesystem::path config_dir);
  ~TerminalWindowController();

  void SetHeadlessP2pHandlers(StartHeadlessP2pFn start_fn,
                              LookupSessionFn lookup_fn,
                              CloseHeadlessP2pFn close_fn);

  void SetTheme(ThemePreference preference);
  void SetDefaultShell(std::string shell);
  void Show(bool focus_hosts = false);
  bool Visible() const;

  void OpenForDevice(const std::string& device_id, const std::string& device_name,
                     const std::shared_ptr<gui_detail::RemoteSession>& active_session);
  void EditFallbackForDevice(const std::string& device_id, const std::string& device_name);

  void BindP2pSession(const std::shared_ptr<gui_detail::RemoteSession>& session,
                      const std::string& device_name,
                      SendP2pFrameFn send_frame,
                      SendP2pOobSignalFn send_signal);
  void HandleInboundP2pFrame(const char* data, std::size_t len);
  void ClearP2pSessionIfMatches(const gui_detail::RemoteSession* session);

  void Tick();
  void Shutdown();

 private:
  void BindWindowCallbacks();
  void PostUiTask(std::function<void()> fn);
  void SyncTabsModel();
  void SyncHostsModel();
  void SyncSftpModel();
  void SyncSnippetsModel();
  void SyncForwardsModel();
  void SyncP2pSessionsModel();
  void ToggleDrawer();
  void RecalculateViewportGrid(bool immediate);
  void FlushPendingResize();
  void RenderActiveGrid(bool force = false);
  void OpenSshHostRecord(const DesktopSshHost& record);
  void ShowToast(const std::string& msg);
  void ApplyNativeChrome();
  void ScheduleHeadlessP2pCloseIfIdle(bool wait_for_remote_ack);
  void CompleteHeadlessP2pCloseIfIdle();
  std::string EffectiveP2pShellForController() const;
  void TickPendingHeadlessP2p();

  struct PendingHeadlessP2p {
    std::string device_id;
    std::string device_name;
    std::chrono::steady_clock::time_point deadline{};
    std::chrono::steady_clock::time_point host_info_deadline{};
  };

  DesktopSshStore store_;
  ssh_term::TerminalSessionManager mgr_;
  slint::ComponentHandle<ui::TerminalWindow> window_ = ui::TerminalWindow::create();

  StartHeadlessP2pFn start_headless_p2p_;
  LookupSessionFn lookup_session_;
  CloseHeadlessP2pFn close_headless_p2p_;
  std::optional<PendingHeadlessP2p> pending_headless_;

  std::mutex ui_tasks_mutex_;
  std::deque<std::function<void()>> ui_tasks_;

  std::mutex p2p_mutex_;
  std::weak_ptr<gui_detail::RemoteSession> bound_session_;
  std::string bound_device_name_;
  SendP2pFrameFn send_p2p_frame_;
  SendP2pOobSignalFn send_p2p_signal_;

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
  std::unordered_map<int32_t, int32_t> scroll_offsets_;
  std::unordered_map<int32_t, std::string> tab_host_ids_;
  std::string last_drawer_ = "hosts";
  std::string host_filter_;
  std::string sftp_filter_;
  std::string snippet_filter_;
  std::vector<ssh_term::SftpEntry> all_sftp_entries_;
  std::string pending_tofu_fp_;
  int32_t pending_tofu_tab_id_ = 0;
  bool show_pending_ = false;
  bool native_chrome_applied_ = false;
  std::string default_shell_ = "auto";
  std::optional<std::chrono::steady_clock::time_point> pending_headless_close_at_;
  std::chrono::steady_clock::time_point toast_clear_at_{};
};

}  // namespace crossdesk::terminal_ui

#endif  // CROSSDESK_DESKTOP_TERMINAL_WINDOW_CONTROLLER_H_
