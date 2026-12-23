#ifndef CROSSDESK_SSH_TERMINAL_SSH_TYPES_H_
#define CROSSDESK_SSH_TERMINAL_SSH_TYPES_H_

#include <cctype>
#include <cstdint>
#include <cstdlib>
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
  std::string preferred_shell = "auto";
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

inline std::string TrimShellSpec(std::string_view raw) {
  while (!raw.empty() &&
         (raw.front() == ' ' || raw.front() == '\t' || raw.front() == '\r' || raw.front() == '\n')) {
    raw.remove_prefix(1);
  }
  while (!raw.empty() &&
         (raw.back() == ' ' || raw.back() == '\t' || raw.back() == '\r' || raw.back() == '\n')) {
    raw.remove_suffix(1);
  }
  return std::string(raw);
}

inline std::string ToLowerAscii(std::string_view raw) {
  std::string out;
  out.reserve(raw.size());
  for (unsigned char c : raw) {
    out.push_back(static_cast<char>(std::tolower(c)));
  }
  return out;
}

inline bool IsWindowsSshBanner(std::string_view banner) {
  const std::string lower = ToLowerAscii(banner);
  return lower.find("windows") != std::string::npos || lower.find("win32") != std::string::npos;
}

// Splits a shell command line into argv tokens (respecting single & double quotes).
inline std::vector<std::string> SplitShellCommandArgs(std::string_view raw) {
  std::vector<std::string> args;
  std::string cur;
  bool in_single = false;
  bool in_double = false;
  bool has_token = false;
  for (std::size_t i = 0; i < raw.size(); ++i) {
    const char c = raw[i];
    if (c == '\'' && !in_double) {
      in_single = !in_single;
      has_token = true;
    } else if (c == '"' && !in_single) {
      in_double = !in_double;
      has_token = true;
    } else if ((c == ' ' || c == '\t' || c == '\r' || c == '\n') && !in_single && !in_double) {
      if (has_token) {
        args.push_back(std::move(cur));
        cur.clear();
        has_token = false;
      }
    } else {
      cur.push_back(c);
      has_token = true;
    }
  }
  if (has_token) {
    args.push_back(std::move(cur));
  }
  return args;
}

struct ResolvedSshShellPlan {
  bool use_exec = false;
  std::string exec_command;
};

// Resolves a user's preferred shell preset ("auto", "system", "pwsh", "powershell",
// "cmd", "wsl", "git-bash", "zsh", "bash", "fish", "sh", or custom command/path)
// into a concrete SSH launch plan (native channel_shell vs interactive channel_exec).
inline ResolvedSshShellPlan ResolveSshShellPlan(
    std::string_view preferred_shell, bool remote_is_windows,
    const std::function<bool(std::string_view)>& probe_exists) {
  const std::string pref = TrimShellSpec(preferred_shell);
  const std::string lower = ToLowerAscii(pref);

  auto exists = [&](std::string_view candidate) -> bool {
    return probe_exists ? probe_exists(candidate) : false;
  };
  auto resolve_win_pwsh_or_powershell = [&]() -> ResolvedSshShellPlan {
    if (exists("pwsh.exe")) return {true, "pwsh.exe -NoLogo"};
    if (exists("C:\\Program Files\\PowerShell\\7\\pwsh.exe")) {
      return {true, "\"C:\\Program Files\\PowerShell\\7\\pwsh.exe\" -NoLogo"};
    }
    return {true, "powershell.exe -NoLogo"};
  };
  auto resolve_win_git_bash = [&]() -> ResolvedSshShellPlan {
    if (exists("C:\\Program Files\\Git\\bin\\bash.exe")) {
      return {true, "\"C:\\Program Files\\Git\\bin\\bash.exe\" --login -i"};
    }
    if (exists("C:\\Program Files (x86)\\Git\\bin\\bash.exe")) {
      return {true, "\"C:\\Program Files (x86)\\Git\\bin\\bash.exe\" --login -i"};
    }
    if (exists("bash.exe")) return {true, "bash.exe --login -i"};
    return resolve_win_pwsh_or_powershell();
  };

  if (lower == "system") {
    return {false, {}};
  }
  if (lower.empty() || lower == "auto") {
    if (remote_is_windows) {
      return resolve_win_pwsh_or_powershell();
    }
    return {false, {}};
  }
  if (lower == "pwsh") {
    if (remote_is_windows) {
      return resolve_win_pwsh_or_powershell();
    }
    if (exists("pwsh")) return {true, "pwsh -NoLogo"};
    return {false, {}};
  }
  if (lower == "powershell") {
    if (remote_is_windows) return {true, "powershell.exe -NoLogo"};
    return {false, {}};
  }
  if (lower == "cmd") {
    if (remote_is_windows) return {true, "cmd.exe"};
    return {false, {}};
  }
  if (lower == "wsl") {
    if (remote_is_windows) {
      if (!probe_exists || exists("wsl.exe")) return {true, "wsl.exe"};
      return resolve_win_pwsh_or_powershell();
    }
    return {false, {}};
  }
  if (lower == "git-bash") {
    if (remote_is_windows) {
      return resolve_win_git_bash();
    }
    return {false, {}};
  }
  if (lower == "zsh" || lower == "bash" || lower == "fish" || lower == "sh") {
    if (!remote_is_windows) {
      if (!probe_exists || exists(lower)) {
        return {true, lower == "sh" ? "sh" : (lower + " -l")};
      }
      return {false, {}};
    }
    if (lower == "bash") {
      return resolve_win_git_bash();
    }
    if (exists(lower + ".exe")) {
      return {true, lower + ".exe"};
    }
    return resolve_win_pwsh_or_powershell();
  }

  // Cross-OS safety guard for absolute paths inherited from another OS host setting.
  if (remote_is_windows && !pref.empty() && pref[0] == '/') {
    return resolve_win_pwsh_or_powershell();
  }
  const bool looks_like_windows_path =
      (pref.size() >= 3 && std::isalpha(static_cast<unsigned char>(pref[0])) && pref[1] == ':' &&
       (pref[2] == '\\' || pref[2] == '/')) ||
      lower.find(".exe") != std::string::npos;
  if (!remote_is_windows && looks_like_windows_path) {
    return {false, {}};
  }

  // Custom command / absolute path
  return {true, pref};
}

}  // namespace crossdesk::ssh_term

#endif  // CROSSDESK_SSH_TERMINAL_SSH_TYPES_H_
