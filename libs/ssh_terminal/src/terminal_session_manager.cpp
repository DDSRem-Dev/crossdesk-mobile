#include "ssh_terminal/terminal_session_manager.h"

#include <openssl/crypto.h>

#include <algorithm>
#include <utility>

namespace crossdesk::ssh_term {

namespace {

void ZeroizeStr(std::string& s) {
  if (!s.empty()) {
    OPENSSL_cleanse(s.data(), s.size());
    s.clear();
  }
}

void ZeroizeConnectConfig(SshConnectConfig& cfg) {
  ZeroizeStr(cfg.password);
  ZeroizeStr(cfg.private_key_pem);
  ZeroizeStr(cfg.private_key_passphrase);
  for (auto& hop : cfg.jump_hops) {
    ZeroizeStr(hop.password);
    ZeroizeStr(hop.private_key_pem);
    ZeroizeStr(hop.private_key_passphrase);
  }
}

bool LooksLikeWindowsShellLabel(std::string_view shell) {
  const std::string lower = ToLowerAscii(shell);
  return lower.find("powershell") != std::string::npos ||
         lower.find("pwsh") != std::string::npos ||
         lower.find("cmd.exe") != std::string::npos ||
         lower == "cmd";
}

}  // namespace

TerminalSessionManager::TabEntry::~TabEntry() {
  ZeroizeConnectConfig(last_ssh_config);
  for (auto& a : auth_answers) ZeroizeStr(a);
}

TerminalSessionManager::TerminalSessionManager() = default;

TerminalSessionManager::~TerminalSessionManager() { CloseAll(); }

void TerminalSessionManager::SetCallbacks(TerminalManagerCallbacks callbacks) {
  std::lock_guard<std::mutex> lock(mutex_);
  callbacks_ = std::move(callbacks);
}

void TerminalSessionManager::SendP2pFrame(const std::string& device_id,
                                          const terminal_wire::Frame& frame) {
  std::function<void(const std::string&, const std::vector<char>&)> dev_fn;
  std::function<void(const std::vector<char>&)> legacy_fn;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    dev_fn = callbacks_.on_send_p2p_frame_for_device;
    legacy_fn = callbacks_.on_send_p2p_frame;
  }
  const auto encoded = terminal_wire::EncodeFrame(frame);
  if (encoded.empty()) return;
  if (dev_fn) dev_fn(device_id, encoded);
  else if (legacy_fn) legacy_fn(encoded);
}

void TerminalSessionManager::WireVtCallbacks(int32_t tab_id, TabEntry& entry) {
  entry.vt->SetCallbacks(
      [this, tab_id](std::string_view reply) { SendRaw(tab_id, reply); },
      [this, tab_id](std::string_view clip) {
        std::function<void(int32_t, const std::string&)> cb;
        {
          std::lock_guard<std::mutex> lock(mutex_);
          cb = callbacks_.on_osc_clipboard;
        }
        if (cb) cb(tab_id, std::string(clip));
      },
      [this, tab_id](std::string_view new_title) {
        TerminalTabInfo info;
        std::function<void(const TerminalTabInfo&)> cb;
        {
          std::lock_guard<std::mutex> lock(mutex_);
          auto it = tabs_.find(tab_id);
          if (it == tabs_.end() || new_title.empty()) return;
          // Preserve stable host/user display label in info.title; store live OSC 0/2 in dynamic_title.
          it->second->info.dynamic_title.assign(new_title.data(), new_title.size());
          info = it->second->info;
          cb = callbacks_.on_tab_updated;
        }
        if (cb) cb(info);
      },
      [this, tab_id]() {
        std::function<void(int32_t)> cb;
        {
          std::lock_guard<std::mutex> lock(mutex_);
          cb = callbacks_.on_bell;
        }
        if (cb) cb(tab_id);
      });
  entry.vt->SetCwdCallback([this, tab_id](std::string_view new_cwd) {
    TerminalTabInfo info;
    std::function<void(const TerminalTabInfo&)> cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      auto it = tabs_.find(tab_id);
      if (it == tabs_.end() || new_cwd.empty()) return;
      it->second->info.cwd.assign(new_cwd.data(), new_cwd.size());
      info = it->second->info;
      cb = callbacks_.on_tab_updated;
    }
    if (cb) cb(info);
  });
}

