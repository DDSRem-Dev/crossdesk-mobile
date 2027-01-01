#include "ssh_terminal/c_api.h"

#include "ssh_terminal/terminal_session_manager.h"

#include <cstdlib>
#include <cstring>
#include <nlohmann/json.hpp>

using namespace crossdesk::ssh_term;
using nlohmann::json;

struct CdTermHandle {
  TerminalSessionManager mgr;
  std::mutex cb_mutex;
  TerminalManagerCallbacks cbs;
};

namespace {

std::string SafeDump(const json& j) {
  return j.dump(-1, ' ', false, json::error_handler_t::replace);
}

char* DupStr(const std::string& s) {
  char* out = static_cast<char*>(std::malloc(s.size() + 1));
  if (out) {
    std::memcpy(out, s.data(), s.size());
    out[s.size()] = '\0';
  }
  return out;
}

SshAuthKind ParseAuthKind(const json& j) {
  if (j.is_number_integer()) {
    int v = j.get<int>();
    if (v == 1) return SshAuthKind::PrivateKey;
    if (v == 2) return SshAuthKind::KeyboardInteractive;
    if (v == 3) return SshAuthKind::Agent;
    return SshAuthKind::Password;
  }
  if (j.is_string()) {
    const auto s = j.get<std::string>();
    if (s == "private_key" || s == "privateKey") return SshAuthKind::PrivateKey;
    if (s == "keyboard_interactive" || s == "2fa") return SshAuthKind::KeyboardInteractive;
    if (s == "agent" || s == "ssh_agent") return SshAuthKind::Agent;
  }
  return SshAuthKind::Password;
}

SshConnectConfig ConfigFromJson(const json& j) {
  SshConnectConfig cfg;
  cfg.host = j.value("host", std::string{});
  cfg.port = static_cast<uint16_t>(j.value("port", 22));
  cfg.username = j.value("username", std::string{});
  if (j.contains("authKind")) cfg.auth_kind = ParseAuthKind(j["authKind"]);
  else if (j.contains("auth_kind")) cfg.auth_kind = ParseAuthKind(j["auth_kind"]);
  cfg.password = j.value("password", std::string{});
  cfg.private_key_pem = j.value("privateKeyPem", j.value("private_key_pem", std::string{}));
  cfg.private_key_path = j.value("privateKeyPath", j.value("private_key_path", std::string{}));
  cfg.private_key_passphrase = j.value("privateKeyPassphrase", j.value("private_key_passphrase", std::string{}));
  cfg.expected_fingerprint_sha256 = j.value("expectedFingerprint", j.value("expected_fingerprint_sha256", std::string{}));
  cfg.accept_fingerprint_sha256 = j.value("acceptFingerprint", j.value("accept_fingerprint_sha256", std::string{}));
  cfg.preferred_shell = j.value("preferredShell", j.value("shell", std::string{"auto"}));
  cfg.startup_command = j.value("startupCommand", j.value("startup_command", std::string{}));
  cfg.cols = j.value("cols", 80);
  cfg.rows = j.value("rows", 24);
  cfg.connect_timeout_sec = j.value("connectTimeoutSec", 15);
  cfg.keepalive_sec = j.value("keepaliveSec", 20);

  if (j.contains("jumpHops") && j["jumpHops"].is_array()) {
    for (const auto& h : j["jumpHops"]) {
      if (!h.is_object()) continue;
      SshJumpHop hop;
      hop.host = h.value("host", std::string{});
      hop.port = static_cast<uint16_t>(h.value("port", 22));
      hop.username = h.value("username", std::string{});
      if (h.contains("authKind")) hop.auth_kind = ParseAuthKind(h["authKind"]);
      else if (h.contains("auth_kind")) hop.auth_kind = ParseAuthKind(h["auth_kind"]);
      hop.password = h.value("password", std::string{});
      hop.private_key_pem = h.value("privateKeyPem", h.value("private_key_pem", std::string{}));
      hop.private_key_path = h.value("privateKeyPath", h.value("private_key_path", std::string{}));
      hop.private_key_passphrase =
          h.value("privateKeyPassphrase", h.value("private_key_passphrase", std::string{}));
      hop.expected_fingerprint_sha256 =
          h.value("expectedFingerprint", h.value("expected_fingerprint_sha256", std::string{}));
      hop.accept_fingerprint_sha256 =
          h.value("acceptFingerprint", h.value("accept_fingerprint_sha256", std::string{}));
      if (!hop.host.empty()) cfg.jump_hops.push_back(std::move(hop));
    }
  }
  if (j.contains("portForwards") && j["portForwards"].is_array()) {
    for (const auto& f : j["portForwards"]) {
      if (!f.is_object()) continue;
      PortForwardRule r;
      r.id = f.value("id", std::string{});
      r.label = f.value("label", std::string{});
      r.local_host = f.value("localHost", std::string{"127.0.0.1"});
      r.local_port = static_cast<uint16_t>(f.value("localPort", 0));
      r.remote_host = f.value("remoteHost", std::string{"127.0.0.1"});
      r.remote_port = static_cast<uint16_t>(f.value("remotePort", 0));
      r.auto_start = f.value("autoStart", true);
      if (!r.id.empty() && r.local_port > 0 && r.remote_port > 0) {
        cfg.port_forwards.push_back(std::move(r));
      }
    }
  }
  return cfg;
}

json HostKeyPromptToJson(const SshHostKeyPrompt& p) {
  return json{
      {"isChanged", p.is_changed},
      {"jumpHopIndex", p.jump_hop_index},
      {"host", p.host},
      {"port", p.port},
      {"algorithm", p.algorithm},
      {"fingerprintSha256", p.fingerprint_sha256},
      {"expectedFingerprintSha256", p.expected_fingerprint_sha256},
  };
}

json AuthChallengeToJson(const SshAuthChallenge& c) {
  json prompts = json::array();
  for (const auto& p : c.prompts) {
    prompts.push_back({{"text", p.text}, {"echo", p.echo}});
  }
  return json{
      {"host", c.host},
      {"port", c.port},
      {"name", c.name},
      {"instruction", c.instruction},
      {"prompts", prompts},
  };
}

json TabInfoToJson(const TerminalTabInfo& t) {
  json j = {
      {"tabId", t.tab_id},
      {"track", t.track == TerminalTrackKind::P2p ? "p2p" : "ssh"},
      {"state", static_cast<int>(t.state)},
      {"title", t.title},
      {"dynamicTitle", t.dynamic_title},
      {"cwd", t.cwd},
      {"subtitle", t.subtitle},
      {"p2pDeviceId", t.p2p_device_id},
      {"remoteTermId", t.remote_term_id},
      {"remoteTermNum", t.remote_term_num},
      {"streamOffset", t.stream_offset},
      {"fingerprintSha256", t.fingerprint_sha256},
      {"algorithm", t.algorithm},
      {"lastError", t.last_error},
  };
  if (t.exit_code.has_value()) j["exitCode"] = *t.exit_code;
  if (t.host_key_prompt.has_value()) j["hostKeyPrompt"] = HostKeyPromptToJson(*t.host_key_prompt);
  if (t.auth_challenge.has_value()) j["authChallenge"] = AuthChallengeToJson(*t.auth_challenge);
  return j;
}

}  // namespace

