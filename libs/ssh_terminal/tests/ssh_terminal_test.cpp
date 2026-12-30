#include "host_pty/host_pty_manager.h"
#include "ssh_terminal/c_api.h"
#include "ssh_terminal/ssh_transport.h"
#include "ssh_terminal/terminal_session_manager.h"
#include "ssh_terminal/vt_engine.h"

#include <remote_action.h>
#include <stream_names.h>
#include <terminal_protocol.h>

#include <chrono>
#include <cstdlib>
#include <iostream>
#include <string>
#include <thread>
#include <vector>

using namespace crossdesk;
using namespace crossdesk::ssh_term;
using namespace crossdesk::terminal_wire;

namespace {

int g_failures = 0;

void Check(bool cond, const char* msg) {
  if (!cond) {
    std::cerr << "[FAIL] " << msg << "\n";
    ++g_failures;
  }
}

void TestWireAndProtocol() {
  Check(std::string(kTerminalStream) == "terminal", "kTerminalStream name");

  // RemoteAction backwards-compatible supports_remote_terminal + OOB terminal_signal
  RemoteAction host = MakeHostInformation("DevBox", {}, false, "1.7.13", HostPlatform::MacOS);
  host.i.supports_remote_terminal = true;
  const std::string host_json = host.to_json();
  FreeRemoteAction(host);
  RemoteAction decoded_host{};
  Check(decoded_host.from_json(host_json), "HostInfo decode");
  Check(decoded_host.i.supports_remote_terminal, "supports_remote_terminal preserved");
  FreeRemoteAction(decoded_host);

  RemoteAction sig{};
  sig.type = ControlType::terminal_signal;
  sig.terminal_signal.term_num = 7;
  sig.terminal_signal.signal_code = 2;
  const std::string sig_json = sig.to_json();
  RemoteAction decoded_sig{};
  Check(decoded_sig.from_json(sig_json), "terminal_signal decode");
  Check(decoded_sig.type == ControlType::terminal_signal &&
            decoded_sig.terminal_signal.term_num == 7 &&
            decoded_sig.terminal_signal.signal_code == 2,
        "terminal_signal round-trip");

  // Binary terminal frames
  Frame f;
  f.opcode = Opcode::DataOut;
  f.term_num = 42;
  f.stream_offset = 123456789ULL;
  f.payload = "hello \x1b[38;2;56;189;248mcyan\x1b[0m\r\n";
  const auto enc = EncodeFrame(f);
  Check(!enc.empty(), "EncodeFrame non-empty");
  const auto dec = DecodeFrame(enc.data(), enc.size());
  Check(dec.has_value(), "DecodeFrame succeeds");
  Check(dec && dec->opcode == Opcode::DataOut && dec->term_num == 42 &&
            dec->stream_offset == 123456789ULL && dec->payload == f.payload,
        "DecodeFrame payload exact match");

  // HydrateAck raw binary payload round-trip
  HydrateAck hack;
  hack.ok = true;
  hack.hydrate_mode = "vt_snapshot";
  hack.summary.term_id = "term-9";
  hack.summary.term_num = 9;
  hack.summary.cols = 120;
  hack.summary.rows = 40;
  hack.data = std::string("\x1b[2J\x00\x01\x02raw", 11);
  const auto hp = EncodeHydrateAck(hack);
  const auto hdec = DecodeHydrateAck(hp);
  Check(hdec.has_value() && hdec->ok && hdec->hydrate_mode == "vt_snapshot" &&
            hdec->summary.term_id == "term-9" && hdec->data == hack.data,
        "HydrateAck raw binary round-trip");

  // P0 regression: 32-bit unsigned integer overflow in DecodeHydrateAck (meta_len = 0xFFFFFFFD)
  {
    std::string malicious("\xFF\xFF\xFF\xFD" "abcd", 8);
    Check(!DecodeHydrateAck(malicious).has_value(),
          "DecodeHydrateAck rejects 0xFFFFFFFD meta_len overflow");
  }

  // P0 regression: invalid UTF-8 bytes in OpenAck never throw from nlohmann::json::dump()
  {
    OpenAck bad_utf8;
    bad_utf8.ok = false;
    bad_utf8.error = std::string("bad \xFF\xFE utf8", 11);
    const std::string encoded_bad = EncodeOpenAck(bad_utf8);
    Check(!encoded_bad.empty(), "EncodeOpenAck handles invalid UTF-8 via replace without throwing");
  }
}

void TestVtEngine() {
  VtEngine vt(40, 10);
  std::string osc_clip;
  std::string last_title;
  bool rang_bell = false;
  vt.SetCallbacks(
      nullptr,
      [&](std::string_view c) { osc_clip.assign(c.data(), c.size()); },
      [&](std::string_view t) { last_title.assign(t.data(), t.size()); },
      [&]() { rang_bell = true; });

  // TrueColor + CJK wide characters + OSC title + OSC 52 clipboard + bracketed paste + bell
  vt.Feed("\x1b]2;CrossDesk-SSH\x07");
  vt.Feed("\x1b]52;c;SGVsbG8gU1NI\x07");  // "Hello SSH"
  vt.Feed("\x1b[?2004h");
  vt.Feed("\x07");
  vt.Feed("\x1b[38;2;56;189;248mHi \xe4\xbd\xa0\xe5\xa5\xbd\x1b[0m\r\n");

  Check(last_title == "CrossDesk-SSH", "OSC 2 window title");
  Check(osc_clip == "Hello SSH", "OSC 52 clipboard decoded");
  Check(rang_bell, "Bell callback fired");
  Check(vt.BracketedPaste(), "Bracketed paste mode (?2004h) tracked");
  Check(vt.WrapPaste("ls -la") == "\x1b[200~ls -la\x1b[201~", "WrapPaste emits bracketed markers");
  Check(vt.WrapPaste("safe\x1b[201~evil") == "\x1b[200~safeevil\x1b[201~",
        "WrapPaste strips embedded bracketed-paste breakout sequence");

  // Multi-param private modes (?1;2004h) & OSC 7 CWD tracking
  std::string last_cwd;
  vt.SetCwdCallback([&](std::string_view d) { last_cwd.assign(d.data(), d.size()); });
  vt.Feed("\x1b[?1;2004l");
  Check(!vt.BracketedPaste(), "Combined CSI ?1;2004l disables bracketed paste");
  vt.Feed("\x1b[?1;2004h");
  Check(vt.BracketedPaste(), "Combined CSI ?1;2004h enables bracketed paste");
  vt.Feed("\x1b]7;file://devbox/home/rem/my%20proj\x07");
  Check(last_cwd == "/home/rem/my proj" && vt.Cwd() == "/home/rem/my proj",
        "OSC 7 CWD decoded cleanly");

  // Light vs Dark ANSI-16 contrast resolution (including dark explicit bg in Light Mode)
  VtEngine color_vt(30, 5);
  color_vt.Feed("\x1b[97mBRIGHT\x1b[0m \x1b[97;44mTUI\x1b[0m\r\n");
  for (int i = 0; i < 8; ++i) color_vt.Feed("row-" + std::to_string(i) + "\r\n");
  const auto dark_s = color_vt.Snapshot(color_vt.ScrollbackCount(), false);
  const auto light_s = color_vt.Snapshot(color_vt.ScrollbackCount(), true);
  Check(dark_s.cells[0].fg_argb == 0xFFF8FAFCu, "Dark canvas keeps bright white ANSI-15");
  Check(light_s.cells[0].fg_argb == 0xFF334155u, "Light canvas remaps ANSI-15 on default bg to dark slate");
  Check(light_s.cells[7].fg_argb == 0xFFF8FAFCu && light_s.cells[7].bg_argb != 0xFFF8FAFCu,
        "Light canvas keeps light ink on explicit dark ANSI background (htop/tmux/vim readability)");
  // Resize taller -> pops lines from scrollback via OnSbPopLine; default fg/bg must NOT become #000000
  color_vt.Resize(30, 12);
  const auto popped = color_vt.Snapshot(0, false);
  Check(popped.cells[0].fg_argb != 0xFF000000u && popped.cells[0].bg_argb != 0xFF000000u,
        "OnSbPopLine preserves colors instead of zeroing to black-on-black");

  // P0 regression: CJK wide character reflow split + sb_popline must NEVER infinite loop!
  {
    VtEngine cjk_vt(10, 4);
    for (int i = 0; i < 12; ++i) {
      cjk_vt.Feed("A\xe4\xb8\xad\xe6\x96\x87\xe6\xb5\x8b\xe8\xaf\x95\xe5\xad\x97\xe7\xac\xa6\r\n");
    }
    // Shrink width so CJK pairs sit right on odd column boundaries, push into scrollback,
    // then expand height & width to trigger sb_popline reflow!
    cjk_vt.Resize(7, 3);
    cjk_vt.Resize(5, 2);
    cjk_vt.Resize(9, 12);
    cjk_vt.Resize(16, 20);
    const auto after_reflow = cjk_vt.Snapshot(0, false);
    Check(after_reflow.cols == 16 && after_reflow.rows == 20,
          "CJK wide-char reflow + sb_popline finishes cleanly without hang");
  }

  const auto snap = vt.Snapshot(0);
  Check(snap.cols == 40 && snap.rows == 10, "Grid dimensions");
  Check(snap.cells[0].utf8 == "H" && snap.cells[0].fg_argb == 0xFF38BDF8, "TrueColor foreground cell");
  Check(snap.cells[3].width == 2 && snap.cells[3].utf8 == "\xe4\xbd\xa0", "Wide CJK cell width=2");
  Check(vt.ExtractText(0, 0, 0, 0, 7) == "Hi \xe4\xbd\xa0\xe5\xa5\xbd", "ExtractText CJK");

  // Push >10 lines to verify scrollback
  for (int i = 0; i < 20; ++i) {
    vt.Feed("line-" + std::to_string(i) + "\r\n");
  }
  Check(vt.ScrollbackCount() > 5, "Scrollback lines accumulated");

  // POSIX mode (Decision 4A): CSI 2 J & CSI H + CSI 0 J must NOT pollute scrollback
  {
    VtEngine posix_vt(40, 6);
    Check(!posix_vt.ConPtyMode(), "Default VtEngine starts in POSIX mode");
    posix_vt.Feed("posix-1\r\nposix-2\r\nposix-3");
    posix_vt.Feed("\x1b[H\x1b[0Jrewritten");
    Check(posix_vt.ScrollbackCount() == 0, "POSIX CSI H + CSI 0 J does not pollute scrollback");
    posix_vt.Feed("\x1b[3J\x1b[2J\x1b[Hclean");
    Check(posix_vt.ScrollbackCount() == 0, "POSIX clear (CSI 3J + 2J) leaves scrollback empty");
  }

  // Windows ConPTY mode (Decision 4A): CSI 2 J preserves non-blank rows when not after CSI 3 J
  {
    VtEngine conpty_vt(40, 6);
    conpty_vt.SetConPtyMode(true);
    conpty_vt.Feed("win-row-1\r\nwin-row-2\r\nwin-row-3\r\nwin-row-4");
    Check(conpty_vt.ScrollbackCount() == 0, "Before clear/scroll, rows fit on viewport");
    // 1. ConPTY CSI 2 J full-screen repaint preserves non-empty visible rows into scrollback
    conpty_vt.Feed("\x1b[2J\x1b[Hafter-2j-1\r\nafter-2j-2");
    Check(conpty_vt.ScrollbackCount() == 4, "ConPTY CSI 2 J pushes non-blank primary rows into scrollback");
    // 2. ConPTY CSI N S with N >= rows pushes non-empty rows instead of dropping them
    conpty_vt.Feed("\x1b[10S");
    Check(conpty_vt.ScrollbackCount() == 6, "CSI N S (N >= rows) preserves visible rows in scrollback");
    // 3. ConPTY spurious CSI 3 J right after Resize (e.g., mobile keyboard toggle) keeps scrollback
    conpty_vt.Resize(40, 10);
    conpty_vt.Feed("\x1b[2J\x1b[3J\x1b[Hprompt> ");
    Check(conpty_vt.ScrollbackCount() > 0, "Post-Resize ConPTY CSI 2J + 3J preserves scrollback");
    // 4. Explicit UI ClearScreen still clears scrollback
    conpty_vt.ClearScreen();
    Check(conpty_vt.ScrollbackCount() == 0, "Manual ClearScreen clears scrollback");
    // 5. Mouse wheel buttons 4/5 emit valid SGR mouse wheel sequences (64/65)
    std::string mouse_reply;
    conpty_vt.SetCallbacks([&](std::string_view r) { mouse_reply.append(r.data(), r.size()); },
                           nullptr, nullptr, nullptr);
    conpty_vt.Feed("\x1b[?1000;1006h");
    Check(conpty_vt.MouseMode() > 0, "DECSET 1000 enables VT mouse reporting");
    Check(conpty_vt.SendMouseEvent(2, 3, 4, true) && mouse_reply.find("\x1b[<64;4;3M") != std::string::npos,
          "Mouse wheel up (button 4) emits SGR <64;col;rowM");
    mouse_reply.clear();
    Check(conpty_vt.SendMouseEvent(2, 3, 5, true) && mouse_reply.find("\x1b[<65;4;3M") != std::string::npos,
          "Mouse wheel down (button 5) emits SGR <65;col;rowM");
  }

  // Alternate screen (?1049h) + mouse mode preservation during SerializeAnsiSnapshot
  vt.Feed("\x1b[?1049h\x1b[?1002;1006h\x1b[HALT_VIEW");
  Check(vt.AltScreen(), "Alt screen entered");
  const std::string ansi_snap = vt.SerializeAnsiSnapshot(50);
  VtEngine hydrated(40, 10);
  hydrated.Feed("PRIMARY_KEEP\r\n");
  hydrated.Feed(ansi_snap);
  Check(hydrated.AltScreen(), "Hydrated snapshot restores alt screen");
  Check(hydrated.MouseMode() > 0, "Hydrated snapshot restores mouse reporting mode");
  Check(hydrated.ExtractText(0, 0, 0, 0, 7) == "ALT_VIEW", "Hydrated snapshot preserves screen text");
  // Exiting alt screen must still show primary screen intact (not wiped by alt snapshot!)
  hydrated.Feed("\x1b[?1049l");
  Check(hydrated.ExtractText(0, 0, 0, 0, 11) == "PRIMARY_KEEP",
        "Alt-screen SerializeAnsiSnapshot switches to ?1049h BEFORE CSI 2J");

  // Key encoding (Shift+Enter for AI CLI, Ctrl+C, Alt+b)
  Check(vt.EncodeSpecialKey(SpecialKey::ShiftEnter) == "\x1b[13;2u", "Shift+Enter CSI u sequence");
  Check(vt.EncodeModifiedInput("c", kModCtrl) == "\x03", "Ctrl+C encoding");
  Check(vt.EncodeModifiedInput("b", kModAlt) == "\x1b" "b", "Alt+b encoding");
}

void TestSshParsingAndTofu() {
  const auto p1 = ParseSshQuickTarget("ssh -p 2222 root@10.0.0.5");
  Check(p1 && p1->username == "root" && p1->host == "10.0.0.5" && p1->port == 2222,
        "Parse ssh -p command");
  const auto p2 = ParseSshQuickTarget("admin@[2001:db8::1]:2200");
  Check(p2 && p2->username == "admin" && p2->host == "2001:db8::1" && p2->port == 2200,
        "Parse IPv6 bracketed host:port");
  const auto p3 = ParseSshQuickTarget("192.168.1.9");
  Check(p3 && p3->username.empty() && p3->host == "192.168.1.9" && p3->port == 22,
        "Parse bare IP default port 22");
  const auto p4 = ParseSshQuickTarget("ssh -p2222 -i ~/.ssh/id_ed25519 -A ops@10.2.3.4");
  Check(p4 && p4->username == "ops" && p4->host == "10.2.3.4" && p4->port == 2222 &&
            p4->identity_file == "~/.ssh/id_ed25519",
        "Parse ssh with -p2222 and -i value flag including identity_file");

  const auto cfg_hosts = ParseOpenSshConfig(
      "Host prod staging\n"
      "  HostName 10.0.1.9\n"
      "  HostName 10.9.9.9\n"
      "  User deploy\n"
      "  Port 2200\n"
      "  Port 2299\n"
      "  IdentityFile ~/.ssh/id_ed25519\n"
      "  ProxyJump bastion\n"
      "Host *\n"
      "  ServerAliveInterval 30\n");
  Check(cfg_hosts.size() == 2 && cfg_hosts[0].alias == "prod" &&
            cfg_hosts[0].hostname == "10.0.1.9" && cfg_hosts[0].user == "deploy" &&
            cfg_hosts[0].port == 2200 && cfg_hosts[0].proxy_jump == "bastion",
        "ParseOpenSshConfig parses non-wildcard host blocks with first-match-wins");

  const std::string fp = SshTransport::ComputeHostKeyFingerprintSha256("test-host-key-bytes", 19);
  Check(fp.rfind("SHA256:", 0) == 0 && fp.size() == 7 + 43, "SHA256 OpenSSH fingerprint format");

  // First connect: untrusted prompt
  const auto first = SshTransport::EvaluateTofuPolicy("1.2.3.4", 22, "ssh-ed25519", fp, "", "");
  Check(first.has_value() && !first->is_changed && first->fingerprint_sha256 == fp,
        "TOFU first connect prompts trust");

  // Pinned match: trusted
  const auto trusted = SshTransport::EvaluateTofuPolicy("1.2.3.4", 22, "ssh-ed25519", fp, fp, "");
  Check(!trusted.has_value(), "TOFU pinned match passes");

  // Changed host key: hard mismatch warning
  const auto changed = SshTransport::EvaluateTofuPolicy("1.2.3.4", 22, "ssh-ed25519", "SHA256:DIFFERENT", fp, "");
  Check(changed.has_value() && changed->is_changed && changed->expected_fingerprint_sha256 == fp,
        "TOFU changed key triggers warning");

  // Explicit user override accepts new key
  const auto override_ok = SshTransport::EvaluateTofuPolicy(
      "1.2.3.4", 22, "ssh-ed25519", "SHA256:DIFFERENT", fp, "SHA256:DIFFERENT");
  Check(!override_ok.has_value(), "TOFU explicit accept allows new key");

  // Shell detection, preset resolution & cross-OS safety fallback tests
  Check(IsWindowsSshBanner("SSH-2.0-OpenSSH_for_Windows_9.5"), "Detect Windows OpenSSH banner");
  Check(!IsWindowsSshBanner("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13"), "Detect POSIX OpenSSH banner");

  auto has_pwsh = [](std::string_view exe) { return exe == "pwsh.exe" || exe == "wsl.exe"; };
  auto no_pwsh = [](std::string_view) { return false; };

  auto sp1 = ResolveSshShellPlan("auto", true, has_pwsh);
  Check(sp1.use_exec && sp1.exec_command == "pwsh.exe -NoLogo", "Windows auto prefers pwsh when available");
  auto sp2 = ResolveSshShellPlan("auto", true, no_pwsh);
  Check(sp2.use_exec && sp2.exec_command == "powershell.exe -NoLogo", "Windows auto falls back to powershell.exe");
  auto sp3 = ResolveSshShellPlan("auto", false, has_pwsh);
  Check(!sp3.use_exec, "POSIX auto uses native login shell");
  auto sp4 = ResolveSshShellPlan("system", true, has_pwsh);
  Check(!sp4.use_exec, "system preset always uses native channel_shell");
  auto sp5 = ResolveSshShellPlan("cmd", true, no_pwsh);
  Check(sp5.use_exec && sp5.exec_command == "cmd.exe", "cmd preset launches cmd.exe on Windows");
  auto sp6 = ResolveSshShellPlan("cmd", false, no_pwsh);
  Check(!sp6.use_exec, "Windows-only cmd preset safely falls back on POSIX");
  auto sp7 = ResolveSshShellPlan("wsl", true, has_pwsh);
  Check(sp7.use_exec && sp7.exec_command == "wsl.exe", "wsl preset launches wsl.exe on Windows");
  auto sp8 = ResolveSshShellPlan("zsh", false, [](std::string_view e) { return e == "zsh"; });
  Check(sp8.use_exec && sp8.exec_command == "zsh -l", "zsh preset launches login zsh on POSIX");
  auto sp9 = ResolveSshShellPlan("/opt/homebrew/bin/fish -l", false, no_pwsh);
  Check(sp9.use_exec && sp9.exec_command == "/opt/homebrew/bin/fish -l", "custom shell command preserved");
  auto sp10 = ResolveSshShellPlan("/bin/zsh", true, no_pwsh);
  Check(sp10.use_exec && sp10.exec_command == "powershell.exe -NoLogo",
        "POSIX absolute path safely falls back on Windows SSH");
  auto sp11 = ResolveSshShellPlan("C:\\Windows\\System32\\cmd.exe", false, no_pwsh);
  Check(!sp11.use_exec, "Windows path safely falls back on POSIX SSH");

  const auto detected_shells = crossdesk::host_pty::HostPtyManager::DetectAvailableHostShells();
  Check(!detected_shells.empty(), "DetectAvailableHostShells finds at least one OS shell");
  for (const auto& s : detected_shells) {
    Check(!s.value.empty() && !s.label.empty(), "Detected host shell has non-empty value and label");
  }

  const auto split = SplitShellCommandArgs("\"/opt/my shell/fish\" -l /path\\ with\\ space 'echo hi'");
  Check(split.size() == 4 && split[0] == "/opt/my shell/fish" &&
            split[2] == "/path with space" && split[3] == "echo hi",
        "SplitShellCommandArgs handles quotes and backslash escapes");
}

void TestP2pPersistentPtyLoopback() {
#if defined(_WIN32) || (!defined(__ANDROID__) && (!defined(__APPLE__) || !defined(TARGET_OS_IPHONE) || !TARGET_OS_IPHONE))
  TerminalSessionManager client;
  crossdesk::host_pty::HostPtyManager host(
      [&](const std::string&, const std::vector<char>& encoded) {
        client.HandleInboundP2pFrame(encoded.data(), encoded.size());
      });

  bool p2p_list_cb_fired = false;
  TerminalManagerCallbacks cbs;
  cbs.on_send_p2p_frame = [&](const std::vector<char>& encoded) {
    host.HandleInboundFrame("viewer-1", false, encoded.data(), encoded.size());
  };
  cbs.on_send_p2p_oob_signal = [&](uint16_t term_num, int32_t sig_code) {
    host.HandleOutOfBandSignal("viewer-1", false, term_num, sig_code);
  };
  cbs.on_p2p_list_updated = [&](const std::string&) {
    p2p_list_cb_fired = true;
  };
  client.SetCallbacks(std::move(cbs));

  // Verify view_only security guard rejects OpenReq
  {
    std::string denied_err;
    crossdesk::host_pty::HostPtyManager guarded(
        [&](const std::string&, const std::vector<char>& encoded) {
          if (auto f = DecodeFrame(encoded.data(), encoded.size())) {
            if (f->opcode == Opcode::Error) denied_err = f->payload;
          }
        });
    Frame req;
    req.opcode = Opcode::OpenReq;
    req.payload = EncodeOpenRequest(OpenRequest{});
    const auto enc = EncodeFrame(req);
    guarded.HandleInboundFrame("guest", true, enc.data(), enc.size());
    Check(!denied_err.empty(), "view_only strictly blocks P2P terminal");

    denied_err.clear();
    guarded.SetEnabled(false);
    guarded.HandleInboundFrame("owner", false, enc.data(), enc.size());
    Check(!denied_err.empty(), "Host security toggle blocks P2P terminal when disabled");
  }

  // Open real host PTY tab
#if defined(_WIN32)
  const std::string test_shell = "cmd.exe";
  const std::string test_cmd = "echo HELLO_CROSSDESK_PTY\r\n";
  const int pty_timeout_ms = 5000;
#else
  const std::string test_shell = "/bin/sh";
  const std::string test_cmd = "echo HELLO_CROSSDESK_PTY\n";
  const int pty_timeout_ms = 3000;
#endif
  const int32_t tab1 = client.OpenP2pTab("TestShell", test_shell, "", 80, 24, true);
  Check(tab1 > 0, "OpenP2pTab returns valid tab_id");

  auto wait_for_text = [&](int32_t tid, const std::string& needle, int timeout_ms) {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout_ms);
    while (std::chrono::steady_clock::now() < deadline) {
      const std::string txt = client.ExtractText(tid, 0, 0, 0, 23, 79);
      if (txt.find(needle) != std::string::npos) return true;
      std::this_thread::sleep_for(std::chrono::milliseconds(20));
    }
    return false;
  };

