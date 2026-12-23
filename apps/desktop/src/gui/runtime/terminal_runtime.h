#ifndef CROSSDESK_DESKTOP_TERMINAL_RUNTIME_H_
#define CROSSDESK_DESKTOP_TERMINAL_RUNTIME_H_

#include <host_pty/host_pty_manager.h>

#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace crossdesk {

class PeerEventHandler;

// Host-side Zero-SSH persistent P2P PTY runtime owned by GuiRuntime.
// Routes inbound `kTerminalStream` frames and 0ms OOB `ControlType::terminal_signal`
// packets to `HostPtyManager`, and preserves persistent shells across disconnects.
class TerminalRuntime {
 public:
  using SendToControllerFn =
      std::function<void(const std::string& remote_id, const std::vector<char>& frame)>;

  TerminalRuntime();
  ~TerminalRuntime();

  void Initialize(SendToControllerFn send_fn);
  void SetEnabled(bool enabled);
  bool IsEnabled() const;
  void SetDefaultShell(std::string shell);
  std::string DefaultShell() const;
  void Shutdown();

  void HandleInboundFrame(const std::string& viewer_id, const char* data, std::size_t size,
                          bool view_only = false);
  void HandleOobSignal(const std::string& viewer_id, uint16_t term_num, int32_t signal_code,
                       bool view_only = false);
  void OnViewerDisconnected(const std::string& viewer_id);

 private:
  mutable std::mutex send_mutex_;
  SendToControllerFn send_fn_;
  crossdesk::host_pty::HostPtyManager host_pty_;
};

}  // namespace crossdesk

#endif  // CROSSDESK_DESKTOP_TERMINAL_RUNTIME_H_