void TerminalSessionManager::StartSshLocked(int32_t tab_id,
                                            const std::shared_ptr<TabEntry>& entry,
                                            SshConnectConfig config) {
  // Wake any pending 2FA challenge and tear down the previous SSH worker BEFORE
  // resetting auth_cancelled / launching Connect(), eliminating the 2FA reconnect deadlock.
  {
    std::lock_guard<std::mutex> alock(entry->auth_mutex);
    entry->auth_cancelled = true;
    for (auto& a : entry->auth_answers) ZeroizeStr(a);
    entry->auth_answers.clear();
  }
  entry->auth_cv.notify_all();
  if (entry->ssh) {
    entry->ssh->Disconnect();
  }

  TerminalTabInfo connecting_snap;
  std::function<void(const TerminalTabInfo&)> updated_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    entry->last_ssh_config = config;
    entry->info.state = TerminalTabState::Connecting;
    entry->info.last_error.clear();
    entry->info.exit_code.reset();
    entry->info.host_key_prompt.reset();
    entry->info.auth_challenge.reset();
    connecting_snap = entry->info;
    updated_cb = callbacks_.on_tab_updated;
  }
  {
    std::lock_guard<std::mutex> alock(entry->auth_mutex);
    entry->auth_answered = false;
    entry->auth_cancelled = false;
    entry->auth_answers.clear();
  }
  if (updated_cb) updated_cb(connecting_snap);

  SshTransportCallbacks cbs;
  cbs.on_remote_os_detected = [this, tab_id](bool remote_is_windows) {
    auto tab = FindTab(tab_id);
    if (tab && tab->vt) {
      tab->vt->SetConPtyMode(remote_is_windows);
    }
  };
  cbs.on_output = [this, tab_id](std::string_view bytes) {
    auto tab = FindTab(tab_id);
    if (!tab) return;
    tab->vt->Feed(bytes);
    std::function<void(int32_t)> dirty_cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      dirty_cb = callbacks_.on_grid_dirty;
    }
    if (dirty_cb) dirty_cb(tab_id);
  };
  cbs.on_connected = [this, tab_id](const std::string& fp, const std::string& algo) {
    TerminalTabInfo snap;
    std::function<void(const TerminalTabInfo&)> cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      auto it = tabs_.find(tab_id);
      if (it == tabs_.end()) return;
      it->second->info.state = TerminalTabState::Connected;
      it->second->info.fingerprint_sha256 = fp;
      it->second->info.algorithm = algo;
      it->second->info.host_key_prompt.reset();
      it->second->info.auth_challenge.reset();
      it->second->info.last_error.clear();
      snap = it->second->info;
      cb = callbacks_.on_tab_updated;
    }
    if (cb) cb(snap);
  };
  cbs.on_host_key_prompt = [this, tab_id](const SshHostKeyPrompt& prompt) {
    TerminalTabInfo snap;
    std::function<void(const TerminalTabInfo&)> cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      auto it = tabs_.find(tab_id);
      if (it == tabs_.end()) return;
      it->second->info.state = TerminalTabState::HostKeyVerify;
      it->second->info.host_key_prompt = prompt;
      it->second->info.auth_challenge.reset();
      it->second->info.last_error =
          TrMsg(prompt.is_changed ? "主机公钥指纹已变更" : "需要核对主机公钥指纹");
      snap = it->second->info;
      cb = callbacks_.on_tab_updated;
    }
    if (cb) cb(snap);
  };
  cbs.on_exited = [this, tab_id](std::optional<int32_t> code, const std::string& reason) {
    TerminalTabInfo snap;
    std::function<void(const TerminalTabInfo&)> cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      auto it = tabs_.find(tab_id);
      if (it == tabs_.end()) return;
      it->second->info.state = TerminalTabState::Exited;
      it->second->info.exit_code = code;
      it->second->info.last_error = reason;
      it->second->info.auth_challenge.reset();
      snap = it->second->info;
      cb = callbacks_.on_tab_updated;
    }
    if (cb) cb(snap);
  };
  cbs.on_disconnected = [this, tab_id](const std::string& reason) {
    TerminalTabInfo snap;
    std::function<void(const TerminalTabInfo&)> cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      auto it = tabs_.find(tab_id);
      if (it == tabs_.end()) return;
      if (it->second->info.state != TerminalTabState::HostKeyVerify) {
        it->second->info.state = TerminalTabState::Disconnected;
        it->second->info.last_error = reason;
        it->second->info.auth_challenge.reset();
      }
      snap = it->second->info;
      cb = callbacks_.on_tab_updated;
    }
    if (cb) cb(snap);
  };

  // Interactive 2FA / keyboard-interactive handler:
  // Remember SshTransport handles single-prompt PAM password fallback BEFORE invoking this,
  // so reaching here means genuine user interaction (2FA OTP / multi-prompt challenge).
  cbs.on_kbd_interactive =
      [this, tab_id, weak_entry = std::weak_ptr<TabEntry>(entry)](
          const SshAuthChallenge& challenge) -> std::optional<std::vector<std::string>> {
    std::function<std::optional<std::vector<std::string>>(int32_t, const SshAuthChallenge&)> sync_cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      sync_cb = callbacks_.on_kbd_interactive;
    }
    if (sync_cb) return sync_cb(tab_id, challenge);

    auto tab = weak_entry.lock();
    if (!tab) return std::nullopt;

    TerminalTabInfo snap;
    std::function<void(const TerminalTabInfo&)> updated_cb;
    {
      std::lock_guard<std::mutex> alock(tab->auth_mutex);
      tab->auth_answered = false;
      tab->auth_cancelled = false;
      tab->auth_answers.clear();
    }
    {
      std::lock_guard<std::mutex> lock(mutex_);
      auto it = tabs_.find(tab_id);
      if (it == tabs_.end()) return std::nullopt;
      it->second->info.state = TerminalTabState::AuthChallenge;
      it->second->info.auth_challenge = challenge;
      snap = it->second->info;
      updated_cb = callbacks_.on_tab_updated;
    }
    if (updated_cb) updated_cb(snap);

    std::unique_lock<std::mutex> alock(tab->auth_mutex);
    const bool ready = tab->auth_cv.wait_for(
        alock, std::chrono::seconds(120),
        [&] { return tab->auth_answered || tab->auth_cancelled; });
    if (!ready || tab->auth_cancelled) {
      for (auto& a : tab->auth_answers) ZeroizeStr(a);
      tab->auth_answers.clear();
      return std::nullopt;
    }
    std::vector<std::string> answers = std::move(tab->auth_answers);
    tab->auth_answers.clear();
    alock.unlock();

    // Return to Connecting state while libssh2 verifies the submitted 2FA response
    {
      std::lock_guard<std::mutex> lock(mutex_);
      auto it = tabs_.find(tab_id);
      if (it != tabs_.end() && it->second->info.state == TerminalTabState::AuthChallenge) {
        it->second->info.state = TerminalTabState::Connecting;
        it->second->info.auth_challenge.reset();
        snap = it->second->info;
        updated_cb = callbacks_.on_tab_updated;
      } else {
        updated_cb = nullptr;
      }
    }
    if (updated_cb) updated_cb(snap);
    return answers;
  };

  entry->ssh->Connect(std::move(config), std::move(cbs));
}

bool TerminalSessionManager::SubmitAuthChallenge(int32_t tab_id,
                                                 std::vector<std::string> answers) {
  auto tab = FindTab(tab_id);
  if (!tab) return false;
  {
    std::lock_guard<std::mutex> alock(tab->auth_mutex);
    tab->auth_answers = std::move(answers);
    tab->auth_answered = true;
    tab->auth_cancelled = false;
  }
  tab->auth_cv.notify_all();
  return true;
}

bool TerminalSessionManager::CancelAuthChallenge(int32_t tab_id) {
  auto tab = FindTab(tab_id);
  if (!tab) return false;
  {
    std::lock_guard<std::mutex> alock(tab->auth_mutex);
    for (auto& a : tab->auth_answers) ZeroizeStr(a);
    tab->auth_answers.clear();
    tab->auth_cancelled = true;
  }
  tab->auth_cv.notify_all();
  return true;
}

