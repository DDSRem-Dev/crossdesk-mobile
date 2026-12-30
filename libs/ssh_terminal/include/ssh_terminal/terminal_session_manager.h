#ifndef CROSSDESK_SSH_TERMINAL_SESSION_MANAGER_H_
#define CROSSDESK_SSH_TERMINAL_SESSION_MANAGER_H_

#include "ssh_terminal/ssh_transport.h"
#include "ssh_terminal/vt_engine.h"

#include <terminal_protocol.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace crossdesk::ssh_term {

enum class TerminalTrackKind : int32_t {
  Ssh = 0,
  P2p = 1,
};

enum class TerminalTabState : int32_t {
  Connecting = 0,
  Connected = 1,
  HostKeyVerify = 2,
  Disconnected = 3,
  Exited = 4,
  AuthChallenge = 5,
};

struct TerminalTabInfo {
  int32_t tab_id = 0;
  TerminalTrackKind track = TerminalTrackKind::Ssh;
  TerminalTabState state = TerminalTabState::Connecting;
  std::string title;          // Stable host/user display label
  std::string dynamic_title;  // Live OSC 0/2 shell title (kept separate from title!)
  std::string cwd;            // Live OSC 7 working directory
  std::string subtitle;       // e.g. "root@10.0.0.2:22" or "P2P · zsh"
  std::string p2p_device_id;  // Optional remote device scope for multi-host P2P
  std::string remote_term_id;
  uint16_t remote_term_num = 0;
  uint64_t stream_offset = 0;
  std::string fingerprint_sha256;
  std::string algorithm;
  std::string last_error;
  std::optional<int32_t> exit_code;
  std::optional<SshHostKeyPrompt> host_key_prompt;
  std::optional<SshAuthChallenge> auth_challenge;
};

struct TerminalManagerCallbacks {
  // Called whenever a tab's VT grid revision increments (debounced by UI on vsync).
  std::function<void(int32_t tab_id)> on_grid_dirty;
  // Called when tab list, status, title, host-key prompt, or 2FA challenge changes.
  std::function<void(const TerminalTabInfo& tab)> on_tab_updated;
  // Called on OSC 52 remote clipboard copy.
  std::function<void(int32_t tab_id, const std::string& text)> on_osc_clipboard;
  // Called on terminal bell.
  std::function<void(int32_t tab_id)> on_bell;
  // Outbound Track B P2P frame (single-host default).
  std::function<void(const std::vector<char>& encoded_frame)> on_send_p2p_frame;
  // Outbound Track B 0ms OOB signal (single-host default).
  std::function<void(uint16_t term_num, int32_t signal_code)> on_send_p2p_oob_signal;
  // Optional multi-host P2P routing callbacks (receive device_id).
  std::function<void(const std::string& device_id, const std::vector<char>& encoded_frame)>
      on_send_p2p_frame_for_device;
  std::function<void(const std::string& device_id, uint16_t term_num, int32_t signal_code)>
      on_send_p2p_oob_signal_for_device;
  // Optional callback fired whenever ListResp updates cached remote P2P sessions.
  std::function<void(const std::string& device_id)> on_p2p_list_updated;
  // Optional synchronous 2FA override (if unset, uses async TerminalTabState::AuthChallenge flow).
  std::function<std::optional<std::vector<std::string>>(int32_t tab_id,
                                                        const SshAuthChallenge& challenge)>
      on_kbd_interactive;
};

class TerminalSessionManager {
 public:
  struct TrackedTransfer {
    int32_t transfer_id = 0;
    std::atomic<uint64_t> transferred{0};
    std::atomic<uint64_t> total{0};
    std::atomic<bool> cancel_flag{false};
    std::atomic<bool> done{false};
  };

  TerminalSessionManager();
  ~TerminalSessionManager();

  TerminalSessionManager(const TerminalSessionManager&) = delete;
  TerminalSessionManager& operator=(const TerminalSessionManager&) = delete;

  void SetCallbacks(TerminalManagerCallbacks callbacks);