  client.SendText(tab1, test_cmd);
  Check(wait_for_text(tab1, "HELLO_CROSSDESK_PTY", pty_timeout_ms),
        "Live P2P PTY echoes command output");

  const auto info1 = client.GetTabInfo(tab1);
  Check(info1.has_value() && info1->state == TerminalTabState::Connected && info1->remote_term_num > 0,
        "P2P tab connected with remote_term_num");

  // Simulate controller disconnect -> persistent session stays alive -> re-attach & hydrate!
  const std::string term_id = info1->remote_term_id;
  const uint16_t term_num = info1->remote_term_num;
  host.OnViewerDisconnected("viewer-1");
  client.CloseTab(tab1, /*terminate_remote=*/false);
  Check(!host.ListSessions().empty(), "Persistent PTY survives viewer disconnect");

  // Re-attach from scratch (known_offset = 0 -> full vt_snapshot hydration!)
  const int32_t tab2 = client.AttachP2pTab(term_id, term_num, "Reattached", 0, 80, 24);
  Check(wait_for_text(tab2, "HELLO_CROSSDESK_PTY", 2000),
        "Full VT snapshot hydration restores prior screen after reconnect");
  const int32_t dup_attach = client.AttachP2pTab(term_id, term_num, "Dup", 0, 80, 24);
  Check(dup_attach == tab2, "AttachP2pTab returns existing tab_id instead of creating duplicate");