int32_t TerminalSessionManager::OpenSshTab(const std::string& title, SshConnectConfig config) {
  auto entry = std::make_shared<TabEntry>();
  const int cols = std::clamp(config.cols, 4, 1000);
  const int rows = std::clamp(config.rows, 2, 500);
  entry->vt = std::make_unique<VtEngine>(cols, rows);
  entry->ssh = std::make_unique<SshTransport>();

  int32_t tab_id = 0;
  TerminalTabInfo snap;
  std::function<void(const TerminalTabInfo&)> updated_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    tab_id = next_tab_id_++;
    entry->info.tab_id = tab_id;
    entry->info.track = TerminalTrackKind::Ssh;
    entry->info.state = TerminalTabState::Connecting;
    entry->info.title = title.empty() ? config.host : title;
    entry->info.subtitle = (config.username.empty() ? "" : (config.username + "@")) +
                           config.host + ":" + std::to_string(config.port);
    if (!config.jump_hops.empty()) {
      entry->info.subtitle += " via " + config.jump_hops.front().host;
    }
    WireVtCallbacks(tab_id, *entry);
    tabs_[tab_id] = entry;
    snap = entry->info;
    updated_cb = callbacks_.on_tab_updated;
  }

  if (updated_cb) updated_cb(snap);
  StartSshLocked(tab_id, entry, std::move(config));
  return tab_id;
}

bool TerminalSessionManager::ReconnectSshTab(int32_t tab_id,
                                             const std::string& accept_fingerprint_sha256) {
  std::shared_ptr<TabEntry> entry;
  SshConnectConfig cfg;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    auto it = tabs_.find(tab_id);
    if (it == tabs_.end() || it->second->info.track != TerminalTrackKind::Ssh) return false;
    entry = it->second;
    cfg = entry->last_ssh_config;
    if (!accept_fingerprint_sha256.empty()) {
      if (entry->info.host_key_prompt) {
        const auto& p = *entry->info.host_key_prompt;
        if (p.jump_hop_index >= 0 &&
            static_cast<std::size_t>(p.jump_hop_index) < cfg.jump_hops.size()) {
          auto& hop = cfg.jump_hops[static_cast<std::size_t>(p.jump_hop_index)];
          hop.accept_fingerprint_sha256 = accept_fingerprint_sha256;
          hop.expected_fingerprint_sha256 = accept_fingerprint_sha256;
        } else {
          // jump_hop_index < 0 always targets the destination host itself (never mutate a
          // jump hop that happens to share host/port via port-forwarding or NAT).
          cfg.accept_fingerprint_sha256 = accept_fingerprint_sha256;
          cfg.expected_fingerprint_sha256 = accept_fingerprint_sha256;
        }
      } else {
        cfg.accept_fingerprint_sha256 = accept_fingerprint_sha256;
        cfg.expected_fingerprint_sha256 = accept_fingerprint_sha256;
      }
    }
  }
  // Read VT geometry outside mutex_ to prevent AB-BA lock inversion with VtEngine::mutex_.
  cfg.cols = entry->vt->Cols();
  cfg.rows = entry->vt->Rows();

  StartSshLocked(tab_id, entry, std::move(cfg));
  return true;
}

int32_t TerminalSessionManager::OpenP2pTab(const std::string& title, const std::string& shell,
                                           const std::string& cwd, int cols, int rows,
                                           bool persistent, const std::string& device_id) {
  auto entry = std::make_shared<TabEntry>();
  cols = std::clamp(cols, 4, 1000);
  rows = std::clamp(rows, 2, 500);
  entry->vt = std::make_unique<VtEngine>(cols, rows);

  int32_t tab_id = 0;
  uint32_t req_id = 0;
  TerminalTabInfo snap;
  std::function<void(const TerminalTabInfo&)> updated_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    tab_id = next_tab_id_++;
    req_id = next_p2p_req_id_++;
    entry->pending_open_req_id = req_id;
    entry->info.tab_id = tab_id;
    entry->info.track = TerminalTrackKind::P2p;
    entry->info.state = TerminalTabState::Connecting;
    entry->info.title = title.empty() ? "P2P Terminal" : title;
    entry->info.subtitle = "Zero-SSH · P2P";
    entry->info.p2p_device_id = device_id;
    WireVtCallbacks(tab_id, *entry);
    tabs_[tab_id] = entry;
    snap = entry->info;
    updated_cb = callbacks_.on_tab_updated;
  }

  if (updated_cb) updated_cb(snap);

  terminal_wire::OpenRequest req;
  req.request_id = req_id;
  req.custom_title = title;
  req.shell = shell;
  req.cwd = cwd;
  req.cols = static_cast<uint16_t>(cols);
  req.rows = static_cast<uint16_t>(rows);
  req.persistent = persistent;

  terminal_wire::Frame f;
  f.opcode = terminal_wire::Opcode::OpenReq;
  f.payload = terminal_wire::EncodeOpenRequest(req);
  SendP2pFrame(device_id, f);
  return tab_id;
}

