#include "ssh_terminal/terminal_session_manager.h"

#include <algorithm>
#include <utility>

namespace crossdesk::ssh_term {

TerminalSessionManager::TerminalSessionManager() = default;

TerminalSessionManager::~TerminalSessionManager() { CloseAll(); }

void TerminalSessionManager::SetCallbacks(TerminalManagerCallbacks callbacks) {
  std::lock_guard<std::mutex> lock(mutex_);
  callbacks_ = std::move(callbacks);
}

void TerminalSessionManager::SendP2pFrame(const terminal_wire::Frame& frame) {
  std::function<void(const std::vector<char>&)> fn;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    fn = callbacks_.on_send_p2p_frame;
  }
  if (!fn) return;
  const auto encoded = terminal_wire::EncodeFrame(frame);
  if (!encoded.empty()) fn(encoded);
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
          it->second->info.title.assign(new_title.data(), new_title.size());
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
}

void TerminalSessionManager::StartSshLocked(int32_t tab_id,
                                            const std::shared_ptr<TabEntry>& entry,
                                            SshConnectConfig config) {
  entry->last_ssh_config = config;
  entry->info.state = TerminalTabState::Connecting;
  entry->info.last_error.clear();
  entry->info.host_key_prompt.reset();

  SshTransportCallbacks cbs;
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
      it->second->info.last_error = prompt.is_changed ? "SSH host key changed" : "Verify host key";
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
      }
      snap = it->second->info;
      cb = callbacks_.on_tab_updated;
    }
    if (cb) cb(snap);
  };
  cbs.on_kbd_interactive = [this, tab_id](const std::string& name,
                                          const std::string& instruction,
                                          const std::vector<std::string>& prompts) {
    std::function<std::vector<std::string>(int32_t, const std::string&, const std::string&,
                                           const std::vector<std::string>&)> cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      cb = callbacks_.on_kbd_interactive;
    }
    if (cb) return cb(tab_id, name, instruction, prompts);
    return std::vector<std::string>{};
  };

  entry->ssh->Connect(std::move(config), std::move(cbs));
}

int32_t TerminalSessionManager::OpenSshTab(const std::string& title, SshConnectConfig config) {
  auto entry = std::make_shared<TabEntry>();
  const int cols = std::clamp(config.cols, 4, 1000);
  const int rows = std::clamp(config.rows, 4, 500);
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
      // Apply acceptance to the hop/target that triggered the TOFU prompt
      if (entry->info.host_key_prompt) {
        const auto& p = *entry->info.host_key_prompt;
        bool matched_jump = false;
        for (auto& hop : cfg.jump_hops) {
          if (hop.host == p.host && hop.port == p.port) {
            hop.accept_fingerprint_sha256 = accept_fingerprint_sha256;
            hop.expected_fingerprint_sha256 = accept_fingerprint_sha256;
            matched_jump = true;
            break;
          }
        }
        if (!matched_jump) {
          cfg.accept_fingerprint_sha256 = accept_fingerprint_sha256;
          cfg.expected_fingerprint_sha256 = accept_fingerprint_sha256;
        }
      } else {
        cfg.accept_fingerprint_sha256 = accept_fingerprint_sha256;
        cfg.expected_fingerprint_sha256 = accept_fingerprint_sha256;
      }
    }
    cfg.cols = entry->vt->Cols();
    cfg.rows = entry->vt->Rows();
  }

  StartSshLocked(tab_id, entry, std::move(cfg));
  return true;
}

int32_t TerminalSessionManager::OpenP2pTab(const std::string& title, const std::string& shell,
                                           const std::string& cwd, int cols, int rows,
                                           bool persistent) {
  auto entry = std::make_shared<TabEntry>();
  cols = std::clamp(cols, 4, 1000);
  rows = std::clamp(rows, 4, 500);
  entry->vt = std::make_unique<VtEngine>(cols, rows);

  int32_t tab_id = 0;
  TerminalTabInfo snap;
  std::function<void(const TerminalTabInfo&)> updated_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    tab_id = next_tab_id_++;
    entry->info.tab_id = tab_id;
    entry->info.track = TerminalTrackKind::P2p;
    entry->info.state = TerminalTabState::Connecting;
    entry->info.title = title.empty() ? "P2P Terminal" : title;
    entry->info.subtitle = "Zero-SSH · P2P";
    WireVtCallbacks(tab_id, *entry);
    tabs_[tab_id] = entry;
    snap = entry->info;
    updated_cb = callbacks_.on_tab_updated;
  }

  if (updated_cb) updated_cb(snap);

  terminal_wire::OpenRequest req;
  req.custom_title = title;
  req.shell = shell;
  req.cwd = cwd;
  req.cols = static_cast<uint16_t>(cols);
  req.rows = static_cast<uint16_t>(rows);
  req.persistent = persistent;

  terminal_wire::Frame f;
  f.opcode = terminal_wire::Opcode::OpenReq;
  f.payload = terminal_wire::EncodeOpenRequest(req);
  SendP2pFrame(f);
  return tab_id;
}