extern "C" {

CdTermHandle* cd_term_create(void) { return new CdTermHandle(); }

void cd_term_destroy(CdTermHandle* h) { delete h; }

void cd_term_set_callbacks(CdTermHandle* h, void* user,
                           CdTermGridDirtyCb on_dirty,
                           CdTermTabUpdatedCb on_tab_updated,
                           CdTermClipboardCb on_clipboard,
                           CdTermBellCb on_bell,
                           CdTermSendP2pFrameCb on_send_p2p_frame,
                           CdTermSendP2pSignalCb on_send_p2p_signal) {
  if (!h) return;
  try {
    std::lock_guard<std::mutex> lock(h->cb_mutex);
    h->cbs.on_grid_dirty = on_dirty
                               ? std::function<void(int32_t)>(
                                     [user, on_dirty](int32_t tab_id) { on_dirty(user, tab_id); })
                               : nullptr;
    h->cbs.on_tab_updated = on_tab_updated
                                ? std::function<void(const TerminalTabInfo&)>(
                                      [user, on_tab_updated](const TerminalTabInfo& tab) {
                                        const std::string s = SafeDump(TabInfoToJson(tab));
                                        on_tab_updated(user, s.c_str());
                                      })
                                : nullptr;
    h->cbs.on_osc_clipboard =
        on_clipboard
            ? std::function<void(int32_t, const std::string&)>(
                  [user, on_clipboard](int32_t tab_id, const std::string& text) {
                    on_clipboard(user, tab_id, text.c_str());
                  })
            : nullptr;
    h->cbs.on_bell = on_bell ? std::function<void(int32_t)>(
                                   [user, on_bell](int32_t tab_id) { on_bell(user, tab_id); })
                             : nullptr;
    h->cbs.on_send_p2p_frame =
        on_send_p2p_frame
            ? std::function<void(const std::vector<char>&)>(
                  [user, on_send_p2p_frame](const std::vector<char>& frame) {
                    on_send_p2p_frame(user, frame.data(), frame.size());
                  })
            : nullptr;
    h->cbs.on_send_p2p_oob_signal =
        on_send_p2p_signal
            ? std::function<void(uint16_t, int32_t)>(
                  [user, on_send_p2p_signal](uint16_t term_num, int32_t sig) {
                    on_send_p2p_signal(user, term_num, sig);
                  })
            : nullptr;
    h->mgr.SetCallbacks(h->cbs);
  } catch (...) {
  }
}

void cd_term_set_p2p_device_callbacks(CdTermHandle* h, void* user,
                                      CdTermSendP2pFrameForDeviceCb on_send_p2p_frame_for_device,
                                      CdTermSendP2pSignalForDeviceCb on_send_p2p_signal_for_device,
                                      CdTermP2pListUpdatedCb on_p2p_list_updated) {
  if (!h) return;
  try {
    std::lock_guard<std::mutex> lock(h->cb_mutex);
    h->cbs.on_send_p2p_frame_for_device =
        on_send_p2p_frame_for_device
            ? std::function<void(const std::string&, const std::vector<char>&)>(
                  [user, on_send_p2p_frame_for_device](const std::string& device_id,
                                                       const std::vector<char>& frame) {
                    on_send_p2p_frame_for_device(user, device_id.c_str(), frame.data(),
                                                 frame.size());
                  })
            : nullptr;
    h->cbs.on_send_p2p_oob_signal_for_device =
        on_send_p2p_signal_for_device
            ? std::function<void(const std::string&, uint16_t, int32_t)>(
                  [user, on_send_p2p_signal_for_device](const std::string& device_id,
                                                        uint16_t term_num, int32_t sig) {
                    on_send_p2p_signal_for_device(user, device_id.c_str(), term_num, sig);
                  })
            : nullptr;
    h->cbs.on_p2p_list_updated =
        on_p2p_list_updated
            ? std::function<void(const std::string&)>(
                  [user, on_p2p_list_updated](const std::string& device_id) {
                    on_p2p_list_updated(user, device_id.c_str());
                  })
            : nullptr;
    h->mgr.SetCallbacks(h->cbs);
  } catch (...) {
  }
}

int32_t cd_term_open_ssh_json(CdTermHandle* h, const char* title, const char* config_json) {
  if (!h || !config_json) return 0;
  try {
    const auto j = json::parse(config_json);
    return h->mgr.OpenSshTab(title ? title : "", ConfigFromJson(j));
  } catch (...) {
    return 0;
  }
}

int cd_term_reconnect_ssh(CdTermHandle* h, int32_t tab_id, const char* accept_fingerprint) {
  if (!h) return 0;
  return h->mgr.ReconnectSshTab(tab_id, accept_fingerprint ? accept_fingerprint : "") ? 1 : 0;
}

int cd_term_submit_auth_challenge_json(CdTermHandle* h, int32_t tab_id, const char* answers_json) {
  if (!h || !answers_json) return 0;
  try {
    const auto j = json::parse(answers_json);
    if (!j.is_array()) return 0;
    std::vector<std::string> answers;
    for (const auto& item : j) {
      answers.push_back(item.is_string() ? item.get<std::string>() : std::string{});
    }
    return h->mgr.SubmitAuthChallenge(tab_id, std::move(answers)) ? 1 : 0;
  } catch (...) {
    return 0;
  }
}

int cd_term_cancel_auth_challenge(CdTermHandle* h, int32_t tab_id) {
  if (!h) return 0;
  return h->mgr.CancelAuthChallenge(tab_id) ? 1 : 0;
}

int32_t cd_term_open_p2p(CdTermHandle* h, const char* title, const char* shell,
                         const char* cwd, int32_t cols, int32_t rows, int persistent) {
  return cd_term_open_p2p_for_device(h, "", title, shell, cwd, cols, rows, persistent);
}

int32_t cd_term_open_p2p_for_device(CdTermHandle* h, const char* device_id,
                                    const char* title, const char* shell,
                                    const char* cwd, int32_t cols, int32_t rows, int persistent) {
  if (!h) return 0;
  try {
    return h->mgr.OpenP2pTab(title ? title : "", shell ? shell : "", cwd ? cwd : "",
                             cols, rows, persistent != 0, device_id ? device_id : "");
  } catch (...) {
    return 0;
  }
}

int32_t cd_term_attach_p2p(CdTermHandle* h, const char* remote_term_id, uint16_t remote_term_num,
                           const char* title, uint64_t known_offset, int32_t cols, int32_t rows) {
  return cd_term_attach_p2p_for_device(h, "", remote_term_id, remote_term_num, title,
                                       known_offset, cols, rows);
}

int32_t cd_term_attach_p2p_for_device(CdTermHandle* h, const char* device_id,
                                      const char* remote_term_id, uint16_t remote_term_num,
                                      const char* title, uint64_t known_offset,
                                      int32_t cols, int32_t rows) {
  if (!h) return 0;
  try {
    return h->mgr.AttachP2pTab(remote_term_id ? remote_term_id : "", remote_term_num,
                               title ? title : "", known_offset, cols, rows,
                               device_id ? device_id : "");
  } catch (...) {
    return 0;
  }
}

void cd_term_request_p2p_list(CdTermHandle* h) {
  cd_term_request_p2p_list_for_device(h, "");
}

void cd_term_request_p2p_list_for_device(CdTermHandle* h, const char* device_id) {
  if (!h) return;
  try {
    h->mgr.RequestP2pSessionList(device_id ? device_id : "");
  } catch (...) {
  }
}

void cd_term_terminate_p2p_session(CdTermHandle* h, uint16_t remote_term_num) {
  cd_term_terminate_p2p_session_for_device(h, "", remote_term_num);
}

void cd_term_terminate_p2p_session_for_device(CdTermHandle* h, const char* device_id,
                                              uint16_t remote_term_num) {
  if (!h) return;
  try {
    h->mgr.TerminateRemoteP2pSession(remote_term_num, device_id ? device_id : "");
  } catch (...) {
  }
}

void cd_term_handle_p2p_frame(CdTermHandle* h, const char* data, size_t len) {
  cd_term_handle_p2p_frame_for_device(h, "", data, len);
}

void cd_term_handle_p2p_frame_for_device(CdTermHandle* h, const char* device_id,
                                         const char* data, size_t len) {
  if (!h || !data || len == 0) return;
  try {
    h->mgr.HandleInboundP2pFrame(data, len, device_id ? device_id : "");
  } catch (...) {
  }
}

void cd_term_mark_p2p_disconnected(CdTermHandle* h, const char* device_id, const char* reason) {
  if (!h) return;
  try {
    h->mgr.MarkP2pDeviceDisconnected(device_id ? device_id : "", reason ? reason : "");
  } catch (...) {
  }
}

void cd_term_probe_ssh_alive(CdTermHandle* h) {
  if (!h) return;
  try {
    h->mgr.ProbeSshAlive();
  } catch (...) {
  }
}

char* cd_term_copy_p2p_sessions_json(CdTermHandle* h) {
  return cd_term_copy_p2p_sessions_json_for_device(h, "");
}

char* cd_term_copy_p2p_sessions_json_for_device(CdTermHandle* h, const char* device_id) {
  if (!h) return DupStr("[]");
  try {
    json arr = json::array();
    for (const auto& s : h->mgr.RemoteP2pSessions(device_id ? device_id : "")) {
      json item = {
          {"termId", s.term_id},
          {"termNum", s.term_num},
          {"title", s.title},
          {"dynamicTitle", s.dynamic_title},
          {"cwd", s.cwd},
          {"shell", s.shell},
          {"cols", s.cols},
          {"rows", s.rows},
          {"state", s.state},
          {"persistent", s.persistent},
          {"streamOffset", s.stream_offset},
      };
      if (s.exit_code.has_value()) item["exitCode"] = *s.exit_code;
      arr.push_back(std::move(item));
    }
    return DupStr(SafeDump(arr));
  } catch (...) {
    return DupStr("[]");
  }
}

void cd_term_close_tab(CdTermHandle* h, int32_t tab_id, int terminate_remote) {
  if (!h) return;
  try {
    h->mgr.CloseTab(tab_id, terminate_remote != 0);
  } catch (...) {
  }
}

char* cd_term_copy_tabs_json(CdTermHandle* h) {
  if (!h) return DupStr("[]");
  try {
    json arr = json::array();
    for (const auto& t : h->mgr.ListTabs()) arr.push_back(TabInfoToJson(t));
    return DupStr(SafeDump(arr));
  } catch (...) {
    return DupStr("[]");
  }
}

void cd_term_send_text(CdTermHandle* h, int32_t tab_id, const char* utf8, uint32_t mods) {
  if (h && utf8) h->mgr.SendText(tab_id, utf8, mods);
}

void cd_term_send_raw(CdTermHandle* h, int32_t tab_id, const char* data, size_t len) {
  if (h && data && len > 0) h->mgr.SendRaw(tab_id, std::string_view(data, len));
}

void cd_term_send_special_key(CdTermHandle* h, int32_t tab_id, int32_t special_key, uint32_t mods) {
  if (h) h->mgr.SendSpecialKey(tab_id, static_cast<SpecialKey>(special_key), mods);
}

void cd_term_paste_text(CdTermHandle* h, int32_t tab_id, const char* utf8) {
  if (h && utf8) h->mgr.PasteText(tab_id, utf8);
}

void cd_term_send_signal(CdTermHandle* h, int32_t tab_id, int32_t signal_code) {
  if (h) h->mgr.SendSignal(tab_id, signal_code);
}

void cd_term_resize(CdTermHandle* h, int32_t tab_id, int32_t cols, int32_t rows) {
  if (h) h->mgr.ResizeTab(tab_id, cols, rows);
}

void cd_term_clear(CdTermHandle* h, int32_t tab_id) {
  if (h) h->mgr.ClearTab(tab_id);
}

int cd_term_send_mouse_event(CdTermHandle* h, int32_t tab_id, int32_t row, int32_t col,
                             int32_t button, int pressed, uint32_t mods) {
  if (!h) return 0;
  try {
    return h->mgr.SendMouseEvent(tab_id, row, col, button, pressed != 0, mods) ? 1 : 0;
  } catch (...) {
    return 0;
  }
}

int cd_term_send_mouse_move(CdTermHandle* h, int32_t tab_id, int32_t row, int32_t col,
                            uint32_t mods) {
  if (!h) return 0;
  try {
    return h->mgr.SendMouseMove(tab_id, row, col, mods) ? 1 : 0;
  } catch (...) {
    return 0;
  }
}

int cd_term_send_focus(CdTermHandle* h, int32_t tab_id, int focused) {
  if (!h) return 0;
  try {
    return h->mgr.SendFocus(tab_id, focused != 0) ? 1 : 0;
  } catch (...) {
    return 0;
  }
}

int32_t cd_term_copy_packed_grid(CdTermHandle* h, int32_t tab_id, int32_t scroll_offset,
                                 CdTermGridHeader* header_out,
                                 CdTermPackedCell* cells_out, int32_t max_cells) {
  return cd_term_copy_packed_grid_ex(h, tab_id, scroll_offset, 0, header_out, cells_out, max_cells);
}

int32_t cd_term_copy_packed_grid_ex(CdTermHandle* h, int32_t tab_id, int32_t scroll_offset,
                                    int light_theme,
                                    CdTermGridHeader* header_out,
                                    CdTermPackedCell* cells_out, int32_t max_cells) {
  if (!h) return 0;
  try {
    const auto snap = h->mgr.SnapshotGrid(tab_id, scroll_offset, light_theme != 0);
    if (!snap) return 0;
    if (header_out) {
      header_out->cols = snap->cols;
      header_out->rows = snap->rows;
      header_out->cursor_row = snap->cursor_row;
      header_out->cursor_col = snap->cursor_col;
      header_out->cursor_visible = snap->cursor_visible ? 1 : 0;
      header_out->cursor_shape = snap->cursor_shape;
      header_out->alt_screen = snap->alt_screen ? 1 : 0;
      header_out->bracketed_paste = snap->bracketed_paste ? 1 : 0;
      header_out->scrollback_lines = snap->scrollback_lines;
      header_out->scroll_offset = snap->scroll_offset;
      header_out->revision = snap->revision;
      header_out->mouse_mode = snap->mouse_mode;
    }
    const int32_t total = static_cast<int32_t>(snap->cells.size());
    if (!cells_out) return total;
    if (max_cells <= 0) return 0;
    const int32_t count = std::min(total, max_cells);
    for (int32_t i = 0; i < count; ++i) {
      const auto& src = snap->cells[static_cast<std::size_t>(i)];
      cells_out[i].codepoint = src.codepoint;
      cells_out[i].fg_argb = src.fg_argb;
      cells_out[i].bg_argb = src.bg_argb;
      cells_out[i].attrs = src.attrs;
      cells_out[i].width = src.width;
      cells_out[i].reserved = 0;
    }
    return count;
  } catch (...) {
    return 0;
  }
}

char* cd_term_extract_text(CdTermHandle* h, int32_t tab_id, int32_t scroll_offset,
                           int32_t start_row, int32_t start_col,
                           int32_t end_row, int32_t end_col) {
  if (!h) return DupStr("");
  try {
    return DupStr(h->mgr.ExtractText(tab_id, scroll_offset, start_row, start_col, end_row, end_col));
  } catch (...) {
    return DupStr("");
  }
}

char* cd_term_add_port_forward_json(CdTermHandle* h, int32_t tab_id, const char* rule_json) {
  if (!h || !rule_json) return DupStr("{\"ok\":false,\"error\":\"Invalid arguments\"}");
  try {
    const auto j = json::parse(rule_json);
    PortForwardRule r;
    r.id = j.value("id", std::string{});
    r.label = j.value("label", std::string{});
    r.local_host = j.value("localHost", std::string{"127.0.0.1"});
    r.local_port = static_cast<uint16_t>(j.value("localPort", 0));
    r.remote_host = j.value("remoteHost", std::string{"127.0.0.1"});
    r.remote_port = static_cast<uint16_t>(j.value("remotePort", 0));
    r.auto_start = j.value("autoStart", true);
    std::string err;
    const bool ok = h->mgr.AddPortForward(tab_id, r, err);
    return DupStr(SafeDump(json{{"ok", ok}, {"error", err}}));
  } catch (const std::exception& e) {
    return DupStr(SafeDump(json{{"ok", false}, {"error", e.what()}}));
  } catch (...) {
    return DupStr("{\"ok\":false,\"error\":\"Unknown error\"}");
  }
}

int cd_term_remove_port_forward(CdTermHandle* h, int32_t tab_id, const char* rule_id) {
  if (!h || !rule_id) return 0;
  try {
    return h->mgr.RemovePortForward(tab_id, rule_id) ? 1 : 0;
  } catch (...) {
    return 0;
  }
}

char* cd_term_copy_port_forwards_json(CdTermHandle* h, int32_t tab_id) {
  if (!h) return DupStr("[]");
  try {
    json arr = json::array();
    for (const auto& s : h->mgr.ListPortForwards(tab_id)) {
      arr.push_back({
          {"ruleId", s.rule_id},
          {"label", s.label},
          {"localHost", s.local_host},
          {"localPort", s.local_port},
          {"remoteHost", s.remote_host},
          {"remotePort", s.remote_port},
          {"listening", s.listening},
          {"activeConnections", s.active_connections},
          {"bytesTx", s.bytes_tx},
          {"bytesRx", s.bytes_rx},
          {"error", s.error},
      });
    }
    return DupStr(SafeDump(arr));
  } catch (...) {
    return DupStr("[]");
  }
}

char* cd_term_sftp_list_json(CdTermHandle* h, int32_t tab_id, const char* remote_path) {
  if (!h) return DupStr("{\"ok\":false,\"error\":\"No handle\",\"resolvedPath\":\"\",\"entries\":[]}");
  try {
    std::vector<SftpEntry> entries;
    std::string resolved_path;
    std::string err;
    const bool ok =
        h->mgr.SftpListDir(tab_id, remote_path ? remote_path : "", entries, resolved_path, err);
    json arr = json::array();
    for (const auto& e : entries) {
      arr.push_back({
          {"name", e.name},
          {"path", e.path},
          {"isDir", e.is_dir},
          {"isSymlink", e.is_symlink},
          {"linkTarget", e.link_target},
          {"size", e.size},
          {"mtime", e.mtime},
          {"permissions", e.permissions},
      });
    }
    return DupStr(SafeDump(
        json{{"ok", ok}, {"error", err}, {"resolvedPath", resolved_path}, {"entries", arr}}));
  } catch (...) {
    return DupStr("{\"ok\":false,\"error\":\"SFTP list failed\",\"resolvedPath\":\"\",\"entries\":[]}");
  }
}

char* cd_term_sftp_download_json(CdTermHandle* h, int32_t tab_id,
                                 const char* remote_path, const char* local_path) {
  if (!h || !remote_path || !local_path) {
    return DupStr("{\"ok\":false,\"error\":\"Invalid arguments\"}");
  }
  try {
    std::string err;
    const bool ok = h->mgr.SftpDownloadFile(tab_id, remote_path, local_path, nullptr, nullptr, err);
    return DupStr(SafeDump(json{{"ok", ok}, {"error", err}}));
  } catch (...) {
    return DupStr("{\"ok\":false,\"error\":\"SFTP download failed\"}");
  }
}

char* cd_term_sftp_upload_json(CdTermHandle* h, int32_t tab_id,
                               const char* local_path, const char* remote_path) {
  if (!h || !local_path || !remote_path) {
    return DupStr("{\"ok\":false,\"error\":\"Invalid arguments\"}");
  }
  try {
    std::string err;
    const bool ok = h->mgr.SftpUploadFile(tab_id, local_path, remote_path, nullptr, nullptr, err);
    return DupStr(SafeDump(json{{"ok", ok}, {"error", err}}));
  } catch (...) {
    return DupStr("{\"ok\":false,\"error\":\"SFTP upload failed\"}");
  }
}

int32_t cd_term_sftp_begin_transfer(CdTermHandle* h) {
  if (!h) return 0;
  try {
    auto tr = h->mgr.BeginTrackedTransfer();
    return tr ? tr->transfer_id : 0;
  } catch (...) {
    return 0;
  }
}

char* cd_term_sftp_download_tracked_json(CdTermHandle* h, int32_t tab_id, int32_t transfer_id,
                                         const char* remote_path, const char* local_path) {
  if (!h || !remote_path || !local_path) {
    if (h && transfer_id > 0) h->mgr.FinishTrackedTransfer(transfer_id);
    return DupStr("{\"ok\":false,\"error\":\"Invalid arguments\"}");
  }
  try {
    auto active = transfer_id > 0 ? h->mgr.FindTrackedTransfer(transfer_id) : nullptr;
    if (!active) active = h->mgr.BeginTrackedTransfer();
    const int32_t tid = active->transfer_id;
    std::string err;
    const bool ok = h->mgr.SftpDownloadFile(
        tab_id, remote_path, local_path,
        [active](const SftpTransferProgress& p) {
          active->transferred.store(p.transferred);
          active->total.store(p.total);
        },
        &active->cancel_flag, err);
    h->mgr.FinishTrackedTransfer(tid);
    return DupStr(SafeDump(json{{"ok", ok}, {"error", err}, {"transferId", tid}}));
  } catch (...) {
    if (transfer_id > 0) h->mgr.FinishTrackedTransfer(transfer_id);
    return DupStr("{\"ok\":false,\"error\":\"SFTP download failed\"}");
  }
}

char* cd_term_sftp_upload_tracked_json(CdTermHandle* h, int32_t tab_id, int32_t transfer_id,
                                       const char* local_path, const char* remote_path) {
  if (!h || !local_path || !remote_path) {
    if (h && transfer_id > 0) h->mgr.FinishTrackedTransfer(transfer_id);
    return DupStr("{\"ok\":false,\"error\":\"Invalid arguments\"}");
  }
  try {
    auto active = transfer_id > 0 ? h->mgr.FindTrackedTransfer(transfer_id) : nullptr;
    if (!active) active = h->mgr.BeginTrackedTransfer();
    const int32_t tid = active->transfer_id;
    std::string err;
    const bool ok = h->mgr.SftpUploadFile(
        tab_id, local_path, remote_path,
        [active](const SftpTransferProgress& p) {
          active->transferred.store(p.transferred);
          active->total.store(p.total);
        },
        &active->cancel_flag, err);
    h->mgr.FinishTrackedTransfer(tid);
    return DupStr(SafeDump(json{{"ok", ok}, {"error", err}, {"transferId", tid}}));
  } catch (...) {
    if (transfer_id > 0) h->mgr.FinishTrackedTransfer(transfer_id);
    return DupStr("{\"ok\":false,\"error\":\"SFTP upload failed\"}");
  }
}

char* cd_term_sftp_transfer_progress_json(CdTermHandle* h, int32_t transfer_id) {
  if (!h) return DupStr("{\"active\":false,\"transferred\":0,\"total\":0}");
  try {
    auto p = h->mgr.GetTrackedTransferProgress(transfer_id);
    if (!p) return DupStr("{\"active\":false,\"transferred\":0,\"total\":0}");
    return DupStr(SafeDump(
        json{{"active", true}, {"transferred", p->transferred}, {"total", p->total}}));
  } catch (...) {
    return DupStr("{\"active\":false,\"transferred\":0,\"total\":0}");
  }
}

int cd_term_sftp_cancel_transfer(CdTermHandle* h, int32_t transfer_id) {
  if (!h) return 0;
  try {
    return h->mgr.CancelTrackedTransfer(transfer_id) ? 1 : 0;
  } catch (...) {
    return 0;
  }
}

char* cd_term_sftp_mkdir_json(CdTermHandle* h, int32_t tab_id, const char* remote_path) {
  if (!h || !remote_path) return DupStr("{\"ok\":false,\"error\":\"Invalid arguments\"}");
  try {
    std::string err;
    const bool ok = h->mgr.SftpMkdir(tab_id, remote_path, err);
    return DupStr(SafeDump(json{{"ok", ok}, {"error", err}}));
  } catch (...) {
    return DupStr("{\"ok\":false,\"error\":\"SFTP mkdir failed\"}");
  }
}

char* cd_term_sftp_rename_json(CdTermHandle* h, int32_t tab_id,
                               const char* old_path, const char* new_path) {
  if (!h || !old_path || !new_path) return DupStr("{\"ok\":false,\"error\":\"Invalid arguments\"}");
  try {
    std::string err;
    const bool ok = h->mgr.SftpRename(tab_id, old_path, new_path, err);
    return DupStr(SafeDump(json{{"ok", ok}, {"error", err}}));
  } catch (...) {
    return DupStr("{\"ok\":false,\"error\":\"SFTP rename failed\"}");
  }
}

char* cd_term_sftp_remove_json(CdTermHandle* h, int32_t tab_id,
                               const char* remote_path, int is_dir) {
  if (!h || !remote_path) return DupStr("{\"ok\":false,\"error\":\"Invalid arguments\"}");
  try {
    std::string err;
    const bool ok = h->mgr.SftpRemove(tab_id, remote_path, is_dir != 0, err);
    return DupStr(SafeDump(json{{"ok", ok}, {"error", err}}));
  } catch (...) {
    return DupStr("{\"ok\":false,\"error\":\"SFTP remove failed\"}");
  }
}

char* cd_term_test_ssh_json(const char* config_json) {
  if (!config_json) return DupStr("{\"ok\":false,\"error\":\"Invalid config\"}");
  try {
    const auto j = json::parse(config_json);
    const auto res = SshTransport::TestConnection(ConfigFromJson(j));
    json out = {
        {"ok", res.ok},
        {"latencyMs", res.latency_ms},
        {"algorithm", res.algorithm},
        {"fingerprintSha256", res.fingerprint_sha256},
        {"error", res.error},
    };
    if (res.host_key_prompt.has_value()) {
      out["hostKeyPrompt"] = HostKeyPromptToJson(*res.host_key_prompt);
    }
    return DupStr(SafeDump(out));
  } catch (const std::exception& e) {
    return DupStr(SafeDump(json{{"ok", false}, {"error", e.what()}}));
  } catch (...) {
    return DupStr("{\"ok\":false,\"error\":\"SSH test failed\"}");
  }
}

char* cd_term_parse_quick_target_json(const char* raw_input) {
  if (!raw_input) return DupStr("{\"ok\":false}");
  try {
    const auto parsed = ParseSshQuickTarget(raw_input);
    if (!parsed) return DupStr("{\"ok\":false}");
    return DupStr(SafeDump(json{
        {"ok", true},
        {"username", parsed->username},
        {"host", parsed->host},
        {"port", parsed->port},
        {"identityFile", parsed->identity_file},
    }));
  } catch (...) {
    return DupStr("{\"ok\":false}");
  }
}

void cd_term_set_translator(void* user, CdTermTranslateCb cb) {
  if (!cb) {
    SetMessageTranslator({});
    return;
  }
  SetMessageTranslator([user, cb](const std::string& key) -> std::string {
    char buf[1024];
    const size_t n = cb(user, key.c_str(), buf, sizeof(buf));
    if (n == 0) return key;
    return std::string(buf, std::min(n, sizeof(buf) - 1));
  });
}

void cd_term_free_string(char* str) { std::free(str); }

}  // extern "C"