int32_t TerminalSessionManager::AttachP2pTab(const std::string& remote_term_id,
                                             uint16_t remote_term_num,
                                             const std::string& title,
                                             uint64_t known_offset,
                                             int cols, int rows,
                                             const std::string& device_id) {
  cols = std::clamp(cols, 4, 1000);
  rows = std::clamp(rows, 2, 500);

  // If a tab already exists for this exact (device_id, remote_term_num):
  // - If it is Connected, reuse it directly.
  // - If it is Disconnected or Exited (or caller explicitly re-attaches after drop),
  //   reset state to Connecting and re-send AttachReq so P2P reconnect actually works!
  if (remote_term_num > 0) {
    if (auto existing = FindP2pTabByNum(remote_term_num, device_id)) {
      bool should_reattach = false;
      int32_t existing_id = 0;
      uint64_t reattach_offset = known_offset;
      std::string term_id_to_send = remote_term_id;
      TerminalTabInfo snap;
      std::function<void(const TerminalTabInfo&)> updated_cb;
      {
        std::lock_guard<std::mutex> lock(mutex_);
        existing_id = existing->info.tab_id;
        if (existing->info.state == TerminalTabState::Disconnected ||
            existing->info.state == TerminalTabState::Exited) {
          should_reattach = true;
          existing->info.state = TerminalTabState::Connecting;
          existing->info.last_error.clear();
          existing->info.exit_code.reset();
          if (term_id_to_send.empty()) term_id_to_send = existing->info.remote_term_id;
          if (reattach_offset == 0) reattach_offset = existing->info.stream_offset;
          existing->attach_sent_cols = cols;
          existing->attach_sent_rows = rows;
          snap = existing->info;
          updated_cb = callbacks_.on_tab_updated;
        }
      }
      if (!should_reattach) {
        return existing_id;
      }
      existing->vt->Resize(cols, rows);
      if (updated_cb) updated_cb(snap);
      terminal_wire::AttachRequest req;
      req.term_id = term_id_to_send;
      req.known_offset = reattach_offset;
      req.window_bytes = static_cast<uint32_t>(kTerminalWindowBytes);
      req.cols = static_cast<uint16_t>(cols);
      req.rows = static_cast<uint16_t>(rows);
      terminal_wire::Frame f;
      f.opcode = terminal_wire::Opcode::AttachReq;
      f.term_num = remote_term_num;
      f.payload = terminal_wire::EncodeAttachRequest(req);
      SendP2pFrame(device_id, f);
      return existing_id;
    }
  }

  auto entry = std::make_shared<TabEntry>();
  entry->vt = std::make_unique<VtEngine>(cols, rows);
  entry->attach_sent_cols = cols;
  entry->attach_sent_rows = rows;

  int32_t tab_id = 0;
  TerminalTabInfo snap;
  std::function<void(const TerminalTabInfo&)> updated_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    tab_id = next_tab_id_++;
    entry->info.tab_id = tab_id;
    entry->info.track = TerminalTrackKind::P2p;
    entry->info.state = TerminalTabState::Connecting;
    entry->info.title = title.empty() ? remote_term_id : title;
    entry->info.subtitle = "Zero-SSH · P2P";
    entry->info.p2p_device_id = device_id;
    entry->info.remote_term_id = remote_term_id;
    entry->info.remote_term_num = remote_term_num;
    entry->info.stream_offset = known_offset;
    entry->p2p_last_acked_offset = known_offset;
    WireVtCallbacks(tab_id, *entry);
    tabs_[tab_id] = entry;
    snap = entry->info;
    updated_cb = callbacks_.on_tab_updated;
  }

  if (updated_cb) updated_cb(snap);

  terminal_wire::AttachRequest req;
  req.term_id = remote_term_id;
  req.known_offset = known_offset;
  req.window_bytes = static_cast<uint32_t>(kTerminalWindowBytes);
  req.cols = static_cast<uint16_t>(cols);
  req.rows = static_cast<uint16_t>(rows);

  terminal_wire::Frame f;
  f.opcode = terminal_wire::Opcode::AttachReq;
  f.term_num = remote_term_num;
  f.payload = terminal_wire::EncodeAttachRequest(req);
  SendP2pFrame(device_id, f);
  return tab_id;
}

void TerminalSessionManager::RequestP2pSessionList(const std::string& device_id) {
  terminal_wire::Frame f;
  f.opcode = terminal_wire::Opcode::ListReq;
  SendP2pFrame(device_id, f);
}