int32_t TerminalSessionManager::AttachP2pTab(const std::string& remote_term_id,
                                             uint16_t remote_term_num,
                                             const std::string& title,
                                             uint64_t known_offset,
                                             int cols, int rows) {
  auto entry = std::make_shared<TabEntry>();
  cols = std::clamp(cols, 4, 1000);
  rows = std::clamp(rows, 4, 500);
  entry->vt = std::make_unique<VtEngine>(cols, rows);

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
    entry->info.remote_term_id = remote_term_id;
    entry->info.remote_term_num = remote_term_num;
    entry->info.stream_offset = known_offset;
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

  terminal_wire::Frame f;
  f.opcode = terminal_wire::Opcode::AttachReq;
  f.term_num = remote_term_num;
  f.payload = terminal_wire::EncodeAttachRequest(req);
  SendP2pFrame(f);
  return tab_id;
}

void TerminalSessionManager::RequestP2pSessionList() {
  terminal_wire::Frame f;
  f.opcode = terminal_wire::Opcode::ListReq;
  SendP2pFrame(f);
}

void TerminalSessionManager::HandleInboundP2pFrame(const char* data, std::size_t size) {
  const auto frame = terminal_wire::DecodeFrame(data, size);
  if (!frame) return;

  switch (frame->opcode) {
    case terminal_wire::Opcode::OpenAck: {
      const auto ack = terminal_wire::DecodeOpenAck(frame->payload);
      if (!ack) return;
      auto tab = FindPendingP2pTab();
      if (!tab) return;
      TerminalTabInfo snap;
      std::function<void(const TerminalTabInfo&)> cb;
      {
        std::lock_guard<std::mutex> lock(mutex_);
        if (ack->ok) {
          tab->info.state = TerminalTabState::Connected;
          tab->info.remote_term_id = ack->summary.term_id;
          tab->info.remote_term_num = ack->summary.term_num;
          if (!ack->summary.title.empty()) tab->info.title = ack->summary.title;
          tab->info.subtitle = "Zero-SSH · " + (ack->summary.shell.empty() ? "shell" : ack->summary.shell);
        } else {
          tab->info.state = TerminalTabState::Disconnected;
          tab->info.last_error = ack->error;
        }
        snap = tab->info;
        cb = callbacks_.on_tab_updated;
      }
      if (cb) cb(snap);
      break;
    }
    case terminal_wire::Opcode::HydrateAck: {
      const auto ack = terminal_wire::DecodeHydrateAck(frame->payload);
      if (!ack) return;
      auto tab = FindP2pTabByNum(frame->term_num);
      if (!tab) tab = FindPendingP2pTab();
      if (!tab) return;
      TerminalTabInfo snap;
      std::function<void(const TerminalTabInfo&)> updated_cb;
      std::function<void(int32_t)> dirty_cb;
      int32_t tid = 0;
      const bool should_reset_vt = ack->ok && ack->hydrate_mode == "vt_snapshot";
      const bool should_feed_vt = ack->ok && !ack->data.empty();
      {
        std::lock_guard<std::mutex> lock(mutex_);
        tid = tab->info.tab_id;
        if (ack->ok) {
          tab->info.remote_term_id = ack->summary.term_id;
          tab->info.remote_term_num = ack->summary.term_num;
          tab->info.stream_offset = ack->summary.stream_offset;
          tab->info.state = (ack->summary.state == "exited") ? TerminalTabState::Exited
                                                             : TerminalTabState::Connected;
          tab->info.exit_code = ack->summary.exit_code;
          if (!ack->summary.title.empty()) tab->info.title = ack->summary.title;
        } else {
          tab->info.state = TerminalTabState::Disconnected;
          tab->info.last_error = ack->error;
        }
        snap = tab->info;
        updated_cb = callbacks_.on_tab_updated;
        dirty_cb = callbacks_.on_grid_dirty;
      }
      // Feed VT outside mutex_ so OSC title/clipboard/DSR callbacks can safely
      // acquire mutex_ without re-entrant deadlocking.
      if (should_reset_vt) {
        tab->vt->Reset();
      }
      if (should_feed_vt) {
        tab->vt->Feed(ack->data);
      }
      if (dirty_cb && ack->ok) dirty_cb(tid);
      if (updated_cb) updated_cb(snap);
      break;
    }
    case terminal_wire::Opcode::DataOut: {
      auto tab = FindP2pTabByNum(frame->term_num);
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
        tab->p2p_consumed_since_ack += frame->payload.size();
        if (tab->p2p_consumed_since_ack >= 32 * 1024) {
          tab->p2p_consumed_since_ack = 0;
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
        SendP2pFrame(ack);
      }
      if (dirty_cb) dirty_cb(tid);
      break;
    }
    case terminal_wire::Opcode::ListResp: {
      if (auto list = terminal_wire::DecodeListResponse(frame->payload)) {
        std::lock_guard<std::mutex> lock(mutex_);
        remote_p2p_sessions_ = std::move(*list);
      }
      break;
    }
    case terminal_wire::Opcode::Exited: {
      auto tab = FindP2pTabByNum(frame->term_num);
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
      auto tab = FindP2pTabByNum(frame->term_num);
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
      auto tab = frame->term_num > 0 ? FindP2pTabByNum(frame->term_num) : FindPendingP2pTab();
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

std::vector<terminal_wire::SessionSummary> TerminalSessionManager::RemoteP2pSessions() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return remote_p2p_sessions_;
}

void TerminalSessionManager::TerminateRemoteP2pSession(uint16_t remote_term_num) {
  if (remote_term_num == 0) return;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    remote_p2p_sessions_.erase(
        std::remove_if(remote_p2p_sessions_.begin(), remote_p2p_sessions_.end(),
                       [remote_term_num](const terminal_wire::SessionSummary& s) {
                         return s.term_num == remote_term_num;
                       }),
        remote_p2p_sessions_.end());
    for (auto it = tabs_.begin(); it != tabs_.end();) {
      if (it->second->info.track == TerminalTrackKind::P2p &&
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
  SendP2pFrame(f);
}

void TerminalSessionManager::CloseTab(int32_t tab_id, bool terminate_remote) {
  std::shared_ptr<TabEntry> removed;
  uint16_t p2p_num = 0;
  bool was_p2p = false;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    auto it = tabs_.find(tab_id);
    if (it == tabs_.end()) return;
    removed = it->second;
    was_p2p = (removed->info.track == TerminalTrackKind::P2p);
    p2p_num = removed->info.remote_term_num;
    tabs_.erase(it);
    if (was_p2p && terminate_remote && p2p_num > 0) {
      remote_p2p_sessions_.erase(
          std::remove_if(remote_p2p_sessions_.begin(), remote_p2p_sessions_.end(),
                         [p2p_num](const terminal_wire::SessionSummary& s) {
                           return s.term_num == p2p_num;
                         }),
          remote_p2p_sessions_.end());
    }
  }
  if (removed && removed->ssh) {
    removed->ssh->Disconnect();
  }
  if (was_p2p && terminate_remote && p2p_num > 0) {
    terminal_wire::Frame f;
    f.opcode = terminal_wire::Opcode::Close;
    f.term_num = p2p_num;
    SendP2pFrame(f);
  }
}

void TerminalSessionManager::CloseAll() {
  std::map<int32_t, std::shared_ptr<TabEntry>> all;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    all.swap(tabs_);
  }
  for (auto& [_, tab] : all) {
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
    {
      std::lock_guard<std::mutex> lock(mutex_);
      tnum = tab->info.remote_term_num;
    }
    if (tnum > 0) {
      terminal_wire::Frame f;
      f.opcode = terminal_wire::Opcode::DataIn;
      f.term_num = tnum;
      f.payload.assign(bytes.data(), bytes.size());
      SendP2pFrame(f);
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
    }
  } else {
    uint16_t tnum = 0;
    std::function<void(uint16_t, int32_t)> oob_cb;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      tnum = tab->info.remote_term_num;
      oob_cb = callbacks_.on_send_p2p_oob_signal;
    }
    if (tnum > 0) {
      if (oob_cb) {
        oob_cb(tnum, signal_code);
      } else {
        terminal_wire::Frame f;
        f.opcode = terminal_wire::Opcode::Signal;
        f.term_num = tnum;
        f.payload = terminal_wire::EncodeSignal(signal_code);
        SendP2pFrame(f);
      }
    }
  }
}

void TerminalSessionManager::ResizeTab(int32_t tab_id, int cols, int rows) {
  auto tab = FindTab(tab_id);
  if (!tab) return;
  cols = std::clamp(cols, 4, 1000);
  rows = std::clamp(rows, 4, 500);
  tab->vt->Resize(cols, rows);
  if (tab->info.track == TerminalTrackKind::Ssh) {
    if (tab->ssh) tab->ssh->Resize(cols, rows);
  } else {
    uint16_t tnum = 0;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      tnum = tab->info.remote_term_num;
    }
    if (tnum > 0) {
      terminal_wire::Frame f;
      f.opcode = terminal_wire::Opcode::Resize;
      f.term_num = tnum;
      f.payload = terminal_wire::EncodeResize(
          static_cast<uint16_t>(cols), static_cast<uint16_t>(rows));
      SendP2pFrame(f);
    }
  }
}

