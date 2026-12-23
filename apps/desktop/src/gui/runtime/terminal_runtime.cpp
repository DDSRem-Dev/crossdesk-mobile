#include "runtime/terminal_runtime.h"

namespace crossdesk {

TerminalRuntime::TerminalRuntime()
    : host_pty_([this](const std::string& viewer_id, const std::vector<char>& frame) {
        SendToControllerFn fn;
        {
          std::lock_guard lock(send_mutex_);
          fn = send_fn_;
        }
        if (fn) {
          fn(viewer_id, frame);
        }
      }) {}

TerminalRuntime::~TerminalRuntime() { Shutdown(); }

void TerminalRuntime::Initialize(SendToControllerFn send_fn) {
  std::lock_guard lock(send_mutex_);
  send_fn_ = std::move(send_fn);
}

void TerminalRuntime::SetEnabled(bool enabled) { host_pty_.SetEnabled(enabled); }

bool TerminalRuntime::IsEnabled() const { return host_pty_.IsEnabled(); }

void TerminalRuntime::SetDefaultShell(std::string shell) {
  host_pty_.SetDefaultShell(std::move(shell));
}

std::string TerminalRuntime::DefaultShell() const { return host_pty_.DefaultShell(); }

void TerminalRuntime::Shutdown() { host_pty_.ShutdownAll(); }

void TerminalRuntime::HandleInboundFrame(const std::string& viewer_id, const char* data,
                                         std::size_t size, bool view_only) {
  host_pty_.HandleInboundFrame(viewer_id, view_only, data, size);
}

void TerminalRuntime::HandleOobSignal(const std::string& viewer_id, uint16_t term_num,
                                      int32_t signal_code, bool view_only) {
  host_pty_.HandleOutOfBandSignal(viewer_id, view_only, term_num, signal_code);
}

void TerminalRuntime::OnViewerDisconnected(const std::string& viewer_id) {
  host_pty_.OnViewerDisconnected(viewer_id);
}

}  // namespace crossdesk