void TerminalSessionManager::HandleInboundP2pFrame(const char* data, std::size_t size,
                                                   const std::string& device_id) {
  const auto frame = terminal_wire::DecodeFrame(data, size);
  if (!frame) return;

  switch (frame->opcode) {
    case terminal_wire::Opcode::OpenAck: {
      const auto ack = terminal_wire::DecodeOpenAck(frame->payload);
      if (!ack) return;
      auto tab = FindPendingP2pTab(ack->request_id, device_id);
      if (!tab) return;
      TerminalTabInfo snap;
      std::function<void(const TerminalTabInfo&)> cb;
      const int local_cols = tab->vt->Cols();
      const int local_rows = tab->vt->Rows();
      const bool needs_sync_resize =
          ack->ok && ack->summary.term_num > 0 &&
          (ack->summary.cols != local_cols || ack->summary.rows != local_rows);
      const bool is_win_shell = ack->ok && LooksLikeWindowsShellLabel(ack->summary.shell);
      if (is_win_shell && tab->vt) {
        tab->vt->SetConPtyMode(true);
      }
      {
        std::lock_guard<std::mutex> lock(mutex_);
        tab->pending_open_req_id = 0;
        if (ack->ok) {
          tab->info.state = TerminalTabState::Connected;
          tab->info.remote_term_id = ack->summary.term_id;
          tab->info.remote_term_num = ack->summary.term_num;
          tab->info.cwd = ack->summary.cwd;
          tab->info.dynamic_title = ack->summary.dynamic_title;
          if (!ack->summary.title.empty()) tab->info.title = ack->summary.title;
          tab->info.subtitle = "Zero-SSH · " + (ack->summary.shell.empty() ? "shell" : ack->summary.shell);
        } else {
          tab->info.state = TerminalTabState::Disconnected;
          tab->info.last_error = ack->error;
        }
        snap = tab->info;
        cb = callbacks_.on_tab_updated;
      }
      if (needs_sync_resize) {
        // Reconcile viewport dimensions if the client view laid out and resized locally
        // before OpenAck arrived (otherwise remote PTY stays stuck at default 80x24!).
        terminal_wire::Frame rzf;
        rzf.opcode = terminal_wire::Opcode::Resize;
        rzf.term_num = ack->summary.term_num;
        rzf.payload = terminal_wire::EncodeResize(
            static_cast<uint16_t>(local_cols), static_cast<uint16_t>(local_rows));
        SendP2pFrame(device_id, rzf);
      }
      if (cb) cb(snap);
      break;
    }
    case terminal_wire::Opcode::HydrateAck: {
      const auto ack = terminal_wire::DecodeHydrateAck(frame->payload);
      if (!ack) return;
      auto tab = FindP2pTabByNum(frame->term_num, device_id);
      if (!tab) tab = FindPendingP2pTab(0, device_id);
      if (!tab) return;
      TerminalTabInfo snap;
      std::function<void(const TerminalTabInfo&)> updated_cb;
      std::function<void(int32_t)> dirty_cb;
      int32_t tid = 0;
      const bool should_reset_vt = ack->ok && ack->hydrate_mode == "vt_snapshot";
      const bool should_feed_vt = ack->ok && !ack->data.empty();
      const int local_cols = tab->vt->Cols();
      const int local_rows = tab->vt->Rows();
      const bool needs_temp_size =
          should_reset_vt && ack->summary.cols >= 4 && ack->summary.rows >= 2 &&
          (ack->summary.cols != local_cols || ack->summary.rows != local_rows);
      const bool is_win_shell = ack->ok && LooksLikeWindowsShellLabel(ack->summary.shell);
      if (is_win_shell && tab->vt) {
        tab->vt->SetConPtyMode(true);
      }
      int sent_cols = 0;
      int sent_rows = 0;
      {
        std::lock_guard<std::mutex> lock(mutex_);
        tid = tab->info.tab_id;
        sent_cols = tab->attach_sent_cols;
        sent_rows = tab->attach_sent_rows;
        tab->attach_sent_cols = 0;
        tab->attach_sent_rows = 0;
        if (ack->ok) {
          tab->info.remote_term_id = ack->summary.term_id;
          tab->info.remote_term_num = ack->summary.term_num;
          tab->info.stream_offset = ack->summary.stream_offset;
          tab->p2p_last_acked_offset = ack->summary.stream_offset;
          tab->info.cwd = ack->summary.cwd;
          tab->info.dynamic_title = ack->summary.dynamic_title;
          tab->info.state = (ack->summary.state == "exited") ? TerminalTabState::Exited
                                                             : TerminalTabState::Connected;
          tab->info.exit_code = ack->summary.exit_code;
          if (!ack->summary.title.empty()) tab->info.title = ack->summary.title;
          if (!ack->summary.shell.empty()) {
            tab->info.subtitle = "Zero-SSH · " + ack->summary.shell;
          }
        } else {
          tab->info.state = TerminalTabState::Disconnected;
          tab->info.last_error = ack->error;
        }
        snap = tab->info;
        updated_cb = callbacks_.on_tab_updated;
        dirty_cb = callbacks_.on_grid_dirty;
      }
      if (should_reset_vt) {
        if (needs_temp_size) tab->vt->Resize(ack->summary.cols, ack->summary.rows);
        tab->vt->Reset();
      }
      if (should_feed_vt) {
        tab->vt->Feed(ack->data);
      }
      if (needs_temp_size) {
        // Reflow hydrated snapshot to client viewport.
        tab->vt->Resize(local_cols, local_rows);
      }
      // Only push a follow-up Resize if client viewport actually changed AFTER AttachReq was sent;
      // otherwise honor host's multi-viewer geometry guard in HandleAttachReq!
      const bool viewport_changed_after_attach =
          (sent_cols > 0 && sent_rows > 0) &&
          (local_cols != sent_cols || local_rows != sent_rows);
      if (ack->ok && ack->summary.term_num > 0 && viewport_changed_after_attach &&
          (ack->summary.cols != local_cols || ack->summary.rows != local_rows)) {
        terminal_wire::Frame rzf;
        rzf.opcode = terminal_wire::Opcode::Resize;
        rzf.term_num = ack->summary.term_num;
        rzf.payload = terminal_wire::EncodeResize(
            static_cast<uint16_t>(local_cols), static_cast<uint16_t>(local_rows));
        SendP2pFrame(device_id, rzf);
      }
      if (dirty_cb && ack->ok) dirty_cb(tid);
      if (updated_cb) updated_cb(snap);
      break;
    }
    case terminal_wire::Opcode::DataOut: {
      auto tab = FindP2pTabByNum(frame->term_num, device_id);
      if (!tab) return;
      tab->vt->Feed(frame->payload);
      uint64_t ack_offset = 0;
      bool send_ack = false;
      int32_t tid = 0;
      std::function<void(int32_t)> dirty_cb;
      {
        std::lock_guard<std::mutex> lock(mutex_);
        tid = tab->info.tab_id;
        tab->info.stream_offset = std::max(tab->info.stream_offset, frame->stream_offset);
        // Trigger WindowAck whenever stream_offset advances >= 32 KiB past last acked offset
        // (covers both normal streaming AND slow-viewer snapshot resync jumps!).
        if (tab->info.stream_offset >= tab->p2p_last_acked_offset + 32 * 1024) {
          tab->p2p_last_acked_offset = tab->info.stream_offset;
          ack_offset = tab->info.stream_offset;
          send_ack = true;
        }
        dirty_cb = callbacks_.on_grid_dirty;
      }
      if (send_ack) {
        terminal_wire::Frame ack;
        ack.opcode = terminal_wire::Opcode::WindowAck;
        ack.term_num = frame->term_num;
        ack.payload = terminal_wire::EncodeWindowAck(
            ack_offset, static_cast<uint32_t>(kTerminalWindowBytes));
        SendP2pFrame(device_id, ack);
      }
      if (dirty_cb) dirty_cb(tid);
      break;
    }
    case terminal_wire::Opcode::ListResp: {
      if (auto list = terminal_wire::DecodeListResponse(frame->payload)) {
        std::function<void(const std::string&)> list_cb;
        {
          std::lock_guard<std::mutex> lock(mutex_);
          remote_p2p_sessions_by_device_[device_id] = std::move(*list);
          list_cb = callbacks_.on_p2p_list_updated;
        }
        if (list_cb) list_cb(device_id);
      }
      break;
    }
    case terminal_wire::Opcode::Exited: {
      auto tab = FindP2pTabByNum(frame->term_num, device_id);
      if (!tab) return;
      std::optional<int32_t> code;
      std::string reason;
      terminal_wire::DecodeExited(frame->payload, code, reason);
      TerminalTabInfo snap;
      std::function<void(const TerminalTabInfo&)> cb;
      {
        std::lock_guard<std::mutex> lock(mutex_);
        tab->info.state = TerminalTabState::Exited;
        tab->info.exit_code = code;
        tab->info.last_error = reason;
        snap = tab->info;
        cb = callbacks_.on_tab_updated;
      }
      if (cb) cb(snap);
      break;
    }
    case terminal_wire::Opcode::OscClipboard: {
      auto tab = FindP2pTabByNum(frame->term_num, device_id);
      if (!tab || frame->payload.empty()) return;
      std::function<void(int32_t, const std::string&)> cb;
      int32_t tid = 0;
      {
        std::lock_guard<std::mutex> lock(mutex_);
        tid = tab->info.tab_id;
        cb = callbacks_.on_osc_clipboard;
      }
      if (cb) cb(tid, frame->payload);
      break;
    }
    case terminal_wire::Opcode::Error: {
      auto tab = frame->term_num > 0 ? FindP2pTabByNum(frame->term_num, device_id)
                                     : FindPendingP2pTab(0, device_id);
      if (!tab) return;
      TerminalTabInfo snap;
      std::function<void(const TerminalTabInfo&)> cb;
      {
        std::lock_guard<std::mutex> lock(mutex_);
        tab->info.state = TerminalTabState::Disconnected;
        tab->info.last_error = frame->payload;
        snap = tab->info;
        cb = callbacks_.on_tab_updated;
      }
      if (cb) cb(snap);
      break;
    }
    default:
      break;
  }
}

