#ifndef CROSSDESK_SSH_TERMINAL_SSH_TYPES_H_
#define CROSSDESK_SSH_TERMINAL_SSH_TYPES_H_

#include <cstdint>
#include <functional>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace crossdesk::ssh_term {

enum class SshAuthKind : int32_t {
  Password = 0,
  PrivateKey = 1,
  KeyboardInteractive = 2,
};

struct SshJumpHop {
  std::string host;
  uint16_t port = 22;
  std::string username;
  SshAuthKind auth_kind = SshAuthKind::Password;
  std::string password;
  std::string private_key_pem;
  std::string private_key_passphrase;
  std::string expected_fingerprint_sha256;
  std::string accept_fingerprint_sha256;
};

struct PortForwardRule {
  std::string id;
  std::string label;
  std::string local_host = "127.0.0.1";
  uint16_t local_port = 0;
  std::string remote_host = "127.0.0.1";
  uint16_t remote_port = 0;
  bool auto_start = true;
};

struct PortForwardStatus {
  std::string rule_id;
  std::string label;
  std::string local_host;
  uint16_t local_port = 0;
  std::string remote_host;
  uint16_t remote_port = 0;
  bool listening = false;
  uint32_t active_connections = 0;
  uint64_t bytes_tx = 0;
  uint64_t bytes_rx = 0;
  std::string error;
};

struct SshConnectConfig {
  std::string host;
  uint16_t port = 22;
  std::string username;
  SshAuthKind auth_kind = SshAuthKind::Password;
  std::string password;
  std::string private_key_pem;
  std::string private_key_passphrase;
  std::string expected_fingerprint_sha256;
  std::string accept_fingerprint_sha256;
  std::string startup_command;
  int cols = 80;
  int rows = 24;
  int connect_timeout_sec = 15;
  int keepalive_sec = 20;
  std::vector<SshJumpHop> jump_hops;
  std::vector<PortForwardRule> port_forwards;
};

struct SshHostKeyPrompt {
  bool is_changed = false;
  std::string host;
  uint16_t port = 22;
  std::string algorithm;
  std::string fingerprint_sha256;
  std::string expected_fingerprint_sha256;
};

struct SshTestResult {
  bool ok = false;
  int latency_ms = 0;
  std::string algorithm;
  std::string fingerprint_sha256;
  std::string error;
  std::optional<SshHostKeyPrompt> host_key_prompt;
};

struct SftpEntry {
  std::string name;
  std::string path;
  bool is_dir = false;
  uint64_t size = 0;
  uint64_t mtime = 0;
  uint32_t permissions = 0;
};

struct SftpTransferProgress {
  uint64_t transferred = 0;
  uint64_t total = 0;
};

struct ParsedSshTarget {
  std::string username;
  std::string host;
  uint16_t port = 22;
};

// Parses user-entered quick SSH targets:
//   "ssh -p 2222 root@1.2.3.4"
//   "root@example.com:2200"
//   "root@[::1]:2222"
//   "192.168.1.50"
inline std::optional<ParsedSshTarget> ParseSshQuickTarget(std::string_view raw) {
  auto trim = [](std::string_view s) {
    while (!s.empty() && (s.front() == ' ' || s.front() == '\t' || s.front() == '\r' || s.front() == '\n')) s.remove_prefix(1);
    while (!s.empty() && (s.back() == ' ' || s.back() == '\t' || s.back() == '\r' || s.back() == '\n')) s.remove_suffix(1);
    return s;
  };

  std::string_view s = trim(raw);
  if (s.empty()) return std::nullopt;

  ParsedSshTarget out;
  // Support pasted "ssh [-p PORT] [-l USER] user@host"
  if (s.size() >= 4 && (s.substr(0, 4) == "ssh " || s.substr(0, 4) == "SSH ")) {
    s = trim(s.substr(4));
    std::vector<std::string_view> tokens;
    std::size_t i = 0;
    while (i < s.size()) {
      while (i < s.size() && (s[i] == ' ' || s[i] == '\t')) ++i;
      if (i >= s.size()) break;
      std::size_t j = i;
      while (j < s.size() && s[j] != ' ' && s[j] != '\t') ++j;
      tokens.push_back(s.substr(i, j - i));
      i = j;
    }
    std::string_view target_tok;
    for (std::size_t k = 0; k < tokens.size(); ++k) {
      if (tokens[k] == "-p" && k + 1 < tokens.size()) {
        int p = std::atoi(std::string(tokens[++k]).c_str());
        if (p > 0 && p <= 65535) out.port = static_cast<uint16_t>(p);
      } else if (tokens[k] == "-l" && k + 1 < tokens.size()) {
        out.username = std::string(tokens[++k]);
      } else if (!tokens[k].empty() && tokens[k][0] != '-') {
        target_tok = tokens[k];
      }
    }
    s = target_tok;
  }

  if (s.rfind("ssh://", 0) == 0) {
    s.remove_prefix(6);
    const auto slash = s.find('/');
    if (slash != std::string_view::npos) s = s.substr(0, slash);
  }
  if (s.empty()) return std::nullopt;

  const auto at = s.rfind('@');
  if (at != std::string_view::npos) {
    out.username = std::string(s.substr(0, at));
    s = s.substr(at + 1);
  }
  if (s.empty()) return std::nullopt;

  if (s.front() == '[') {
    const auto close = s.find(']');
    if (close == std::string_view::npos) return std::nullopt;
    out.host = std::string(s.substr(1, close - 1));
    if (close + 1 < s.size() && s[close + 1] == ':') {
      int p = std::atoi(std::string(s.substr(close + 2)).c_str());
      if (p <= 0 || p > 65535) return std::nullopt;
      out.port = static_cast<uint16_t>(p);
    }
  } else {
    const auto first_colon = s.find(':');
    const auto last_colon = s.rfind(':');
    if (first_colon != std::string_view::npos && first_colon == last_colon) {
      out.host = std::string(s.substr(0, first_colon));
      int p = std::atoi(std::string(s.substr(first_colon + 1)).c_str());
      if (p <= 0 || p > 65535) return std::nullopt;
      out.port = static_cast<uint16_t>(p);
    } else {
      out.host = std::string(s);
    }
  }

  if (out.host.empty()) return std::nullopt;
  return out;
}

}  // namespace crossdesk::ssh_term

#endif  // CROSSDESK_SSH_TERMINAL_SSH_TYPES_H_
