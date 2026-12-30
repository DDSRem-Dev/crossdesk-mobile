#include "features/terminal/desktop_ssh_store.h"

#include "common/credential_store.h"

#include <algorithm>
#include <chrono>
#include <fstream>
#include <nlohmann/json.hpp>
#include <set>
#include <unordered_map>

namespace crossdesk::terminal_ui {

namespace {

using nlohmann::json;

std::string MakeId(const char* prefix) {
  const auto now = std::chrono::steady_clock::now().time_since_epoch().count();
  static uint64_t seq = 1;
  return std::string(prefix) + "-" + std::to_string(now) + "-" + std::to_string(seq++);
}

std::string AuthToString(ssh_term::SshAuthKind k) {
  switch (k) {
    case ssh_term::SshAuthKind::PrivateKey: return "private_key";
    case ssh_term::SshAuthKind::KeyboardInteractive: return "keyboard_interactive";
    case ssh_term::SshAuthKind::Agent: return "agent";
    default: return "password";
  }
}

ssh_term::SshAuthKind AuthFromString(const std::string& s) {
  if (s == "private_key") return ssh_term::SshAuthKind::PrivateKey;
  if (s == "keyboard_interactive") return ssh_term::SshAuthKind::KeyboardInteractive;
  if (s == "agent") return ssh_term::SshAuthKind::Agent;
  return ssh_term::SshAuthKind::Password;
}

}  // namespace

std::string DesktopSshHost::DisplayName() const {
  return name.empty() ? EndpointSummary() : name;
}

std::string DesktopSshHost::EndpointSummary() const {
  std::string out = username.empty() ? "" : (username + "@");
  out += host;
  if (port != 22) out += ":" + std::to_string(port);
  return out;
}

DesktopSshStore::DesktopSshStore(std::filesystem::path config_dir)
    : file_path_(std::move(config_dir) / "ssh_hosts.json") {
  Reload();
}

void DesktopSshStore::Reload() {
  hosts_.clear();
  custom_snippets_.clear();
  prefs_ = TerminalUiPrefs{};
  std::ifstream in(file_path_);
  if (!in.is_open()) return;
  try {
    json root = json::parse(in);
    if (root.contains("uiPrefs") && root["uiPrefs"].is_object()) {
      const auto& p = root["uiPrefs"];
      prefs_.font_size_px = std::clamp(p.value("fontSizePx", 14), 11, 24);
      prefs_.window_width = std::clamp(p.value("windowWidth", 1080), 760, 3840);
      prefs_.window_height = std::clamp(p.value("windowHeight", 700), 480, 2160);
    }
    if (root.contains("hosts") && root["hosts"].is_array()) {
      for (const auto& j : root["hosts"]) {
        if (!j.is_object()) continue;
        DesktopSshHost h;
        h.id = j.value("id", MakeId("ssh"));
        h.name = j.value("name", std::string{});
        h.host = j.value("host", std::string{});
        h.port = static_cast<uint16_t>(j.value("port", 22));
        h.username = j.value("username", std::string{"root"});
        h.auth_kind = AuthFromString(j.value("authKind", std::string{"password"}));
        h.private_key_path = j.value("privateKeyPath", std::string{});
        h.linked_device_id = j.value("linkedDeviceId", std::string{});
        h.prefer_ssh = j.value("preferSsh", false);
        h.auto_fallback = j.value("autoFallback", true);
        h.pinned_fingerprint_sha256 = j.value("pinnedFingerprintSha256", std::string{});
        h.preferred_shell = j.value("preferredShell", std::string{});
        h.startup_command = j.value("startupCommand", std::string{});
        h.jump_host_id = j.value("jumpHostId", std::string{});
        h.favorite = j.value("favorite", false);
        if (j.contains("portForwards") && j["portForwards"].is_array()) {
          for (const auto& pf : j["portForwards"]) {
            if (!pf.is_object()) continue;
            ssh_term::PortForwardRule r;
            r.id = pf.value("id", MakeId("pf"));
            r.label = pf.value("label", std::string{});
            r.local_host = pf.value("localHost", std::string{"127.0.0.1"});
            r.local_port = static_cast<uint16_t>(pf.value("localPort", 0));
            r.remote_host = pf.value("remoteHost", std::string{"127.0.0.1"});
            r.remote_port = static_cast<uint16_t>(pf.value("remotePort", 0));
            r.auto_start = pf.value("autoStart", true);
            if (r.local_port > 0 && r.remote_port > 0) h.port_forwards.push_back(std::move(r));
          }
        }
        hosts_.push_back(std::move(h));
      }
    }
    if (root.contains("snippets") && root["snippets"].is_array()) {
      for (const auto& s : root["snippets"]) {
        if (!s.is_object()) continue;
        DesktopSnippet sn;
        sn.id = s.value("id", MakeId("snip"));
        sn.title = s.value("title", std::string{});
        sn.command = s.value("command", std::string{});
        sn.category = s.value("category", std::string{"自定义"});
        sn.auto_enter = s.value("autoEnter", true);
        sn.builtin = false;
        if (!sn.title.empty() && !sn.command.empty()) custom_snippets_.push_back(std::move(sn));
      }
    }
  } catch (...) {
  }
}

void DesktopSshStore::Save() {
  std::error_code ec;
  std::filesystem::create_directories(file_path_.parent_path(), ec);
  json root;
  root["uiPrefs"] = {
      {"fontSizePx", prefs_.font_size_px},
      {"windowWidth", prefs_.window_width},
      {"windowHeight", prefs_.window_height},
  };
  json arr = json::array();
  for (const auto& h : hosts_) {
    json pfs = json::array();
    for (const auto& r : h.port_forwards) {
      pfs.push_back({
          {"id", r.id},
          {"label", r.label},
          {"localHost", r.local_host},
          {"localPort", r.local_port},
          {"remoteHost", r.remote_host},
          {"remotePort", r.remote_port},
          {"autoStart", r.auto_start},
      });
    }
    arr.push_back({
        {"id", h.id},
        {"name", h.name},
        {"host", h.host},
        {"port", h.port},
        {"username", h.username},
        {"authKind", AuthToString(h.auth_kind)},
        {"privateKeyPath", h.private_key_path},
        {"linkedDeviceId", h.linked_device_id},
        {"preferSsh", h.prefer_ssh},
        {"autoFallback", h.auto_fallback},
        {"pinnedFingerprintSha256", h.pinned_fingerprint_sha256},
        {"preferredShell", h.preferred_shell},
        {"startupCommand", h.startup_command},
        {"jumpHostId", h.jump_host_id},
        {"favorite", h.favorite},
        {"portForwards", pfs},
    });
  }
  json sarr = json::array();
  for (const auto& s : custom_snippets_) {
    sarr.push_back({
        {"id", s.id},
        {"title", s.title},
        {"command", s.command},
        {"category", s.category},
        {"autoEnter", s.auto_enter},
    });
  }
  root["hosts"] = std::move(arr);
  root["snippets"] = std::move(sarr);

  std::ofstream out(file_path_, std::ios::trunc);
  if (out.is_open()) out << root.dump(2);
}

void DesktopSshStore::SaveUiPrefs(const TerminalUiPrefs& prefs) {
  prefs_.font_size_px = std::clamp(prefs.font_size_px, 11, 24);
  prefs_.window_width = std::clamp(prefs.window_width, 760, 3840);
  prefs_.window_height = std::clamp(prefs.window_height, 480, 2160);
  Save();
}

std::vector<DesktopSshHost> DesktopSshStore::StandaloneHosts() const {
  std::vector<DesktopSshHost> out;
  for (const auto& h : hosts_) {
    if (h.IsStandalone()) out.push_back(h);
  }
  return out;
}

std::optional<DesktopSshHost> DesktopSshStore::FindById(const std::string& id) const {
  for (const auto& h : hosts_) {
    if (h.id == id) return h;
  }
  return std::nullopt;
}

std::optional<DesktopSshHost> DesktopSshStore::FindByEndpoint(
    const std::string& host, uint16_t port) const {
  const std::string target = ssh_term::ToLowerAscii(host);
  for (const auto& h : hosts_) {
    if (ssh_term::ToLowerAscii(h.host) == target && h.port == port) return h;
  }
  return std::nullopt;
}

std::optional<DesktopSshHost> DesktopSshStore::FindFallbackForDevice(
    const std::string& device_id) const {
  if (device_id.empty()) return std::nullopt;
  for (const auto& h : hosts_) {
    if (h.linked_device_id == device_id) return h;
  }
  return std::nullopt;
}

std::string DesktopSshStore::SecretKey(const std::string& host_id, const std::string& kind) const {
  return "crossdesk-ssh-vault:" + host_id + ":" + kind;
}

std::string DesktopSshStore::LoadSecret(const std::string& host_id, const std::string& kind) const {
  credential_store::Secret sec;
  bool missing = false;
  if (credential_store::Load(credential_store::Purpose::Connection, SecretKey(host_id, kind), sec,
                             &missing)) {
    return sec.text;
  }
  return {};
}

void DesktopSshStore::SaveSecret(const std::string& host_id, const std::string& kind,
                                 const std::string& value) const {
  const auto key = SecretKey(host_id, kind);
  if (value.empty()) {
    credential_store::Remove(credential_store::Purpose::Connection, key);
    return;
  }
  credential_store::Secret sec;
  sec.text = value;
  credential_store::Save(credential_store::Purpose::Connection, key, sec);
}

void DesktopSshStore::UpsertHost(const DesktopSshHost& record,
                                 const std::optional<std::string>& password,
                                 const std::optional<std::string>& private_key_pem,
                                 const std::optional<std::string>& passphrase) {
  DesktopSshHost copy = record;
  if (copy.id.empty()) copy.id = MakeId("ssh");
  auto it = std::find_if(hosts_.begin(), hosts_.end(),
                         [&](const DesktopSshHost& h) { return h.id == copy.id; });
  if (it != hosts_.end()) *it = copy;
  else hosts_.push_back(copy);

  if (password.has_value()) SaveSecret(copy.id, "password", *password);
  if (private_key_pem.has_value()) SaveSecret(copy.id, "pem", *private_key_pem);
  if (passphrase.has_value()) SaveSecret(copy.id, "passphrase", *passphrase);
  Save();
}

void DesktopSshStore::DeleteHost(const std::string& id) {
  hosts_.erase(std::remove_if(hosts_.begin(), hosts_.end(),
                              [&](const DesktopSshHost& h) { return h.id == id; }),
               hosts_.end());
  for (auto& h : hosts_) {
    if (h.jump_host_id == id) h.jump_host_id.clear();
  }
  SaveSecret(id, "password", "");
  SaveSecret(id, "pem", "");
  SaveSecret(id, "passphrase", "");
  Save();
}

void DesktopSshStore::PinFingerprint(const std::string& id, const std::string& sha256) {
  for (auto& h : hosts_) {
    if (h.id == id) {
      h.pinned_fingerprint_sha256 = sha256;
      Save();
      return;
    }
  }
}

int DesktopSshStore::ImportFromOpenSshConfig() {
  const auto parsed = ssh_term::LoadUserOpenSshConfig();
  if (parsed.empty()) return 0;

  std::unordered_map<std::string, std::string> alias_to_id;
  for (const auto& existing : hosts_) {
    if (existing.IsStandalone()) {
      alias_to_id[ssh_term::ToLowerAscii(existing.name)] = existing.id;
    }
  }

  int added = 0;
  std::vector<std::pair<std::string, std::string>> pending_jumps;
  for (const auto& item : parsed) {
    if (item.hostname.empty()) continue;
    const std::string alias_key = ssh_term::ToLowerAscii(item.alias);
    bool dup = alias_to_id.count(alias_key) > 0;
    if (!dup) {
      for (const auto& existing : hosts_) {
        if (existing.IsStandalone() &&
            ssh_term::ToLowerAscii(existing.host) == ssh_term::ToLowerAscii(item.hostname) &&
            existing.port == item.port &&
            ssh_term::ToLowerAscii(existing.username) ==
                ssh_term::ToLowerAscii(item.user.empty() ? "root" : item.user)) {
          dup = true;
          alias_to_id[alias_key] = existing.id;
          break;
        }
      }
    }
    if (dup) continue;

    DesktopSshHost h;
    h.id = MakeId("ssh");
    h.name = item.alias;
    h.host = item.hostname;
    h.port = item.port;
    h.username = item.user.empty() ? "root" : item.user;
    h.auth_kind = ssh_term::SshAuthKind::Agent;
    h.private_key_path = item.identity_file;
    alias_to_id[alias_key] = h.id;
    if (!item.proxy_jump.empty()) {
      pending_jumps.emplace_back(h.id, ssh_term::ToLowerAscii(item.proxy_jump));
    }
    hosts_.push_back(std::move(h));
    ++added;
  }

  // Resolve ProxyJump aliases inside the imported set
  for (const auto& [hid, jump_alias] : pending_jumps) {
    auto jit = alias_to_id.find(jump_alias);
    if (jit == alias_to_id.end() || jit->second == hid) continue;
    for (auto& h : hosts_) {
      if (h.id == hid) {
        h.jump_host_id = jit->second;
        break;
      }
    }
  }
  if (added > 0) Save();
  return added;
}

std::vector<DesktopSshHost> DesktopSshStore::ResolveJumpChain(const DesktopSshHost& record) const {
  std::vector<DesktopSshHost> chain;
  std::set<std::string> visited{record.id};
  std::string cursor = record.jump_host_id;
  while (!cursor.empty() && chain.size() < 5 && !visited.count(cursor)) {
    auto hop = FindById(cursor);
    if (!hop) break;
    visited.insert(hop->id);
    chain.push_back(*hop);
    cursor = hop->jump_host_id;
  }
  std::reverse(chain.begin(), chain.end());
  return chain;
}

bool DesktopSshStore::WouldCreateJumpCycle(const std::string& host_id,
                                           const std::string& candidate_jump_id) const {
  if (host_id.empty() || candidate_jump_id.empty()) return false;
  if (host_id == candidate_jump_id) return true;
  std::set<std::string> visited{host_id};
  std::string cursor = candidate_jump_id;
  for (int depth = 0; depth < 16 && !cursor.empty(); ++depth) {
    if (visited.count(cursor)) return true;
    visited.insert(cursor);
    auto hop = FindById(cursor);
    if (!hop) break;
    cursor = hop->jump_host_id;
  }
  return false;
}

ssh_term::SshConnectConfig DesktopSshStore::BuildConnectConfig(
    const DesktopSshHost& record,
    const std::optional<std::string>& password_override,
    const std::optional<std::string>& pem_override,
    const std::optional<std::string>& passphrase_override,
    const std::string& accept_fingerprint,
    int cols, int rows,
    const std::string& global_default_shell) const {
  ssh_term::SshConnectConfig cfg;
  cfg.host = record.host;
  cfg.port = record.port;
  cfg.username = record.username;
  cfg.auth_kind = record.auth_kind;
  cfg.password = password_override.has_value() ? *password_override : LoadSecret(record.id, "password");
  cfg.private_key_pem = pem_override.has_value() ? *pem_override : LoadSecret(record.id, "pem");
  cfg.private_key_path = record.private_key_path;
  cfg.private_key_passphrase =
      passphrase_override.has_value() ? *passphrase_override : LoadSecret(record.id, "passphrase");
  cfg.expected_fingerprint_sha256 = record.pinned_fingerprint_sha256;
  cfg.accept_fingerprint_sha256 = accept_fingerprint;
  const std::string host_shell = ssh_term::TrimShellSpec(record.preferred_shell);
  const std::string fallback_shell = ssh_term::TrimShellSpec(global_default_shell);
  cfg.preferred_shell = !host_shell.empty() ? host_shell : (fallback_shell.empty() ? "auto" : fallback_shell);
  cfg.startup_command = record.startup_command;
  cfg.cols = cols;
  cfg.rows = rows;
  cfg.port_forwards = record.port_forwards;

  for (const auto& hop : ResolveJumpChain(record)) {
    ssh_term::SshJumpHop jh;
    jh.host = hop.host;
    jh.port = hop.port;
    jh.username = hop.username;
    jh.auth_kind = hop.auth_kind;
    jh.password = LoadSecret(hop.id, "password");
    jh.private_key_pem = LoadSecret(hop.id, "pem");
    jh.private_key_path = hop.private_key_path;
    jh.private_key_passphrase = LoadSecret(hop.id, "passphrase");
    jh.expected_fingerprint_sha256 = hop.pinned_fingerprint_sha256;
    jh.accept_fingerprint_sha256 = hop.pinned_fingerprint_sha256;
    cfg.jump_hops.push_back(std::move(jh));
  }
  return cfg;
}

std::vector<DesktopSnippet> DesktopSshStore::AllSnippets() const {
  std::vector<DesktopSnippet> out = custom_snippets_;
  out.push_back({"b-tmux", "恢复 / 新建 tmux", "tmux attach -t main || tmux new -s main", "会话", true, true});
  out.push_back({"b-claude", "Claude Code", "claude", "AI CLI", true, true});
  out.push_back({"b-codex", "Codex CLI", "codex", "AI CLI", true, true});
  out.push_back({"b-git", "Git 状态", "git status -sb", "开发", true, true});
  out.push_back({"b-docker", "Docker 容器", "docker ps --format 'table {{.Names}}\\t{{.Status}}\\t{{.Ports}}'", "运维", true, true});
  out.push_back({"b-htop", "系统监控 (htop)", "htop || top", "运维", true, true});
  out.push_back({"b-gpu", "GPU 状态", "nvidia-smi", "运维", true, true});
  out.push_back({"b-df", "磁盘占用", "df -h", "运维", true, true});
  out.push_back({"b-ports", "监听端口", "ss -tulpn || lsof -iTCP -sTCP:LISTEN -nP", "网络", true, true});
  return out;
}

void DesktopSshStore::AddCustomSnippet(const std::string& title, const std::string& command,
                                       bool auto_enter) {
  if (title.empty() || command.empty()) return;
  custom_snippets_.insert(custom_snippets_.begin(),
                          {MakeId("snip"), title, command, "自定义", auto_enter, false});
  Save();
}

void DesktopSshStore::UpdateCustomSnippet(const std::string& id, const std::string& title,
                                          const std::string& command, bool auto_enter) {
  if (id.empty() || title.empty() || command.empty()) return;
  for (auto& s : custom_snippets_) {
    if (s.id == id) {
      s.title = title;
      s.command = command;
      s.auto_enter = auto_enter;
      Save();
      return;
    }
  }
}

void DesktopSshStore::DeleteCustomSnippet(const std::string& id) {
  custom_snippets_.erase(
      std::remove_if(custom_snippets_.begin(), custom_snippets_.end(),
                     [&](const DesktopSnippet& s) { return s.id == id; }),
      custom_snippets_.end());
  Save();
}

}  // namespace crossdesk::terminal_ui