void TerminalSessionManager::MarkP2pDeviceDisconnected(const std::string& device_id,
                                                       const std::string& reason) {
  std::vector<TerminalTabInfo> updated;
  std::function<void(const TerminalTabInfo&)> cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    cb = callbacks_.on_tab_updated;
    for (auto& [_, tab] : tabs_) {
      if (tab->info.track == TerminalTrackKind::P2p &&
          tab->info.p2p_device_id == device_id &&
          (tab->info.state == TerminalTabState::Connected ||
           tab->info.state == TerminalTabState::Connecting)) {
        tab->info.state = TerminalTabState::Disconnected;
        tab->info.last_error = reason.empty() ? TrMsg("P2P 连接已断开") : reason;
        updated.push_back(tab->info);
      }
    }
  }
  if (cb) {
    for (const auto& info : updated) {
      cb(info);
    }
  }
}

void TerminalSessionManager::ProbeSshAlive() {
  std::vector<std::shared_ptr<TabEntry>> ssh_tabs;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    for (const auto& [_, tab] : tabs_) {
      if (tab->info.track == TerminalTrackKind::Ssh &&
          tab->info.state == TerminalTabState::Connected && tab->ssh) {
        ssh_tabs.push_back(tab);
      }
    }
  }
  for (const auto& tab : ssh_tabs) {
    tab->ssh->ProbeAlive();
  }
}

std::vector<terminal_wire::SessionSummary> TerminalSessionManager::RemoteP2pSessions(
    const std::string& device_id) const {
  std::lock_guard<std::mutex> lock(mutex_);
  auto it = remote_p2p_sessions_by_device_.find(device_id);
  if (it != remote_p2p_sessions_by_device_.end()) return it->second;
  return {};
}

void TerminalSessionManager::TerminateRemoteP2pSession(uint16_t remote_term_num,
                                                       const std::string& device_id) {
  if (remote_term_num == 0) return;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (auto it = remote_p2p_sessions_by_device_.find(device_id);
        it != remote_p2p_sessions_by_device_.end()) {
      auto& vec = it->second;
      vec.erase(std::remove_if(vec.begin(), vec.end(),
                               [remote_term_num](const terminal_wire::SessionSummary& s) {
                                 return s.term_num == remote_term_num;
                               }),
                vec.end());
    }
    for (auto it = tabs_.begin(); it != tabs_.end();) {
      if (it->second->info.track == TerminalTrackKind::P2p &&
          it->second->info.p2p_device_id == device_id &&
          it->second->info.remote_term_num == remote_term_num) {
        it = tabs_.erase(it);
      } else {
        ++it;
      }
    }
  }
  terminal_wire::Frame f;
  f.opcode = terminal_wire::Opcode::Close;
  f.term_num = remote_term_num;
  SendP2pFrame(device_id, f);
}

void TerminalSessionManager::CloseTab(int32_t tab_id, bool terminate_remote) {
  std::shared_ptr<TabEntry> removed;
  uint16_t p2p_num = 0;
  std::string p2p_dev;
  bool was_p2p = false;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    auto it = tabs_.find(tab_id);
    if (it == tabs_.end()) return;
    removed = it->second;
    was_p2p = (removed->info.track == TerminalTrackKind::P2p);
    p2p_num = removed->info.remote_term_num;
    p2p_dev = removed->info.p2p_device_id;
    tabs_.erase(it);
    if (was_p2p && terminate_remote && p2p_num > 0) {
      if (auto sit = remote_p2p_sessions_by_device_.find(p2p_dev);
          sit != remote_p2p_sessions_by_device_.end()) {
        auto& vec = sit->second;
        vec.erase(std::remove_if(vec.begin(), vec.end(),
                                 [p2p_num](const terminal_wire::SessionSummary& s) {
                                   return s.term_num == p2p_num;
                                 }),
                  vec.end());
      }
    }
  }
  if (removed) {
    // Wake any pending 2FA challenge before disconnecting SSH transport
    {
      std::lock_guard<std::mutex> alock(removed->auth_mutex);
      removed->auth_cancelled = true;
    }
    removed->auth_cv.notify_all();
    if (removed->ssh) {
      removed->ssh->Disconnect();
    }
  }
  if (was_p2p && terminate_remote && p2p_num > 0) {
    terminal_wire::Frame f;
    f.opcode = terminal_wire::Opcode::Close;
    f.term_num = p2p_num;
    SendP2pFrame(p2p_dev, f);
  }
}

void TerminalSessionManager::CloseAll() {
  std::map<int32_t, std::shared_ptr<TabEntry>> all;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    all.swap(tabs_);
    for (auto& [_, tr] : active_transfers_) {
      tr->cancel_flag.store(true);
    }
  }
  for (auto& [_, tab] : all) {
    {
      std::lock_guard<std::mutex> alock(tab->auth_mutex);
      tab->auth_cancelled = true;
    }
    tab->auth_cv.notify_all();
    if (tab->ssh) tab->ssh->Disconnect();
  }
}

std::vector<TerminalTabInfo> TerminalSessionManager::ListTabs() const {
  std::lock_guard<std::mutex> lock(mutex_);
  std::vector<TerminalTabInfo> out;
  out.reserve(tabs_.size());
  for (const auto& [_, t] : tabs_) out.push_back(t->info);
  return out;
}