  // Track A: Open a new direct / ProxyJump SSHv2 tab. Returns tab_id (>0).
  int32_t OpenSshTab(const std::string& title, SshConnectConfig config);

  // Track A: Reconnect an existing SSH tab (e.g. after trusting a TOFU fingerprint or disconnect).
  bool ReconnectSshTab(int32_t tab_id, const std::string& accept_fingerprint_sha256 = {});

  // Track A: Respond to or cancel an active 2FA / keyboard-interactive AuthChallenge.
  bool SubmitAuthChallenge(int32_t tab_id, std::vector<std::string> answers);
  bool CancelAuthChallenge(int32_t tab_id);

  // Track B: Open a new Zero-SSH persistent P2P PTY tab on the connected CrossDesk host.
  int32_t OpenP2pTab(const std::string& title, const std::string& shell,
                     const std::string& cwd, int cols, int rows, bool persistent = true,
                     const std::string& device_id = {});

  // Track B: Attach / re-hydrate an existing persistent P2P session by remote term_id.
  int32_t AttachP2pTab(const std::string& remote_term_id, uint16_t remote_term_num,
                       const std::string& title, uint64_t known_offset, int cols, int rows,
                       const std::string& device_id = {});

  // Track B: Request list of persistent remote sessions on the connected CrossDesk host.
  void RequestP2pSessionList(const std::string& device_id = {});

  // Track B: Terminate and delete a persistent remote P2P session (active or exited tombstone)
  // directly by remote_term_num, also closing any local tab attached to it.
  void TerminateRemoteP2pSession(uint16_t remote_term_num, const std::string& device_id = {});

  // Track B: Deliver an inbound binary frame received on MiniRTC kTerminalStream.
  void HandleInboundP2pFrame(const char* data, std::size_t size,
                             const std::string& device_id = {});

  // Track B: Mark all active P2P tabs belonging to device_id as Disconnected when the
  // underlying CrossDesk peer transport drops, so clients see disconnect state immediately.
  void MarkP2pDeviceDisconnected(const std::string& device_id, const std::string& reason);

  // Track A: Trigger an immediate keepalive probe on all connected SSH sessions (e.g. app resume).
  void ProbeSshAlive();

  // Returns latest cached remote P2P session summaries from ListResp.
  std::vector<terminal_wire::SessionSummary> RemoteP2pSessions(
      const std::string& device_id = {}) const;

  void CloseTab(int32_t tab_id, bool terminate_remote = true);
  void CloseAll();

  std::vector<TerminalTabInfo> ListTabs() const;
  std::optional<TerminalTabInfo> GetTabInfo(int32_t tab_id) const;

  // Input & VT interaction
  void SendText(int32_t tab_id, std::string_view utf8, uint32_t mods = kModNone);
  void SendRaw(int32_t tab_id, std::string_view bytes);
  void SendSpecialKey(int32_t tab_id, SpecialKey key, uint32_t mods = kModNone);
  void PasteText(int32_t tab_id, std::string_view utf8);
  void SendSignal(int32_t tab_id, int32_t signal_code);
  void ResizeTab(int32_t tab_id, int cols, int rows);
  void ClearTab(int32_t tab_id);
  bool SendMouseEvent(int32_t tab_id, int row, int col, int button, bool pressed,
                      uint32_t mods = kModNone);
  bool SendMouseMove(int32_t tab_id, int row, int col, uint32_t mods = kModNone);
  bool SendFocus(int32_t tab_id, bool focused);

  // Grid rendering & selection
  std::optional<VtGridSnapshot> SnapshotGrid(int32_t tab_id, int scroll_offset = 0,
                                             bool light_theme = false) const;
  std::string ExtractText(int32_t tab_id, int scroll_offset,
                          int start_row, int start_col, int end_row, int end_col) const;