  // P1 regression: MarkP2pDeviceDisconnected -> AttachP2pTab must re-send AttachReq & reconnect!
  client.MarkP2pDeviceDisconnected("", "network drop");
  {
    const auto dropped = client.GetTabInfo(tab2);
    Check(dropped.has_value() && dropped->state == TerminalTabState::Disconnected,
          "MarkP2pDeviceDisconnected transitions P2P tab to Disconnected");
  }
  const int32_t reconnected_tab = client.AttachP2pTab(term_id, term_num, "Reattached", 0, 80, 24);
  Check(reconnected_tab == tab2, "Reconnect reuses existing tab_id");
  {
    const auto rec = client.GetTabInfo(tab2);
    Check(rec.has_value() && rec->state == TerminalTabState::Connected,
          "AttachP2pTab re-sends AttachReq and reconnects Disconnected tab");
  }

  // Verify RequestP2pSessionList triggers on_p2p_list_updated callback
  client.RequestP2pSessionList();
  Check(p2p_list_cb_fired, "on_p2p_list_updated callback fired on ListResp");

  // Verify C ABI packed grid guard & quick-target parser
  CdTermHandle* c_handle = cd_term_create();
  char* parsed_json = cd_term_parse_quick_target_json("ssh -p 2202 -i ~/.ssh/id_ed25519 ops@10.1.2.3");
  Check(parsed_json && std::string(parsed_json).find("2202") != std::string::npos &&
            std::string(parsed_json).find("id_ed25519") != std::string::npos,
        "C ABI parse_quick_target_json includes port and identityFile");
  cd_term_free_string(parsed_json);
  CdTermPackedCell dummy_cell{};
  Check(cd_term_copy_packed_grid_ex(c_handle, 999, 0, 0, nullptr, &dummy_cell, -5) == 0,
        "C ABI copy_packed_grid_ex safely rejects negative max_cells");
  cd_term_destroy(c_handle);

  // Close local tab without terminating remote -> background session persists -> delete remotely!
  client.CloseTab(tab2, /*terminate_remote=*/false);
  Check(!host.ListSessions().empty(), "Background P2P session remains before explicit termination");
  client.TerminateRemoteP2pSession(term_num);
  Check(host.ListSessions().empty(), "TerminateRemoteP2pSession deletes detached background session on host");
  Check(client.RemoteP2pSessions().empty(), "TerminateRemoteP2pSession updates client remote session cache");

  host.ShutdownAll();
#endif
}

}  // namespace

int main() {
  TestWireAndProtocol();
  TestVtEngine();
  TestSshParsingAndTofu();
  TestP2pPersistentPtyLoopback();
  if (g_failures > 0) {
    std::cerr << g_failures << " ssh_terminal test(s) FAILED!\n";
    return 1;
  }
  std::cout << "ALL ssh_terminal & host_pty C++17 unit tests PASSED!\n";
  return 0;
}