std::optional<TerminalTabInfo> TerminalSessionManager::GetTabInfo(int32_t tab_id) const {
  std::lock_guard<std::mutex> lock(mutex_);
  auto it = tabs_.find(tab_id);
  if (it == tabs_.end()) return std::nullopt;
  return it->second->info;
}

void TerminalSessionManager::SendRaw(int32_t tab_id, std::string_view bytes) {
  auto tab = FindTab(tab_id);
  if (!tab || bytes.empty()) return;
  if (tab->info.track == TerminalTrackKind::Ssh) {
    if (tab->ssh) tab->ssh->SendInput(bytes);
  } else {
    uint16_t tnum = 0;
    std::string dev;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      tnum = tab->info.remote_term_num;
      dev = tab->info.p2p_device_id;
    }
    if (tnum > 0) {
      terminal_wire::Frame f;
      f.opcode = terminal_wire::Opcode::DataIn;
      f.term_num = tnum;
      f.payload.assign(bytes.data(), bytes.size());
      SendP2pFrame(dev, f);
    }
  }
}

void TerminalSessionManager::SendText(int32_t tab_id, std::string_view utf8, uint32_t mods) {
  auto tab = FindTab(tab_id);
  if (!tab || utf8.empty()) return;
  const std::string encoded = tab->vt->EncodeModifiedInput(utf8, mods);
  SendRaw(tab_id, encoded);
}

void TerminalSessionManager::SendSpecialKey(int32_t tab_id, SpecialKey key, uint32_t mods) {
  auto tab = FindTab(tab_id);
  if (!tab) return;
  const std::string encoded = tab->vt->EncodeSpecialKey(key, mods);
  SendRaw(tab_id, encoded);
}

void TerminalSessionManager::PasteText(int32_t tab_id, std::string_view utf8) {
  auto tab = FindTab(tab_id);
  if (!tab || utf8.empty()) return;
  const std::string wrapped = tab->vt->WrapPaste(utf8);
  SendRaw(tab_id, wrapped);
}

void TerminalSessionManager::SendSignal(int32_t tab_id, int32_t signal_code) {
  auto tab = FindTab(tab_id);
  if (!tab) return;
  if (tab->info.track == TerminalTrackKind::Ssh) {
    if (signal_code == static_cast<int32_t>(terminal_wire::SignalCode::Int)) {
      SendRaw(tab_id, "\x03");
    } else if (tab->ssh) {
      tab->ssh->SendPosixSignal(signal_code);
    }
  } else {
    uint16_t tnum = 0;
    std::string dev;
    std::function<void(const std::string&, uint16_t, int32_t)> dev_oob;
    std::function<void(uint16_t, int32_t)> legacy_oob;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      tnum = tab->info.remote_term_num;
      dev = tab->info.p2p_device_id;
      dev_oob = callbacks_.on_send_p2p_oob_signal_for_device;
      legacy_oob = callbacks_.on_send_p2p_oob_signal;
    }
    if (tnum > 0) {
      if (dev_oob) {
        dev_oob(dev, tnum, signal_code);
      } else if (legacy_oob) {
        legacy_oob(tnum, signal_code);
      } else {
        terminal_wire::Frame f;
        f.opcode = terminal_wire::Opcode::Signal;
        f.term_num = tnum;
        f.payload = terminal_wire::EncodeSignal(signal_code);
        SendP2pFrame(dev, f);
      }
    }
  }
}

void TerminalSessionManager::ResizeTab(int32_t tab_id, int cols, int rows) {
  auto tab = FindTab(tab_id);
  if (!tab) return;
  cols = std::clamp(cols, 4, 1000);
  rows = std::clamp(rows, 2, 500);
  tab->vt->Resize(cols, rows);
  if (tab->info.track == TerminalTrackKind::Ssh) {
    if (tab->ssh) tab->ssh->Resize(cols, rows);
  } else {
    uint16_t tnum = 0;
    std::string dev;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      tnum = tab->info.remote_term_num;
      dev = tab->info.p2p_device_id;
    }
    if (tnum > 0) {
      terminal_wire::Frame f;
      f.opcode = terminal_wire::Opcode::Resize;
      f.term_num = tnum;
      f.payload = terminal_wire::EncodeResize(
          static_cast<uint16_t>(cols), static_cast<uint16_t>(rows));
      SendP2pFrame(dev, f);
    }
  }
}

void TerminalSessionManager::ClearTab(int32_t tab_id) {
  auto tab = FindTab(tab_id);
  if (!tab) return;
  // Preserve VT private modes (bracketed paste, alt screen, mouse reporting) on user Clear.
  tab->vt->ClearScreen();
  std::function<void(int32_t)> dirty_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    dirty_cb = callbacks_.on_grid_dirty;
  }
  if (dirty_cb) dirty_cb(tab_id);
}

bool TerminalSessionManager::SendMouseEvent(int32_t tab_id, int row, int col, int button,
                                            bool pressed, uint32_t mods) {
  auto tab = FindTab(tab_id);
  if (!tab) return false;
  return tab->vt->SendMouseEvent(row, col, button, pressed, mods);
}

bool TerminalSessionManager::SendMouseMove(int32_t tab_id, int row, int col, uint32_t mods) {
  auto tab = FindTab(tab_id);
  if (!tab) return false;
  return tab->vt->SendMouseMove(row, col, mods);
}

bool TerminalSessionManager::SendFocus(int32_t tab_id, bool focused) {
  auto tab = FindTab(tab_id);
  if (!tab) return false;
  return tab->vt->SendFocus(focused);
}

std::optional<VtGridSnapshot> TerminalSessionManager::SnapshotGrid(
    int32_t tab_id, int scroll_offset, bool light_theme) const {
  auto tab = FindTab(tab_id);
  if (!tab) return std::nullopt;
  return tab->vt->Snapshot(scroll_offset, light_theme);
}

std::string TerminalSessionManager::ExtractText(int32_t tab_id, int scroll_offset,
                                                int start_row, int start_col,
                                                int end_row, int end_col) const {
  auto tab = FindTab(tab_id);
  if (!tab) return {};
  return tab->vt->ExtractText(scroll_offset, start_row, start_col, end_row, end_col);
}

