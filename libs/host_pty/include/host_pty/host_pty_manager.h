#ifndef CROSSDESK_HOST_PTY_MANAGER_H_
#define CROSSDESK_HOST_PTY_MANAGER_H_

#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

#include <terminal_protocol.h>

namespace crossdesk::host_pty {

struct DetectedHostShell {
  std::string value;  // Stored value: preset id or executable path/command
  std::string label;  // Display label, e.g. "PowerShell 7 (pwsh)" or "zsh (/bin/zsh)"
};

// Cross-platform host-side persistent PTY multiplexer (macOS/Linux POSIX PTY + Windows ConPTY).
// Guarantees:
// 1. Sessions survive controller disconnects/reconnections until process exit or explicit Close.
// 2. 256 KiB sliding raw byte delta ring + server-side VtEngine snapshot for zero-garble hydration.
// 3. 256 KiB credit-based window backpressure per attached viewer.
// 4. 0ms out-of-band signal delivery (SIGINT/SIGTERM/SIGHUP) bypassing output congestion.
class HostPtyManager {
 public:
  static constexpr std::size_t kMaxActiveSessions = 16;
  static constexpr std::size_t kMaxExitedTombstones = 8;
  static constexpr std::size_t kDeltaRingCapacity = 256 * 1024;

  using OutboundFrameFn = std::function<void(const std::string& viewer_id,
                                             const std::vector<char>& encoded_frame)>;

  explicit HostPtyManager(OutboundFrameFn send_frame);
  ~HostPtyManager();

  HostPtyManager(const HostPtyManager&) = delete;
  HostPtyManager& operator=(const HostPtyManager&) = delete;

  void SetEnabled(bool enabled);
  bool IsEnabled() const;

  // Host-side default shell preference ("auto", "system", "pwsh", "powershell",
  // "cmd", "wsl", "git-bash", "zsh", "bash", "fish", or a custom command/path).
  void SetDefaultShell(std::string shell);
  std::string DefaultShell() const;

  // Scans the local operating system for installed, executable shells.
  // Returns only shells actually present on this machine (excludes synthetic
  // "auto" and "custom" UI options).
  static std::vector<DetectedHostShell> DetectAvailableHostShells();

  // Handle an inbound binary frame from |viewer_id| on kTerminalStream.
  // If |view_only| is true, every terminal operation is strictly denied.
  void HandleInboundFrame(const std::string& viewer_id, bool view_only,
                          const char* data, std::size_t size);

  // Handle 0ms out-of-band terminal signal received on kControlStream.
  void HandleOutOfBandSignal(const std::string& viewer_id, bool view_only,
                             uint16_t term_num, int32_t signal_code);

  // Detach a viewer on disconnect without killing persistent PTY sessions.
  void OnViewerDisconnected(const std::string& viewer_id);

  // List current active + exited tombstone sessions.
  std::vector<terminal_wire::SessionSummary> ListSessions() const;

  // Shut down all PTY child processes cleanly on host exit.
  void ShutdownAll();

 private:
  struct PtySession;
  struct PendingFrame {
    std::string viewer_id;
    terminal_wire::Frame frame;
  };
  struct ViewerAttachment {
    std::string viewer_id;
    uint64_t sent_offset = 0;
    uint64_t acked_offset = 0;
    uint32_t window_bytes = static_cast<uint32_t>(kTerminalWindowBytes);
  };

  static bool SpawnHostPty(PtySession& session,
                           const terminal_wire::OpenRequest& req,
                           const std::string& host_default_shell,
                           std::string& error_out);
  void HandleOpenReq(const std::string& viewer_id, const terminal_wire::Frame& frame);
  void HandleAttachReq(const std::string& viewer_id, const terminal_wire::Frame& frame);
  void HandleDataIn(const std::string& viewer_id, const terminal_wire::Frame& frame);
  void HandleWindowAck(const std::string& viewer_id, const terminal_wire::Frame& frame);
  void HandleResize(const std::string& viewer_id, const terminal_wire::Frame& frame);
  void HandleSignal(const std::string& viewer_id, uint16_t term_num, int32_t sig_code);
  void HandleListReq(const std::string& viewer_id);
  void HandleClose(const std::string& viewer_id, uint16_t term_num);

  void EmitFrame(const std::string& viewer_id, const terminal_wire::Frame& frame);
  void EmitFrames(const std::vector<PendingFrame>& frames);
  void EmitError(const std::string& viewer_id, uint16_t term_num, const std::string& msg);
  void ReaderLoop(std::shared_ptr<PtySession> session);
  void FlushViewerOutputLocked(PtySession& session, ViewerAttachment& att,
                               std::vector<PendingFrame>& out_frames);
  std::vector<std::shared_ptr<PtySession>> PruneTombstonesLocked();
  std::shared_ptr<PtySession> FindByNumLocked(uint16_t term_num) const;
  std::shared_ptr<PtySession> FindByIdLocked(const std::string& term_id) const;

  OutboundFrameFn send_frame_;
  mutable std::mutex mutex_;
  bool enabled_ = true;
  std::string default_shell_ = "auto";
  uint16_t next_term_num_ = 1;
  uint64_t next_id_seq_ = 1;
  std::map<uint16_t, std::shared_ptr<PtySession>> sessions_;
};

}  // namespace crossdesk::host_pty

#endif  // CROSSDESK_HOST_PTY_MANAGER_H_
