#ifndef CROSSDESK_DESKTOP_SSH_STORE_H_
#define CROSSDESK_DESKTOP_SSH_STORE_H_

#include <ssh_terminal/ssh_types.h>

#include <cstdint>
#include <filesystem>
#include <optional>
#include <string>
#include <vector>

namespace crossdesk::terminal_ui {

struct DesktopSshHost {
  std::string id;
  std::string name;
  std::string host;
  uint16_t port = 22;
  std::string username = "root";
  ssh_term::SshAuthKind auth_kind = ssh_term::SshAuthKind::Password;
  std::string linked_device_id;  // Non-empty when bound as SSH terminal channel for a CrossDesk device
  bool prefer_ssh = false;
  bool auto_fallback = true;
  std::string pinned_fingerprint_sha256;
  std::string preferred_shell;  // Empty = inherit global default shell
  std::string startup_command;
  std::string jump_host_id;
  bool favorite = false;
  std::vector<ssh_term::PortForwardRule> port_forwards;

  bool IsStandalone() const { return linked_device_id.empty(); }
  std::string DisplayName() const;
  std::string EndpointSummary() const;
};

struct DesktopSnippet {
  std::string id;
  std::string title;
  std::string command;
  std::string category;
  bool auto_enter = true;
  bool builtin = false;
};

// Persists SSH host metadata & snippets under config_dir/ssh_hosts.json.
// All secrets (passwords, private key PEMs, passphrases) are stored exclusively
// in the OS encrypted credential_store (Keychain / Windows CredMan+DPAPI / Linux libsecret).
class DesktopSshStore {
 public:
  explicit DesktopSshStore(std::filesystem::path config_dir);

  void Reload();
  void Save();

  std::vector<DesktopSshHost> StandaloneHosts() const;
  std::optional<DesktopSshHost> FindById(const std::string& id) const;
  std::optional<DesktopSshHost> FindFallbackForDevice(const std::string& device_id) const;

  void UpsertHost(const DesktopSshHost& record,
                  const std::optional<std::string>& password,
                  const std::optional<std::string>& private_key_pem,
                  const std::optional<std::string>& passphrase);
  void DeleteHost(const std::string& id);
  void PinFingerprint(const std::string& id, const std::string& sha256);

  std::string LoadSecret(const std::string& host_id, const std::string& kind) const;
  void SaveSecret(const std::string& host_id, const std::string& kind,
                  const std::string& value) const;

  ssh_term::SshConnectConfig BuildConnectConfig(
      const DesktopSshHost& record,
      const std::optional<std::string>& password_override = std::nullopt,
      const std::optional<std::string>& pem_override = std::nullopt,
      const std::optional<std::string>& passphrase_override = std::nullopt,
      const std::string& accept_fingerprint = {},
      int cols = 100, int rows = 30,
      const std::string& global_default_shell = "auto") const;

  std::vector<DesktopSnippet> AllSnippets() const;
  void AddCustomSnippet(const std::string& title, const std::string& command,
                        bool auto_enter = true);
  void DeleteCustomSnippet(const std::string& id);

 private:
  std::string SecretKey(const std::string& host_id, const std::string& kind) const;
  std::vector<DesktopSshHost> ResolveJumpChain(const DesktopSshHost& record) const;

  std::filesystem::path file_path_;
  std::vector<DesktopSshHost> hosts_;
  std::vector<DesktopSnippet> custom_snippets_;
};

}  // namespace crossdesk::terminal_ui

#endif  // CROSSDESK_DESKTOP_SSH_STORE_H_
