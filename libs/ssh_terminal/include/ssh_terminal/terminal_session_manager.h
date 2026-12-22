#ifndef CROSSDESK_SSH_TERMINAL_SESSION_MANAGER_H_
#define CROSSDESK_SSH_TERMINAL_SESSION_MANAGER_H_

#include "ssh_terminal/ssh_transport.h"
#include "ssh_terminal/vt_engine.h"

#include <terminal_protocol.h>

#include <atomic>
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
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
};

struct TerminalTabInfo {
  int32_t tab_id = 0;
  TerminalTrackKind track = TerminalTrackKind::Ssh;
  TerminalTabState state = TerminalTabState::Connecting;
  std::string title;
  std::string subtitle;  // e.g. "root@10.0.0.2:22" or "P2P · zsh"
  std::string remote_term_id;
  uint16_t remote_term_num = 0;
  uint64_t stream_offset = 0;
  std::string fingerprint_sha256;
  std::string algorithm;
  std::string last_error;
  std::optional<int32_t> exit_code;
  std::optional<SshHostKeyPrompt> host_key_prompt;
};

struct TerminalManagerCallbacks {
  // Called whenever a tab's VT grid revision increments (debounced by UI on vsync).
  std::function<void(int32_t tab_id)> on_grid_dirty;
  // Called when tab list, status, title, or host-key prompt changes.
  std::function<void(const TerminalTabInfo& tab)> on_tab_updated;
  // Called on OSC 52 remote clipboard copy.
  std::function<void(int32_t tab_id, const std::string& text)> on_osc_clipboard;
  // Called on terminal bell.
  std::function<void(int32_t tab_id)> on_bell;
  // Outbound Track B P2P frame to send over MiniRTC kTerminalStream.
  std::function<void(const std::vector<char>& encoded_frame)> on_send_p2p_frame;
  // Outbound Track B 0ms OOB signal to send over MiniRTC kControlStream.
  std::function<void(uint16_t term_num, int32_t signal_code)> on_send_p2p_oob_signal;
  // Optional 2FA keyboard-interactive prompt callback.
  std::function<std::vector<std::string>(int32_t tab_id,
                                         const std::string& name,
                                         const std::string& instruction,
                                         const std::vector<std::string>& prompts)> on_kbd_interactive;
};

class TerminalSessionManager {
 public:
  TerminalSessionManager();
  ~TerminalSessionManager();

  TerminalSessionManager(const TerminalSessionManager&) = delete;
  TerminalSessionManager& operator=(const TerminalSessionManager&) = delete;

  void SetCallbacks(TerminalManagerCallbacks callbacks);

  // Track A: Open a new direct / ProxyJump SSHv2 tab. Returns tab_id (>0).
  int32_t OpenSshTab(const std::string& title, SshConnectConfig config);

  // Track A: Reconnect an existing SSH tab (e.g. after trusting a TOFU fingerprint or disconnect).
  bool ReconnectSshTab(int32_t tab_id, const std::string& accept_fingerprint_sha256 = {});

  // Track B: Open a new Zero-SSH persistent P2P PTY tab on the connected CrossDesk host.
  int32_t OpenP2pTab(const std::string& title, const std::string& shell,
                     const std::string& cwd, int cols, int rows, bool persistent = true);

  // Track B: Attach / re-hydrate an existing persistent P2P session by remote term_id.
  int32_t AttachP2pTab(const std::string& remote_term_id, uint16_t remote_term_num,
                       const std::string& title, uint64_t known_offset, int cols, int rows);

  // Track B: Request list of persistent remote sessions on the connected CrossDesk host.
  void RequestP2pSessionList();

  // Track B: Terminate and delete a persistent remote P2P session (active or exited tombstone)
  // directly by remote_term_num, also closing any local tab attached to it.
  void TerminateRemoteP2pSession(uint16_t remote_term_num);

  // Track B: Deliver an inbound binary frame received on MiniRTC kTerminalStream.
  void HandleInboundP2pFrame(const char* data, std::size_t size);

  // Returns latest cached remote P2P session summaries from ListResp.
  std::vector<terminal_wire::SessionSummary> RemoteP2pSessions() const;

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

  // Grid rendering & selection
  std::optional<VtGridSnapshot> SnapshotGrid(int32_t tab_id, int scroll_offset = 0) const;
  std::string ExtractText(int32_t tab_id, int scroll_offset,
                          int start_row, int start_col, int end_row, int end_col) const;

  // Track A: Live Local (-L) Port Forwarding on an active SSH tab
  bool AddPortForward(int32_t tab_id, const PortForwardRule& rule, std::string& error_out);
  bool RemovePortForward(int32_t tab_id, const std::string& rule_id);
  std::vector<PortForwardStatus> ListPortForwards(int32_t tab_id) const;

  // Track A: SFTP operations on an active SSH tab
  bool SftpListDir(int32_t tab_id, const std::string& remote_path,
                   std::vector<SftpEntry>& entries_out, std::string& error_out);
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

 private:
  struct TabEntry {
    TerminalTabInfo info;
    std::unique_ptr<VtEngine> vt;
    std::unique_ptr<SshTransport> ssh;
    SshConnectConfig last_ssh_config;
    uint64_t p2p_consumed_since_ack = 0;
  };

  void WireVtCallbacks(int32_t tab_id, TabEntry& entry);
  void StartSshLocked(int32_t tab_id, const std::shared_ptr<TabEntry>& entry,
                      SshConnectConfig config);
  void SendP2pFrame(const terminal_wire::Frame& frame);
  std::shared_ptr<TabEntry> FindTab(int32_t tab_id) const;
  std::shared_ptr<TabEntry> FindP2pTabByNum(uint16_t term_num) const;
  std::shared_ptr<TabEntry> FindPendingP2pTab() const;

  mutable std::mutex mutex_;
  TerminalManagerCallbacks callbacks_;
  int32_t next_tab_id_ = 1;
  std::map<int32_t, std::shared_ptr<TabEntry>> tabs_;
  std::vector<terminal_wire::SessionSummary> remote_p2p_sessions_;
};

}  // namespace crossdesk::ssh_term

#endif  // CROSSDESK_SSH_TERMINAL_SESSION_MANAGER_H_
