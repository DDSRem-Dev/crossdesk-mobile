#ifndef CROSSDESK_SSH_TERMINAL_SSH_TRANSPORT_H_
#define CROSSDESK_SSH_TERMINAL_SSH_TRANSPORT_H_

#include "ssh_terminal/ssh_types.h"

#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <vector>

namespace crossdesk::ssh_term {

struct SshTransportCallbacks {
  std::function<void(std::string_view)> on_output;
  std::function<void(const std::string& fingerprint_sha256, const std::string& algorithm)> on_connected;
  std::function<void(const SshHostKeyPrompt& prompt)> on_host_key_prompt;
  std::function<void(const std::string& reason)> on_disconnected;
  // Optional 2FA / keyboard-interactive callback: receives (name, instruction, prompts), returns answers.
  std::function<std::vector<std::string>(const std::string& name,
                                         const std::string& instruction,
                                         const std::vector<std::string>& prompts)> on_kbd_interactive;
};

class SshTransport {
 public:
  SshTransport();
  ~SshTransport();

  SshTransport(const SshTransport&) = delete;
  SshTransport& operator=(const SshTransport&) = delete;

  // Starts asynchronous SSHv2 connection (including optional ProxyJump chain, TOFU verification,
  // authentication, PTY allocation, startup command, and auto-started Local -L port forwards).
  void Connect(SshConnectConfig config, SshTransportCallbacks callbacks);

  void Disconnect();
  bool IsConnected() const;

  void SendInput(std::string_view bytes);
  void Resize(int cols, int rows);

  // Live Local (-L) port forwarding management on active SSH session.
  bool AddPortForward(const PortForwardRule& rule, std::string& error_out);
  bool RemovePortForward(const std::string& rule_id);
  std::vector<PortForwardStatus> ListPortForwards() const;

  // Synchronous SFTP operations (run safely against the active session; call from worker thread).
  bool SftpListDir(const std::string& remote_path,
                   std::vector<SftpEntry>& entries_out,
                   std::string& error_out);
  bool SftpDownloadFile(const std::string& remote_path,
                        const std::string& local_path,
                        std::function<void(const SftpTransferProgress&)> progress,
                        std::atomic<bool>* cancel_flag,
                        std::string& error_out);
  bool SftpUploadFile(const std::string& local_path,
                      const std::string& remote_path,
                      std::function<void(const SftpTransferProgress&)> progress,
                      std::atomic<bool>* cancel_flag,
                      std::string& error_out);
  bool SftpMkdir(const std::string& remote_path, std::string& error_out);
  bool SftpRename(const std::string& old_path, const std::string& new_path, std::string& error_out);
  bool SftpRemove(const std::string& remote_path, bool is_dir, std::string& error_out);

  // Standalone connection & TOFU verification probe (does not spawn PTY).
  static SshTestResult TestConnection(
      SshConnectConfig config,
      std::function<std::vector<std::string>(const std::string&, const std::string&,
                                             const std::vector<std::string>&)> on_kbd_interactive = nullptr);

  // Helper: computes OpenSSH-compatible "SHA256:<base64-no-pad>" fingerprint from raw hostkey bytes.
  static std::string ComputeHostKeyFingerprintSha256(const char* raw_key, std::size_t len);

  // Evaluates strict TOFU policy. Returns nullopt if trusted, or prompt describing untrusted/changed key.
  static std::optional<SshHostKeyPrompt> EvaluateTofuPolicy(
      const std::string& host, uint16_t port,
      const std::string& algorithm, const std::string& actual_fp,
      const std::string& expected_fp, const std::string& accept_fp);

 private:
  struct Impl;
  std::unique_ptr<Impl> impl_;
};

}  // namespace crossdesk::ssh_term

#endif  // CROSSDESK_SSH_TERMINAL_SSH_TRANSPORT_H_