  // Track A: Live Local (-L) Port Forwarding on an active SSH tab
  bool AddPortForward(int32_t tab_id, const PortForwardRule& rule, std::string& error_out);
  bool RemovePortForward(int32_t tab_id, const std::string& rule_id);
  std::vector<PortForwardStatus> ListPortForwards(int32_t tab_id) const;

  // Track A: SFTP operations on an active SSH tab
  bool SftpListDir(int32_t tab_id, const std::string& remote_path,
                   std::vector<SftpEntry>& entries_out, std::string& resolved_path_out,
                   std::string& error_out);
  bool SftpListDir(int32_t tab_id, const std::string& remote_path,
                   std::vector<SftpEntry>& entries_out, std::string& error_out) {
    std::string ignored_resolved;
    return SftpListDir(tab_id, remote_path, entries_out, ignored_resolved, error_out);
  }
  bool SftpDownloadFile(int32_t tab_id, const std::string& remote_path,
                        const std::string& local_path,
                        std::function<void(const SftpTransferProgress&)> progress,
                        std::atomic<bool>* cancel_flag, std::string& error_out);
  bool SftpUploadFile(int32_t tab_id, const std::string& local_path,
                      const std::string& remote_path,
                      std::function<void(const SftpTransferProgress&)> progress,
                      std::atomic<bool>* cancel_flag, std::string& error_out);
  bool SftpMkdir(int32_t tab_id, const std::string& remote_path, std::string& error_out);
  bool SftpRename(int32_t tab_id, const std::string& old_path, const std::string& new_path,
                  std::string& error_out);
  bool SftpRemove(int32_t tab_id, const std::string& remote_path, bool is_dir,
                  std::string& error_out);

  // Tracked SFTP transfer progress & cancellation helpers (for C API / iOS / Android)
  std::shared_ptr<TrackedTransfer> BeginTrackedTransfer();
  std::shared_ptr<TrackedTransfer> FindTrackedTransfer(int32_t transfer_id) const;
  void FinishTrackedTransfer(int32_t transfer_id);
  bool CancelTrackedTransfer(int32_t transfer_id);
  std::optional<SftpTransferProgress> GetTrackedTransferProgress(int32_t transfer_id) const;

 private:
  struct TabEntry {
    TerminalTabInfo info;
    std::unique_ptr<VtEngine> vt;
    std::unique_ptr<SshTransport> ssh;
    SshConnectConfig last_ssh_config;
    uint32_t pending_open_req_id = 0;
    uint64_t p2p_last_acked_offset = 0;
    int attach_sent_cols = 0;
    int attach_sent_rows = 0;

    std::mutex auth_mutex;
    std::condition_variable auth_cv;
    bool auth_answered = false;
    bool auth_cancelled = false;
    std::vector<std::string> auth_answers;

    ~TabEntry();
  };

  void WireVtCallbacks(int32_t tab_id, TabEntry& entry);
  void StartSshLocked(int32_t tab_id, const std::shared_ptr<TabEntry>& entry,
                      SshConnectConfig config);
  void SendP2pFrame(const std::string& device_id, const terminal_wire::Frame& frame);
  std::shared_ptr<TabEntry> FindTab(int32_t tab_id) const;
  std::shared_ptr<TabEntry> FindP2pTabByNum(uint16_t term_num,
                                            const std::string& device_id) const;
  std::shared_ptr<TabEntry> FindPendingP2pTab(uint32_t request_id,
                                              const std::string& device_id) const;

  mutable std::mutex mutex_;
  TerminalManagerCallbacks callbacks_;
  int32_t next_tab_id_ = 1;
  uint32_t next_p2p_req_id_ = 1;
  int32_t next_transfer_id_ = 1;
  std::map<int32_t, std::shared_ptr<TabEntry>> tabs_;
  std::map<std::string, std::vector<terminal_wire::SessionSummary>> remote_p2p_sessions_by_device_;
  std::map<int32_t, std::shared_ptr<TrackedTransfer>> active_transfers_;
};

}  // namespace crossdesk::ssh_term

#endif  // CROSSDESK_SSH_TERMINAL_SESSION_MANAGER_H_