void TerminalSessionManager::ClearTab(int32_t tab_id) {
  auto tab = FindTab(tab_id);
  if (!tab) return;
  tab->vt->Reset();
  std::function<void(int32_t)> dirty_cb;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    dirty_cb = callbacks_.on_grid_dirty;
  }
  if (dirty_cb) dirty_cb(tab_id);
}

std::optional<VtGridSnapshot> TerminalSessionManager::SnapshotGrid(
    int32_t tab_id, int scroll_offset) const {
  auto tab = FindTab(tab_id);
  if (!tab) return std::nullopt;
  return tab->vt->Snapshot(scroll_offset);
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
    error_out = "Port forwarding requires an active SSH tab";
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
                                         std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = "SFTP requires an active SSH tab";
    return false;
  }
  return tab->ssh->SftpListDir(remote_path, entries_out, error_out);
}

bool TerminalSessionManager::SftpDownloadFile(
    int32_t tab_id, const std::string& remote_path, const std::string& local_path,
    std::function<void(const SftpTransferProgress&)> progress,
    std::atomic<bool>* cancel_flag, std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = "SFTP requires an active SSH tab";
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
    error_out = "SFTP requires an active SSH tab";
    return false;
  }
  return tab->ssh->SftpUploadFile(local_path, remote_path, std::move(progress), cancel_flag, error_out);
}