bool TerminalSessionManager::AddPortForward(int32_t tab_id, const PortForwardRule& rule,
                                            std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = TrMsg("端口转发仅适用于活跃的 SSH 会话");
    return false;
  }
  return tab->ssh->AddPortForward(rule, error_out);
}

bool TerminalSessionManager::RemovePortForward(int32_t tab_id, const std::string& rule_id) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) return false;
  return tab->ssh->RemovePortForward(rule_id);
}

std::vector<PortForwardStatus> TerminalSessionManager::ListPortForwards(int32_t tab_id) const {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) return {};
  return tab->ssh->ListPortForwards();
}

bool TerminalSessionManager::SftpListDir(int32_t tab_id, const std::string& remote_path,
                                         std::vector<SftpEntry>& entries_out,
                                         std::string& resolved_path_out,
                                         std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = TrMsg("SFTP 仅适用于活跃的 SSH 会话");
    return false;
  }
  return tab->ssh->SftpListDir(remote_path, entries_out, resolved_path_out, error_out);
}

bool TerminalSessionManager::SftpDownloadFile(
    int32_t tab_id, const std::string& remote_path, const std::string& local_path,
    std::function<void(const SftpTransferProgress&)> progress,
    std::atomic<bool>* cancel_flag, std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = TrMsg("SFTP 仅适用于活跃的 SSH 会话");
    return false;
  }
  return tab->ssh->SftpDownloadFile(remote_path, local_path, std::move(progress), cancel_flag, error_out);
}

bool TerminalSessionManager::SftpUploadFile(
    int32_t tab_id, const std::string& local_path, const std::string& remote_path,
    std::function<void(const SftpTransferProgress&)> progress,
    std::atomic<bool>* cancel_flag, std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = TrMsg("SFTP 仅适用于活跃的 SSH 会话");
    return false;
  }
  return tab->ssh->SftpUploadFile(local_path, remote_path, std::move(progress), cancel_flag, error_out);
}

bool TerminalSessionManager::SftpMkdir(int32_t tab_id, const std::string& remote_path,
                                       std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = TrMsg("SFTP 仅适用于活跃的 SSH 会话");
    return false;
  }
  return tab->ssh->SftpMkdir(remote_path, error_out);
}

bool TerminalSessionManager::SftpRename(int32_t tab_id, const std::string& old_path,
                                        const std::string& new_path, std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = TrMsg("SFTP 仅适用于活跃的 SSH 会话");
    return false;
  }
  return tab->ssh->SftpRename(old_path, new_path, error_out);
}

bool TerminalSessionManager::SftpRemove(int32_t tab_id, const std::string& remote_path,
                                        bool is_dir, std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = TrMsg("SFTP 仅适用于活跃的 SSH 会话");
    return false;
  }
  return tab->ssh->SftpRemove(remote_path, is_dir, error_out);
}

std::shared_ptr<TerminalSessionManager::TrackedTransfer>
TerminalSessionManager::BeginTrackedTransfer() {
  std::lock_guard<std::mutex> lock(mutex_);
  auto tr = std::make_shared<TrackedTransfer>();
  tr->transfer_id = next_transfer_id_++;
  active_transfers_[tr->transfer_id] = tr;
  return tr;
}

std::shared_ptr<TerminalSessionManager::TrackedTransfer>
TerminalSessionManager::FindTrackedTransfer(int32_t transfer_id) const {
  std::lock_guard<std::mutex> lock(mutex_);
  auto it = active_transfers_.find(transfer_id);
  return it != active_transfers_.end() ? it->second : nullptr;
}

void TerminalSessionManager::FinishTrackedTransfer(int32_t transfer_id) {
  std::lock_guard<std::mutex> lock(mutex_);
  auto it = active_transfers_.find(transfer_id);
  if (it != active_transfers_.end()) {
    it->second->done.store(true);
    active_transfers_.erase(it);
  }
}

bool TerminalSessionManager::CancelTrackedTransfer(int32_t transfer_id) {
  std::lock_guard<std::mutex> lock(mutex_);
  auto it = active_transfers_.find(transfer_id);
  if (it == active_transfers_.end()) return false;
  it->second->cancel_flag.store(true);
  return true;
}

std::optional<SftpTransferProgress> TerminalSessionManager::GetTrackedTransferProgress(
    int32_t transfer_id) const {
  std::lock_guard<std::mutex> lock(mutex_);
  auto it = active_transfers_.find(transfer_id);
  if (it == active_transfers_.end()) return std::nullopt;
  return SftpTransferProgress{it->second->transferred.load(), it->second->total.load()};
}

std::shared_ptr<TerminalSessionManager::TabEntry> TerminalSessionManager::FindTab(
    int32_t tab_id) const {
  std::lock_guard<std::mutex> lock(mutex_);
  auto it = tabs_.find(tab_id);
  return it != tabs_.end() ? it->second : nullptr;
}

std::shared_ptr<TerminalSessionManager::TabEntry> TerminalSessionManager::FindP2pTabByNum(
    uint16_t term_num, const std::string& device_id) const {
  if (term_num == 0) return nullptr;
  std::lock_guard<std::mutex> lock(mutex_);
  for (const auto& [_, t] : tabs_) {
    if (t->info.track == TerminalTrackKind::P2p &&
        t->info.remote_term_num == term_num &&
        t->info.p2p_device_id == device_id) {
      return t;
    }
  }
  return nullptr;
}

std::shared_ptr<TerminalSessionManager::TabEntry> TerminalSessionManager::FindPendingP2pTab(
    uint32_t request_id, const std::string& device_id) const {
  std::lock_guard<std::mutex> lock(mutex_);
  if (request_id > 0) {
    for (const auto& [_, t] : tabs_) {
      if (t->info.track == TerminalTrackKind::P2p &&
          t->info.p2p_device_id == device_id &&
          t->pending_open_req_id == request_id) {
        return t;
      }
    }
  }
  for (const auto& [_, t] : tabs_) {
    if (t->info.track == TerminalTrackKind::P2p &&
        t->info.p2p_device_id == device_id &&
        t->info.remote_term_num == 0 &&
        t->info.state == TerminalTabState::Connecting) {
      return t;
    }
  }
  return nullptr;
}

}  // namespace crossdesk::ssh_term