bool TerminalSessionManager::SftpMkdir(int32_t tab_id, const std::string& remote_path,
                                       std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = "SFTP requires an active SSH tab";
    return false;
  }
  return tab->ssh->SftpMkdir(remote_path, error_out);
}

bool TerminalSessionManager::SftpRename(int32_t tab_id, const std::string& old_path,
                                        const std::string& new_path, std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = "SFTP requires an active SSH tab";
    return false;
  }
  return tab->ssh->SftpRename(old_path, new_path, error_out);
}

bool TerminalSessionManager::SftpRemove(int32_t tab_id, const std::string& remote_path,
                                        bool is_dir, std::string& error_out) {
  auto tab = FindTab(tab_id);
  if (!tab || !tab->ssh) {
    error_out = "SFTP requires an active SSH tab";
    return false;
  }
  return tab->ssh->SftpRemove(remote_path, is_dir, error_out);
}

std::shared_ptr<TerminalSessionManager::TabEntry> TerminalSessionManager::FindTab(
    int32_t tab_id) const {
  std::lock_guard<std::mutex> lock(mutex_);
  auto it = tabs_.find(tab_id);
  return it != tabs_.end() ? it->second : nullptr;
}

std::shared_ptr<TerminalSessionManager::TabEntry> TerminalSessionManager::FindP2pTabByNum(
    uint16_t term_num) const {
  if (term_num == 0) return nullptr;
  std::lock_guard<std::mutex> lock(mutex_);
  for (const auto& [_, t] : tabs_) {
    if (t->info.track == TerminalTrackKind::P2p && t->info.remote_term_num == term_num) {
      return t;
    }
  }
  return nullptr;
}

std::shared_ptr<TerminalSessionManager::TabEntry> TerminalSessionManager::FindPendingP2pTab() const {
  std::lock_guard<std::mutex> lock(mutex_);
  for (const auto& [_, t] : tabs_) {
    if (t->info.track == TerminalTrackKind::P2p && t->info.remote_term_num == 0 &&
        t->info.state == TerminalTabState::Connecting) {
      return t;
    }
  }
  return nullptr;
}

}  // namespace crossdesk::ssh_term
