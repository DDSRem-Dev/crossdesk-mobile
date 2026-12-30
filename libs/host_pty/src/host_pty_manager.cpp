#include "host_pty/host_pty_manager.h"

#include "ssh_terminal/ssh_types.h"
#include "ssh_terminal/vt_engine.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <fstream>
#include <thread>
#include <unordered_set>

#if defined(_WIN32)
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#elif !defined(__ANDROID__) && (!defined(__APPLE__) || !defined(TARGET_OS_IPHONE) || !TARGET_OS_IPHONE)
#define CROSSDESK_HAS_POSIX_PTY 1
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>
#if defined(__APPLE__)
#include <crt_externs.h>
#include <util.h>
#else
#include <pty.h>
extern char** environ;
#endif
#endif

namespace crossdesk::host_pty {

struct HostPtyManager::PtySession {
  terminal_wire::SessionSummary summary;
  std::unique_ptr<ssh_term::VtEngine> vt;
  std::mutex io_mutex;

  // 256 KiB sliding raw byte ring for fast zero-garble delta replay.
  std::deque<char> delta_ring;
  uint64_t ring_base_offset = 0;  // Stream offset of delta_ring[0]
  uint64_t total_written = 0;     // Stream offset after delta_ring.back()

  std::map<std::string, ViewerAttachment> viewers;
  std::vector<std::string> pending_osc_clips;
  std::vector<std::string> pending_dsr_replies;
  std::atomic<bool> alive{false};
  std::atomic<bool> stop_requested{false};
  std::mutex stop_mutex;
  std::mutex handle_mutex;
  std::thread reader_thread;

#if defined(_WIN32)
  HPCON hpc = nullptr;
  HANDLE in_write = INVALID_HANDLE_VALUE;
  HANDLE out_read = INVALID_HANDLE_VALUE;
  HANDLE proc_handle = INVALID_HANDLE_VALUE;
  DWORD pid = 0;
#elif defined(CROSSDESK_HAS_POSIX_PTY)
  int master_fd = -1;
  std::atomic<pid_t> child_pid{-1};
#endif

  void StopAndJoin() {
    stop_requested.store(true);
    alive.store(false);
    std::thread to_join;
    {
      std::lock_guard<std::mutex> lock(stop_mutex);
#if defined(_WIN32)
      {
        std::lock_guard<std::mutex> hlock(handle_mutex);
        // Close the pseudo console and terminate the child first so any blocking
        // ReadFile() on out_read unblocks cleanly before we join reader_thread.
        if (hpc) {
          ClosePseudoConsole(hpc);
          hpc = nullptr;
        }
        if (proc_handle != INVALID_HANDLE_VALUE) {
          TerminateProcess(proc_handle, 0);
        }
      }
#elif defined(CROSSDESK_HAS_POSIX_PTY)
      const pid_t pid = child_pid.load();
      if (pid > 0) {
        kill(-pid, SIGHUP);
      }
#endif
      if (reader_thread.joinable()) {
        if (reader_thread.get_id() == std::this_thread::get_id()) {
          reader_thread.detach();
        } else {
          to_join = std::move(reader_thread);
        }
      }
    }
    if (to_join.joinable()) {
      to_join.join();
    }

    // Reader thread has exited (or detached); detach VT callbacks under io_mutex
    // and close OS handles under handle_mutex so no concurrent caller can race.
    std::lock_guard<std::mutex> lock(stop_mutex);
    {
      std::lock_guard<std::mutex> iolock(io_mutex);
      if (vt) {
        vt->SetCallbacks(nullptr, nullptr, nullptr, nullptr);
        vt->SetCwdCallback(nullptr);
      }
    }
    std::lock_guard<std::mutex> hlock(handle_mutex);
#if defined(_WIN32)
    if (in_write != INVALID_HANDLE_VALUE) {
      CloseHandle(in_write);
      in_write = INVALID_HANDLE_VALUE;
    }
    if (out_read != INVALID_HANDLE_VALUE) {
      CloseHandle(out_read);
      out_read = INVALID_HANDLE_VALUE;
    }
    if (proc_handle != INVALID_HANDLE_VALUE) {
      CloseHandle(proc_handle);
      proc_handle = INVALID_HANDLE_VALUE;
    }
#elif defined(CROSSDESK_HAS_POSIX_PTY)
    if (master_fd >= 0) {
      close(master_fd);
      master_fd = -1;
    }
    const pid_t pid = child_pid.exchange(-1);
    if (pid > 0) {
      int status = 0;
      if (waitpid(pid, &status, WNOHANG) == 0) {
        kill(-pid, SIGKILL);
        for (int attempt = 0; attempt < 20; ++attempt) {
          if (waitpid(pid, &status, WNOHANG) != 0) break;
          std::this_thread::sleep_for(std::chrono::milliseconds(5));
        }
      }
    }
#endif
  }

  ~PtySession() { StopAndJoin(); }

  bool WriteInput(const char* data, std::size_t len) {
    if (!data || len == 0 || !alive.load() || stop_requested.load()) return false;
#if defined(_WIN32)
    std::lock_guard<std::mutex> hlock(handle_mutex);
    if (in_write == INVALID_HANDLE_VALUE || stop_requested.load()) return false;
    std::size_t total = 0;
    while (total < len && !stop_requested.load()) {
      DWORD written = 0;
      const DWORD chunk = static_cast<DWORD>(std::min<std::size_t>(len - total, 65536));
      if (!WriteFile(in_write, data + total, chunk, &written, nullptr) || written == 0) {
        return false;
      }
      total += written;
    }
    return total == len;
#elif defined(CROSSDESK_HAS_POSIX_PTY)
    std::size_t total = 0;
    int eagain_retries = 0;
    while (total < len && !stop_requested.load() && alive.load()) {
      ssize_t n = -1;
      int err = 0;
      {
        std::lock_guard<std::mutex> hlock(handle_mutex);
        if (master_fd < 0 || stop_requested.load()) return false;
        n = write(master_fd, data + total, len - total);
        if (n < 0) err = errno;
      }
      if (n > 0) {
        total += static_cast<std::size_t>(n);
        eagain_retries = 0;
      } else if (n < 0 && err == EINTR) {
        continue;
      } else if (n < 0 && (err == EAGAIN || err == EWOULDBLOCK)) {
        if (++eagain_retries > 200) return false;
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
      } else {
        return false;
      }
    }
    return total == len;
#else
    return false;
#endif
  }

  void ResizePty(uint16_t cols, uint16_t rows) {
    cols = std::clamp<uint16_t>(cols, 4, 1000);
    rows = std::clamp<uint16_t>(rows, 2, 500);
    summary.cols = cols;
    summary.rows = rows;
    if (vt) vt->Resize(cols, rows);
    std::lock_guard<std::mutex> hlock(handle_mutex);
#if defined(_WIN32)
    if (hpc) {
      COORD sz{static_cast<SHORT>(cols), static_cast<SHORT>(rows)};
      ResizePseudoConsole(hpc, sz);
    }
#elif defined(CROSSDESK_HAS_POSIX_PTY)
    if (master_fd >= 0) {
      struct winsize ws{};
      ws.ws_col = cols;
      ws.ws_row = rows;
      ioctl(master_fd, TIOCSWINSZ, &ws);
    }
#endif
  }

  void SendSignal(int32_t sig_code) {
    if (!alive.load() || stop_requested.load()) return;
#if defined(_WIN32)
    if (sig_code == static_cast<int32_t>(terminal_wire::SignalCode::Int)) {
      const char ctrl_c = 0x03;
      WriteInput(&ctrl_c, 1);
    } else if (sig_code == static_cast<int32_t>(terminal_wire::SignalCode::Kill) ||
               sig_code == static_cast<int32_t>(terminal_wire::SignalCode::Term)) {
      std::lock_guard<std::mutex> hlock(handle_mutex);
      if (proc_handle != INVALID_HANDLE_VALUE) {
        TerminateProcess(proc_handle, 130);
      }
    }
#elif defined(CROSSDESK_HAS_POSIX_PTY)
    const pid_t pid = child_pid.load();
    if (pid > 0) {
      int posix_sig = SIGINT;
      if (sig_code == static_cast<int32_t>(terminal_wire::SignalCode::Hup)) posix_sig = SIGHUP;
      else if (sig_code == static_cast<int32_t>(terminal_wire::SignalCode::Kill)) posix_sig = SIGKILL;
      else if (sig_code == static_cast<int32_t>(terminal_wire::SignalCode::Term)) posix_sig = SIGTERM;
      // Deliver to the foreground process group of the PTY slave if available.
      pid_t fg = -1;
      {
        std::lock_guard<std::mutex> hlock(handle_mutex);
        if (master_fd >= 0) fg = tcgetpgrp(master_fd);
      }
      if (fg > 0) {
        kill(-fg, posix_sig);
      } else {
        kill(-pid, posix_sig);
      }
    }
#endif
  }
};

#if defined(_WIN32)
namespace {

std::wstring Utf8ToWide(std::string_view utf8) {
  if (utf8.empty()) return {};
  int wlen = MultiByteToWideChar(CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()), nullptr, 0);
  if (wlen <= 0) return {};
  std::wstring out(static_cast<std::size_t>(wlen), L'\0');
  MultiByteToWideChar(CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()), out.data(), wlen);
  return out;
}

bool WinFileExists(const wchar_t* path) {
  const DWORD attrs = GetFileAttributesW(path);
  return attrs != INVALID_FILE_ATTRIBUTES && (attrs & FILE_ATTRIBUTE_DIRECTORY) == 0;
}

bool WinExecutableOnPath(const wchar_t* exe_name) {
  wchar_t buf[MAX_PATH];
  return SearchPathW(nullptr, exe_name, nullptr, MAX_PATH, buf, nullptr) > 0;
}

struct ResolvedWinShell {
  std::wstring cmdline;
  std::string label;
};

ResolvedWinShell ResolveWindowsAutoPowerShell() {
  if (WinExecutableOnPath(L"pwsh.exe")) {
    return {L"pwsh.exe -NoLogo", "pwsh"};
  }
  const wchar_t* kPwsh7 = L"C:\\Program Files\\PowerShell\\7\\pwsh.exe";
  if (WinFileExists(kPwsh7)) {
    return {L"\"C:\\Program Files\\PowerShell\\7\\pwsh.exe\" -NoLogo", "pwsh"};
  }
  return {L"powershell.exe -NoLogo", "powershell.exe"};
}

ResolvedWinShell ResolveWindowsGitBash() {
  const wchar_t* candidates[] = {
      L"C:\\Program Files\\Git\\bin\\bash.exe",
      L"C:\\Program Files (x86)\\Git\\bin\\bash.exe",
      L"C:\\Program Files\\Git\\usr\\bin\\bash.exe",
  };
  for (const wchar_t* path : candidates) {
    if (WinFileExists(path)) {
      return {std::wstring(L"\"") + path + L"\" --login -i", "git-bash"};
    }
  }
  if (WinExecutableOnPath(L"bash.exe")) {
    return {L"bash.exe --login -i", "bash"};
  }
  return ResolveWindowsAutoPowerShell();
}

std::string WideToUtf8(std::wstring_view ws) {
  if (ws.empty()) return {};
  int len = WideCharToMultiByte(CP_UTF8, 0, ws.data(), static_cast<int>(ws.size()),
                                nullptr, 0, nullptr, nullptr);
  if (len <= 0) return {};
  std::string out(static_cast<std::size_t>(len), '\0');
  WideCharToMultiByte(CP_UTF8, 0, ws.data(), static_cast<int>(ws.size()),
                      out.data(), len, nullptr, nullptr);
  return out;
}

struct WinEnvCaseInsensitiveLess {
  bool operator()(const std::wstring& a, const std::wstring& b) const {
    return _wcsicmp(a.c_str(), b.c_str()) < 0;
  }
};

std::vector<wchar_t> BuildWindowsConPtyEnvBlock(const std::string& session_id) {
  std::map<std::wstring, std::wstring, WinEnvCaseInsensitiveLess> env_map;
  if (wchar_t* env_block = GetEnvironmentStringsW()) {
    const wchar_t* p = env_block;
    while (*p != L'\0') {
      std::wstring entry(p);
      p += entry.size() + 1;
      const auto eq = entry.find(L'=', 1);  // skip drive-letter entries like =C:=...
      if (eq != std::wstring::npos) {
        env_map[entry.substr(0, eq)] = entry.substr(eq + 1);
      }
    }
    FreeEnvironmentStringsW(env_block);
  }
  env_map[L"TERM"] = L"xterm-256color";
  env_map[L"COLORTERM"] = L"truecolor";
  env_map[L"WT_SESSION"] = Utf8ToWide(session_id.empty() ? "crossdesk-pty" : session_id);
  std::vector<wchar_t> out;
  for (const auto& [k, v] : env_map) {
    out.insert(out.end(), k.begin(), k.end());
    out.push_back(L'=');
    out.insert(out.end(), v.begin(), v.end());
    out.push_back(L'\0');
  }
  out.push_back(L'\0');
  return out;
}

ResolvedWinShell ResolveWindowsShellSpec(std::string_view spec) {
  const std::string trimmed = ssh_term::TrimShellSpec(spec);
  const std::string lower = ssh_term::ToLowerAscii(trimmed);
  if (lower.empty() || lower == "auto") {
    return ResolveWindowsAutoPowerShell();
  }
  if (lower == "system" || lower == "powershell") {
    return {L"powershell.exe -NoLogo", "powershell.exe"};
  }
  if (lower == "pwsh") {
    return ResolveWindowsAutoPowerShell();
  }
  if (lower == "cmd") {
    return {L"cmd.exe", "cmd.exe"};
  }
  if (lower == "wsl") {
    if (WinExecutableOnPath(L"wsl.exe")) return {L"wsl.exe", "wsl"};
    return ResolveWindowsAutoPowerShell();
  }
  if (lower == "git-bash" || lower == "bash") {
    return ResolveWindowsGitBash();
  }
  if (lower == "zsh" || lower == "fish" || lower == "sh") {
    const std::wstring exe = Utf8ToWide(lower + ".exe");
    if (!exe.empty() && WinExecutableOnPath(exe.c_str())) {
      return {exe, lower};
    }
    return ResolveWindowsAutoPowerShell();
  }
  return {Utf8ToWide(trimmed), trimmed};
}

}  // namespace
#elif defined(CROSSDESK_HAS_POSIX_PTY)
namespace {

std::string FindPosixExecutable(std::string_view name) {
  if (name.empty()) return {};
  const std::string s(name);
  if (s.find('/') != std::string::npos) {
    return (access(s.c_str(), X_OK) == 0) ? s : std::string{};
  }
  const char* path_env = std::getenv("PATH");
  // Prefer user-installed Homebrew / local shells over ancient system /bin versions.
  std::string search_paths = "/opt/homebrew/bin:/usr/local/bin";
  if (path_env && path_env[0] != '\0') {
    search_paths += ":";
    search_paths += path_env;
  }
  search_paths += ":/usr/bin:/bin";
  std::size_t start = 0;
  while (start <= search_paths.size()) {
    const auto sep = search_paths.find(':', start);
    const std::string dir = (sep == std::string::npos)
                                ? search_paths.substr(start)
                                : search_paths.substr(start, sep - start);
    if (!dir.empty()) {
      const std::string full = dir.back() == '/' ? (dir + s) : (dir + "/" + s);
      if (access(full.c_str(), X_OK) == 0) return full;
    }
    if (sep == std::string::npos) break;
    start = sep + 1;
  }
  return {};
}

struct ResolvedPosixShell {
  std::string executable;
  std::vector<std::string> args;  // excludes argv[0]
  bool use_login_argv0 = true;
};

ResolvedPosixShell DefaultPosixShell() {
  const char* env_shell = std::getenv("SHELL");
  std::string shell_path = (env_shell && env_shell[0] != '\0') ? env_shell : "/bin/sh";
  if (access(shell_path.c_str(), X_OK) != 0) shell_path = "/bin/sh";
  return {shell_path, {}, true};
}

ResolvedPosixShell ResolvePosixShellSpec(std::string_view spec) {
  const std::string trimmed = ssh_term::TrimShellSpec(spec);
  const std::string lower = ssh_term::ToLowerAscii(trimmed);
  if (lower.empty() || lower == "auto" || lower == "system" ||
      lower == "powershell" || lower == "cmd" || lower == "wsl" || lower == "git-bash") {
    return DefaultPosixShell();
  }
  if (lower == "pwsh") {
    if (auto found = FindPosixExecutable("pwsh"); !found.empty()) {
      return {found, {"-NoLogo"}, false};
    }
    return DefaultPosixShell();
  }
  if (lower == "zsh" || lower == "bash" || lower == "fish" || lower == "sh") {
    if (auto found = FindPosixExecutable(lower); !found.empty()) {
      return {found, {}, true};
    }
    return DefaultPosixShell();
  }
  const auto tokens = ssh_term::SplitShellCommandArgs(trimmed);
  if (!tokens.empty()) {
    if (auto found = FindPosixExecutable(tokens[0]); !found.empty()) {
      std::vector<std::string> extra(tokens.begin() + 1, tokens.end());
      return {found, std::move(extra), extra.empty()};
    }
  }
  return DefaultPosixShell();
}

}  // namespace
#endif

bool HostPtyManager::SpawnHostPty(HostPtyManager::PtySession& session,
                                  const terminal_wire::OpenRequest& req,
                                  const std::string& host_default_shell,
                                  std::string& error_out) {
  const uint16_t cols = std::clamp<uint16_t>(req.cols, 4, 1000);
  const uint16_t rows = std::clamp<uint16_t>(req.rows, 2, 500);
  session.summary.cols = cols;
  session.summary.rows = rows;
  session.summary.persistent = req.persistent;
  session.vt = std::make_unique<ssh_term::VtEngine>(cols, rows);

#if defined(_WIN32)
  session.vt->SetConPtyMode(true);
  HANDLE in_read = INVALID_HANDLE_VALUE;
  HANDLE in_write = INVALID_HANDLE_VALUE;
  HANDLE out_read = INVALID_HANDLE_VALUE;
  HANDLE out_write = INVALID_HANDLE_VALUE;
  if (!CreatePipe(&in_read, &in_write, nullptr, 0)) {
    error_out = "CreatePipe failed";
    return false;
  }
  if (!CreatePipe(&out_read, &out_write, nullptr, 0)) {
    CloseHandle(in_read);
    CloseHandle(in_write);
    error_out = "CreatePipe failed";
    return false;
  }
  COORD size{static_cast<SHORT>(cols), static_cast<SHORT>(rows)};
  HPCON hpc = nullptr;
  HRESULT hr = CreatePseudoConsole(size, in_read, out_write, 0, &hpc);
  if (FAILED(hr)) {
    CloseHandle(in_read);
    CloseHandle(in_write);
    CloseHandle(out_read);
    CloseHandle(out_write);
    error_out = "CreatePseudoConsole failed";
    return false;
  }

  SIZE_T attr_size = 0;
  InitializeProcThreadAttributeList(nullptr, 1, 0, &attr_size);
  std::vector<char> attr_buf(attr_size);
  auto* attr_list = reinterpret_cast<LPPROC_THREAD_ATTRIBUTE_LIST>(attr_buf.data());
  if (!InitializeProcThreadAttributeList(attr_list, 1, 0, &attr_size) ||
      !UpdateProcThreadAttribute(attr_list, 0, PROC_THREAD_ATTRIBUTE_PSEUDOCONSOLE,
                                 hpc, sizeof(HPCON), nullptr, nullptr)) {
    ClosePseudoConsole(hpc);
    CloseHandle(in_read);
    CloseHandle(out_write);
    CloseHandle(in_write);
    CloseHandle(out_read);
    error_out = "InitializeProcThreadAttributeList failed";
    return false;
  }

  STARTUPINFOEXW si{};
  si.StartupInfo.cb = sizeof(STARTUPINFOEXW);
  // Prevent child console processes from inheriting the host's redirected
  // stdin/stdout/stderr handles (e.g. GUI apps, services, CI runners) instead
  // of binding strictly to the ConPTY pseudo console.
  si.StartupInfo.dwFlags = STARTF_USESTDHANDLES;
  si.StartupInfo.hStdInput = nullptr;
  si.StartupInfo.hStdOutput = nullptr;
  si.StartupInfo.hStdError = nullptr;
  si.lpAttributeList = attr_list;
  PROCESS_INFORMATION pi{};

  const std::string effective_spec =
      !ssh_term::TrimShellSpec(req.shell).empty() ? req.shell : host_default_shell;
  ResolvedWinShell resolved = ResolveWindowsShellSpec(effective_spec);
  std::wstring cwd_w = Utf8ToWide(req.cwd);
  std::string initial_cwd = req.cwd;
  if (cwd_w.empty()) {
    wchar_t profile_buf[MAX_PATH];
    DWORD plen = GetEnvironmentVariableW(L"USERPROFILE", profile_buf, MAX_PATH);
    if (plen > 0 && plen < MAX_PATH) {
      cwd_w.assign(profile_buf, plen);
      initial_cwd = WideToUtf8(cwd_w);
    }
  }
  std::vector<wchar_t> env_block = BuildWindowsConPtyEnvBlock(session.summary.term_id);

  auto launch_process = [&](const std::wstring& cmdline) -> BOOL {
    std::vector<wchar_t> cmd_mut(cmdline.begin(), cmdline.end());
    cmd_mut.push_back(L'\0');
    return CreateProcessW(
        nullptr, cmd_mut.data(), nullptr, nullptr, FALSE,
        EXTENDED_STARTUPINFO_PRESENT | CREATE_UNICODE_ENVIRONMENT,
        env_block.empty() ? nullptr : env_block.data(),
        cwd_w.empty() ? nullptr : cwd_w.c_str(),
        &si.StartupInfo, &pi);
  };

  BOOL ok = !resolved.cmdline.empty() && launch_process(resolved.cmdline);
  if (!ok) {
    resolved = ResolveWindowsAutoPowerShell();
    ok = launch_process(resolved.cmdline);
  }
  DeleteProcThreadAttributeList(attr_list);
  CloseHandle(in_read);
  CloseHandle(out_write);
  if (!ok) {
    ClosePseudoConsole(hpc);
    CloseHandle(in_write);
    CloseHandle(out_read);
    error_out = "CreateProcessW failed";
    return false;
  }
  CloseHandle(pi.hThread);
  session.hpc = hpc;
  session.in_write = in_write;
  session.out_read = out_read;
  session.proc_handle = pi.hProcess;
  session.pid = pi.dwProcessId;
  session.summary.shell = resolved.label;
  session.summary.cwd = initial_cwd;
  session.summary.title = req.custom_title.empty() ? session.summary.shell : req.custom_title;
  session.summary.state = "running";
  session.alive.store(true);
  return true;

#elif defined(CROSSDESK_HAS_POSIX_PTY)
  const std::string effective_spec =
      !ssh_term::TrimShellSpec(req.shell).empty() ? req.shell : host_default_shell;
  const ResolvedPosixShell resolved = ResolvePosixShellSpec(effective_spec);
  const std::string& shell_path = resolved.executable;
  std::string cwd = req.cwd;
  if (cwd.empty()) {
    const char* home = std::getenv("HOME");
    if (home && home[0] != '\0') cwd = home;
  }

  // Pre-build argv and child environment BEFORE forkpty() so the forked child
  // performs zero heap allocations (async-signal-safe in a multithreaded host).
  std::string argv0 = shell_path;
  const auto pre_slash = argv0.find_last_of('/');
  if (pre_slash != std::string::npos) argv0 = argv0.substr(pre_slash + 1);
  if (resolved.use_login_argv0) argv0 = "-" + argv0;

  std::vector<char*> argv_ptrs;
  argv_ptrs.reserve(resolved.args.size() + 2);
  argv_ptrs.push_back(const_cast<char*>(argv0.c_str()));
  for (const auto& a : resolved.args) {
    argv_ptrs.push_back(const_cast<char*>(a.c_str()));
  }
  argv_ptrs.push_back(nullptr);

  // Build complete envp array BEFORE forkpty() so the child performs ZERO
  // non-async-signal-safe calls (no setenv/malloc) after forking.
  std::map<std::string, std::string> env_map;
#if defined(__APPLE__)
  char** host_env = *_NSGetEnviron();
#else
  char** host_env = environ;
#endif
  if (host_env) {
    for (char** ep = host_env; *ep != nullptr; ++ep) {
      std::string_view entry(*ep);
      const auto eq = entry.find('=');
      if (eq != std::string_view::npos && eq > 0) {
        env_map[std::string(entry.substr(0, eq))] = std::string(entry.substr(eq + 1));
      }
    }
  }
  env_map["TERM"] = "xterm-256color";
  env_map["COLORTERM"] = "truecolor";
  if (env_map.find("LANG") == env_map.end() || env_map["LANG"].empty()) {
    env_map["LANG"] = "en_US.UTF-8";
  }
  if (env_map.find("LC_CTYPE") == env_map.end() || env_map["LC_CTYPE"].empty()) {
#if defined(__APPLE__)
    env_map["LC_CTYPE"] = "UTF-8";
#else
    env_map["LC_CTYPE"] = "en_US.UTF-8";
#endif
  }
  std::vector<std::string> env_storage;
  env_storage.reserve(env_map.size());
  for (const auto& [k, v] : env_map) {
    env_storage.push_back(k + "=" + v);
  }
  std::vector<char*> envp_ptrs;
  envp_ptrs.reserve(env_storage.size() + 1);
  for (auto& s : env_storage) {
    envp_ptrs.push_back(s.data());
  }
  envp_ptrs.push_back(nullptr);

  char fallback_argv0[] = "-sh";
  char* fallback_argv[] = {fallback_argv0, nullptr};
  const char* cwd_cstr = cwd.empty() ? nullptr : cwd.c_str();
  const char* shell_cstr = shell_path.c_str();
  const long max_fd = std::clamp<long>(sysconf(_SC_OPEN_MAX), 64, 4096);

  struct winsize ws{};
  ws.ws_col = cols;
  ws.ws_row = rows;
  int master_fd = -1;
  const pid_t pid = forkpty(&master_fd, nullptr, nullptr, &ws);
  if (pid < 0) {
    error_out = std::string("forkpty failed: ") + std::strerror(errno);
    return false;
  }
  if (pid == 0) {
    // Child process inside fresh PTY session: async-signal-safe calls only!
    signal(SIGPIPE, SIG_DFL);
    signal(SIGINT, SIG_DFL);
    signal(SIGTERM, SIG_DFL);
    signal(SIGHUP, SIG_DFL);
    signal(SIGQUIT, SIG_DFL);
    sigset_t empty_mask;
    sigemptyset(&empty_mask);
    sigprocmask(SIG_SETMASK, &empty_mask, nullptr);

    for (int fd = 3; fd < static_cast<int>(max_fd); ++fd) {
      close(fd);
    }
    if (cwd_cstr) {
      (void)chdir(cwd_cstr);
    }
    execve(shell_cstr, argv_ptrs.data(), envp_ptrs.data());
    execve("/bin/sh", fallback_argv, envp_ptrs.data());
    _exit(127);
  }

  int flags = fcntl(master_fd, F_GETFL, 0);
  if (flags >= 0) fcntl(master_fd, F_SETFL, flags | O_NONBLOCK);
  fcntl(master_fd, F_SETFD, FD_CLOEXEC);

  session.master_fd = master_fd;
  session.child_pid.store(pid);
  session.summary.shell = shell_path;
  session.summary.cwd = cwd;
  const auto slash = shell_path.find_last_of('/');
  const std::string short_shell =
      (slash != std::string::npos) ? shell_path.substr(slash + 1) : shell_path;
  session.summary.title = req.custom_title.empty() ? short_shell : req.custom_title;
  session.summary.state = "running";
  session.alive.store(true);
  return true;

#else
  error_out = "Host PTY is not supported on this platform";
  return false;
#endif
}

HostPtyManager::HostPtyManager(OutboundFrameFn send_frame)
    : send_frame_(std::move(send_frame)) {}

HostPtyManager::~HostPtyManager() { ShutdownAll(); }

void HostPtyManager::SetEnabled(bool enabled) {
  std::lock_guard<std::mutex> lock(mutex_);
  enabled_ = enabled;
}

bool HostPtyManager::IsEnabled() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return enabled_;
}

void HostPtyManager::SetDefaultShell(std::string shell) {
  std::lock_guard<std::mutex> lock(mutex_);
  const std::string trimmed = ssh_term::TrimShellSpec(shell);
  default_shell_ = trimmed.empty() ? "auto" : trimmed;
}

std::string HostPtyManager::DefaultShell() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return default_shell_;
}

std::vector<DetectedHostShell> HostPtyManager::DetectAvailableHostShells() {
  std::vector<DetectedHostShell> out;
#if defined(_WIN32)
  if (WinExecutableOnPath(L"pwsh.exe") ||
      WinFileExists(L"C:\\Program Files\\PowerShell\\7\\pwsh.exe")) {
    out.push_back({"pwsh", "PowerShell 7 (pwsh)"});
  }
  if (WinExecutableOnPath(L"powershell.exe") ||
      WinFileExists(L"C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe")) {
    out.push_back({"powershell", "Windows PowerShell"});
  }
  if (WinExecutableOnPath(L"cmd.exe") ||
      WinFileExists(L"C:\\Windows\\System32\\cmd.exe")) {
    out.push_back({"cmd", "CMD (cmd.exe)"});
  }
  if (WinExecutableOnPath(L"wsl.exe") ||
      WinFileExists(L"C:\\Windows\\System32\\wsl.exe")) {
    out.push_back({"wsl", "WSL (wsl.exe)"});
  }
  if (WinFileExists(L"C:\\Program Files\\Git\\bin\\bash.exe") ||
      WinFileExists(L"C:\\Program Files (x86)\\Git\\bin\\bash.exe") ||
      WinFileExists(L"C:\\Program Files\\Git\\usr\\bin\\bash.exe")) {
    out.push_back({"git-bash", "Git Bash"});
  }
  if (WinFileExists(L"C:\\msys64\\usr\\bin\\bash.exe")) {
    out.push_back({"\"C:\\msys64\\usr\\bin\\bash.exe\" --login -i", "MSYS2 Bash"});
  }
  if (WinExecutableOnPath(L"nu.exe")) {
    out.push_back({"nu.exe", "Nushell (nu)"});
  }
#elif defined(CROSSDESK_HAS_POSIX_PTY)
  std::unordered_set<std::string> seen;
  auto add_if_exec = [&](std::string_view raw_path) {
    const std::string path = ssh_term::TrimShellSpec(raw_path);
    if (path.empty() || path[0] != '/') return;
    if (access(path.c_str(), X_OK) != 0) return;
    if (!seen.insert(path).second) return;
    const auto slash = path.find_last_of('/');
    const std::string base = (slash != std::string::npos) ? path.substr(slash + 1) : path;
    out.push_back({path, base + " (" + path + ")"});
  };

  // Put current login $SHELL first if valid so the user sees it immediately.
  if (const char* env_shell = std::getenv("SHELL"); env_shell && env_shell[0] != '\0') {
    add_if_exec(env_shell);
  }

  // Read system-registered shells from /etc/shells.
  if (std::ifstream in("/etc/shells"); in.is_open()) {
    std::string line;
    while (std::getline(in, line)) {
      const std::string trimmed = ssh_term::TrimShellSpec(line);
      if (trimmed.empty() || trimmed[0] == '#') continue;
      add_if_exec(trimmed);
    }
  }

  // Also detect popular user-installed shells that may not be listed in /etc/shells.
  constexpr const char* kExtraCandidates[] = {
      "/opt/homebrew/bin/zsh",
      "/opt/homebrew/bin/bash",
      "/opt/homebrew/bin/fish",
      "/opt/homebrew/bin/nu",
      "/opt/homebrew/bin/pwsh",
      "/usr/local/bin/zsh",
      "/usr/local/bin/bash",
      "/usr/local/bin/fish",
      "/usr/local/bin/nu",
      "/usr/local/bin/pwsh",
      "/usr/bin/zsh",
      "/usr/bin/bash",
      "/usr/bin/fish",
      "/usr/bin/pwsh",
      "/bin/zsh",
      "/bin/bash",
      "/bin/sh",
  };
  for (const char* cand : kExtraCandidates) {
    add_if_exec(cand);
  }
#endif
  return out;
}

void HostPtyManager::EmitFrame(const std::string& viewer_id,
                               const terminal_wire::Frame& frame) {
  if (!send_frame_) return;
  const auto encoded = terminal_wire::EncodeFrame(frame);
  if (!encoded.empty()) {
    send_frame_(viewer_id, encoded);
  }
}

void HostPtyManager::EmitFrames(const std::vector<PendingFrame>& frames) {
  for (const auto& item : frames) {
    EmitFrame(item.viewer_id, item.frame);
  }
}

void HostPtyManager::EmitError(const std::string& viewer_id, uint16_t term_num,
                               const std::string& msg) {
  terminal_wire::Frame f;
  f.opcode = terminal_wire::Opcode::Error;
  f.term_num = term_num;
  f.payload = msg;
  EmitFrame(viewer_id, f);
}

void HostPtyManager::HandleInboundFrame(const std::string& viewer_id, bool view_only,
                                        const char* data, std::size_t size) {
  const auto decoded = terminal_wire::DecodeFrame(data, size);
  if (!decoded) return;
  if (view_only) {
    EmitError(viewer_id, decoded->term_num, "Remote terminal is disabled in view-only mode");
    return;
  }
  if (!IsEnabled()) {
    EmitError(viewer_id, decoded->term_num, "Remote terminal is disabled by host security settings");
    return;
  }

  switch (decoded->opcode) {
    case terminal_wire::Opcode::OpenReq:
      HandleOpenReq(viewer_id, *decoded);
      break;
    case terminal_wire::Opcode::AttachReq:
      HandleAttachReq(viewer_id, *decoded);
      break;
    case terminal_wire::Opcode::DataIn:
      HandleDataIn(viewer_id, *decoded);
      break;
    case terminal_wire::Opcode::WindowAck:
      HandleWindowAck(viewer_id, *decoded);
      break;
    case terminal_wire::Opcode::Resize:
      HandleResize(viewer_id, *decoded);
      break;
    case terminal_wire::Opcode::Signal:
      if (const auto sig = terminal_wire::DecodeSignal(decoded->payload)) {
        HandleSignal(viewer_id, decoded->term_num, *sig);
      }
      break;
    case terminal_wire::Opcode::ListReq:
      HandleListReq(viewer_id);
      break;
    case terminal_wire::Opcode::Close:
      HandleClose(viewer_id, decoded->term_num);
      break;
    default:
      break;
  }
}

void HostPtyManager::HandleOutOfBandSignal(const std::string& viewer_id, bool view_only,
                                           uint16_t term_num, int32_t signal_code) {
  if (view_only || !IsEnabled()) return;
  HandleSignal(viewer_id, term_num, signal_code);
}

void HostPtyManager::HandleOpenReq(const std::string& viewer_id,
                                   const terminal_wire::Frame& frame) {
  const auto req = terminal_wire::DecodeOpenRequest(frame.payload);
  if (!req) {
    EmitError(viewer_id, frame.term_num, "Invalid terminal open request");
    return;
  }

  std::shared_ptr<PtySession> session;
  terminal_wire::OpenAck ack;
  ack.request_id = req->request_id;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    std::size_t active = 0;
    for (const auto& [_, s] : sessions_) {
      if (s->alive.load()) ++active;
    }
    if (active >= kMaxActiveSessions) {
      ack.ok = false;
      ack.error = "Maximum concurrent terminal sessions reached";
    } else {
      session = std::make_shared<PtySession>();
      uint16_t num = 0;
      for (int tries = 0; tries < 65535; ++tries) {
        uint16_t cand = next_term_num_++;
        if (next_term_num_ == 0) next_term_num_ = 1;
        if (cand == 0) continue;
        if (sessions_.find(cand) == sessions_.end()) {
          num = cand;
          break;
        }
      }
      if (num == 0) {
        session.reset();
        ack.ok = false;
        ack.error = "No available terminal slot";
      } else {
        session->summary.term_num = num;
        session->summary.term_id = "term-" + std::to_string(next_id_seq_++);

        std::string spawn_err;
        if (!SpawnHostPty(*session, *req, default_shell_, spawn_err)) {
          session.reset();
          ack.ok = false;
          ack.error = spawn_err;
        } else {
          // Wire VT callbacks BEFORE publishing session into sessions_ so concurrent
          // callers (e.g. ShutdownAll / HandleClose) can never race on setup.
          // DSR replies are queued under io_mutex and flushed after io_mutex unlocks.
          PtySession* raw_session = session.get();
          session->vt->SetCallbacks(
              [raw_session](std::string_view reply) {
                if (!reply.empty()) {
                  raw_session->pending_dsr_replies.emplace_back(reply.data(), reply.size());
                }
              },
              [raw_session](std::string_view clip) {
                if (!clip.empty()) {
                  raw_session->pending_osc_clips.emplace_back(clip.data(), clip.size());
                }
              },
              [raw_session](std::string_view new_title) {
                if (!new_title.empty()) {
                  raw_session->summary.dynamic_title.assign(new_title.data(), new_title.size());
                }
              },
              nullptr);
          session->vt->SetCwdCallback([raw_session](std::string_view new_cwd) {
            if (!new_cwd.empty()) {
              raw_session->summary.cwd.assign(new_cwd.data(), new_cwd.size());
            }
          });

          ViewerAttachment att;
          att.viewer_id = viewer_id;
          att.sent_offset = 0;
          att.acked_offset = 0;
          att.window_bytes = static_cast<uint32_t>(kTerminalWindowBytes);
          session->viewers[viewer_id] = att;

          sessions_[num] = session;
          ack.ok = true;
          ack.summary = session->summary;
        }
      }
    }
  }

  if (!ack.ok || !session) {
    terminal_wire::Frame resp;
    resp.opcode = terminal_wire::Opcode::OpenAck;
    resp.payload = terminal_wire::EncodeOpenAck(ack);
    EmitFrame(viewer_id, resp);
    return;
  }

  terminal_wire::Frame resp;
  resp.opcode = terminal_wire::Opcode::OpenAck;
  resp.term_num = ack.summary.term_num;
  resp.payload = terminal_wire::EncodeOpenAck(ack);
  EmitFrame(viewer_id, resp);

  // Start reader_thread under stop_mutex so StopAndJoin() never races on assignment.
  {
    std::lock_guard<std::mutex> slock(session->stop_mutex);
    if (!session->stop_requested.load()) {
      session->reader_thread = std::thread([this, session]() { ReaderLoop(session); });
    }
  }
}

void HostPtyManager::HandleAttachReq(const std::string& viewer_id,
                                     const terminal_wire::Frame& frame) {
  const auto req = terminal_wire::DecodeAttachRequest(frame.payload);
  if (!req) {
    EmitError(viewer_id, frame.term_num, "Invalid terminal attach request");
    return;
  }

  std::shared_ptr<PtySession> session;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    session = req->term_id.empty() ? FindByNumLocked(frame.term_num)
                                   : FindByIdLocked(req->term_id);
  }
  terminal_wire::HydrateAck ack;
  if (!session) {
    ack.ok = false;
    ack.error = "Terminal session not found";
    terminal_wire::Frame resp;
    resp.opcode = terminal_wire::Opcode::HydrateAck;
    resp.term_num = frame.term_num;
    resp.payload = terminal_wire::EncodeHydrateAck(ack);
    EmitFrame(viewer_id, resp);
    return;
  }

  {
    std::lock_guard<std::mutex> lock(session->io_mutex);
    // Reconcile PTY geometry when re-attaching with explicit cols×rows and no
    // other viewer is actively using a different size.
    if (req->cols >= 4 && req->rows >= 2 &&
        (session->viewers.empty() ||
         (session->viewers.size() == 1 && session->viewers.count(viewer_id) == 1))) {
      if (req->cols != session->summary.cols || req->rows != session->summary.rows) {
        session->ResizePty(req->cols, req->rows);
      }
    }
    ack.ok = true;
    ack.summary = session->summary;
    ack.summary.stream_offset = session->total_written;

    // Dual-track zero-garble hydration:
    // 1. Fast delta replay if client's known_offset is still inside the 256 KiB ring.
    // 2. Full VT ANSI snapshot reconstruction otherwise (bounded strictly under kMaxTerminalFrameBytes).
    constexpr std::size_t kSafeHydrateCap = kMaxTerminalFrameBytes - 8192;
    if (req->known_offset > 0 && req->known_offset >= session->ring_base_offset &&
        req->known_offset <= session->total_written) {
      ack.hydrate_mode = "delta";
      const std::size_t start_idx =
          static_cast<std::size_t>(req->known_offset - session->ring_base_offset);
      if (start_idx < session->delta_ring.size()) {
        ack.data.assign(session->delta_ring.begin() + static_cast<std::ptrdiff_t>(start_idx),
                        session->delta_ring.end());
      }
    } else {
      ack.hydrate_mode = "vt_snapshot";
      if (session->vt) {
        ack.data = session->vt->SerializeAnsiSnapshot(500);
        if (ack.data.size() > kSafeHydrateCap) {
          ack.data = session->vt->SerializeAnsiSnapshot(200);
        }
        if (ack.data.size() > kSafeHydrateCap) {
          ack.data = session->vt->SerializeAnsiSnapshot(60);
        }
        if (ack.data.size() > kSafeHydrateCap) {
          ack.data = session->vt->SerializeAnsiSnapshot(0);
        }
        if (ack.data.size() > kSafeHydrateCap) {
          ack.data.resize(kSafeHydrateCap);
        }
      }
    }

    ViewerAttachment att;
    att.viewer_id = viewer_id;
    att.sent_offset = session->total_written;
    att.acked_offset = session->total_written;
    att.window_bytes = std::max<uint32_t>(req->window_bytes, 16 * 1024);
    session->viewers[viewer_id] = att;
  }

  terminal_wire::Frame resp;
  resp.opcode = terminal_wire::Opcode::HydrateAck;
  resp.term_num = ack.summary.term_num;
  resp.stream_offset = ack.summary.stream_offset;
  resp.payload = terminal_wire::EncodeHydrateAck(ack);
  EmitFrame(viewer_id, resp);
}

void HostPtyManager::HandleDataIn(const std::string&, const terminal_wire::Frame& frame) {
  std::shared_ptr<PtySession> session;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    session = FindByNumLocked(frame.term_num);
  }
  if (session && !frame.payload.empty()) {
    session->WriteInput(frame.payload.data(), frame.payload.size());
  }
}

void HostPtyManager::HandleWindowAck(const std::string& viewer_id,
                                     const terminal_wire::Frame& frame) {
  const auto ack = terminal_wire::DecodeWindowAck(frame.payload);
  if (!ack) return;
  std::shared_ptr<PtySession> session;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    session = FindByNumLocked(frame.term_num);
  }
  if (!session) return;
  std::vector<PendingFrame> out_frames;
  {
    std::lock_guard<std::mutex> lock(session->io_mutex);
    auto it = session->viewers.find(viewer_id);
    if (it == session->viewers.end()) return;
    it->second.acked_offset = std::max(it->second.acked_offset, ack->consumed_offset);
    it->second.window_bytes = std::max<uint32_t>(ack->window_bytes, 16 * 1024);
    FlushViewerOutputLocked(*session, it->second, out_frames);
  }
  EmitFrames(out_frames);
}

void HostPtyManager::HandleResize(const std::string&, const terminal_wire::Frame& frame) {
  const auto rz = terminal_wire::DecodeResize(frame.payload);
  if (!rz) return;
  std::shared_ptr<PtySession> session;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    session = FindByNumLocked(frame.term_num);
  }
  if (!session) return;
  std::lock_guard<std::mutex> lock(session->io_mutex);
  session->ResizePty(rz->cols, rz->rows);
}

void HostPtyManager::HandleSignal(const std::string&, uint16_t term_num, int32_t sig_code) {
  std::shared_ptr<PtySession> session;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    session = FindByNumLocked(term_num);
  }
  if (session) {
    session->SendSignal(sig_code);
  }
}

void HostPtyManager::HandleListReq(const std::string& viewer_id) {
  terminal_wire::Frame resp;
  resp.opcode = terminal_wire::Opcode::ListResp;
  resp.payload = terminal_wire::EncodeListResponse(ListSessions());
  EmitFrame(viewer_id, resp);
}

void HostPtyManager::HandleClose(const std::string& viewer_id, uint16_t term_num) {
  std::shared_ptr<PtySession> removed;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    auto it = sessions_.find(term_num);
    if (it != sessions_.end()) {
      removed = it->second;
      sessions_.erase(it);
    }
  }
  if (removed) {
    removed->StopAndJoin();
  }
  HandleListReq(viewer_id);
}

void HostPtyManager::OnViewerDisconnected(const std::string& viewer_id) {
  std::vector<std::shared_ptr<PtySession>> non_persistent_to_close;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    for (auto it = sessions_.begin(); it != sessions_.end();) {
      auto session = it->second;
      {
        std::lock_guard<std::mutex> io_lock(session->io_mutex);
        session->viewers.erase(viewer_id);
        if (!session->summary.persistent && session->viewers.empty()) {
          non_persistent_to_close.push_back(session);
          it = sessions_.erase(it);
          continue;
        }
      }
      ++it;
    }
  }
  for (auto& s : non_persistent_to_close) {
    s->StopAndJoin();
  }
}

std::vector<terminal_wire::SessionSummary> HostPtyManager::ListSessions() const {
  std::vector<terminal_wire::SessionSummary> out;
  std::lock_guard<std::mutex> lock(mutex_);
  for (const auto& [_, s] : sessions_) {
    std::lock_guard<std::mutex> io_lock(s->io_mutex);
    auto sum = s->summary;
    sum.stream_offset = s->total_written;
    out.push_back(std::move(sum));
  }
  return out;
}

void HostPtyManager::ShutdownAll() {
  std::map<uint16_t, std::shared_ptr<PtySession>> all;
  {
    std::lock_guard<std::mutex> lock(mutex_);
    all.swap(sessions_);
  }
  for (auto& [_, s] : all) {
    s->StopAndJoin();
  }
}

void HostPtyManager::FlushViewerOutputLocked(PtySession& session, ViewerAttachment& att,
                                             std::vector<PendingFrame>& out_frames) {
  constexpr std::size_t kMaxChunk = 16 * 1024;
  while (att.sent_offset < session.total_written) {
    const uint64_t in_flight =
        att.sent_offset >= att.acked_offset ? (att.sent_offset - att.acked_offset) : 0;
    if (in_flight >= att.window_bytes) break;

    if (att.sent_offset < session.ring_base_offset) {
      // Viewer fell behind the 256 KiB ring; resync with a bounded VT snapshot
      // and advance acked_offset so in_flight does not permanently deadlock the stream.
      constexpr std::size_t kSafeSnapCap = kMaxTerminalFrameBytes - 8192;
      std::string snap = session.vt ? session.vt->SerializeAnsiSnapshot(60) : std::string{};
      if (snap.size() > kSafeSnapCap && session.vt) {
        snap = session.vt->SerializeAnsiSnapshot(0);
      }
      if (snap.size() > kSafeSnapCap) snap.resize(kSafeSnapCap);
      att.sent_offset = session.total_written;
      att.acked_offset = session.total_written;
      terminal_wire::Frame f;
      f.opcode = terminal_wire::Opcode::DataOut;
      f.term_num = session.summary.term_num;
      f.stream_offset = att.sent_offset;
      f.payload = std::move(snap);
      out_frames.push_back(PendingFrame{att.viewer_id, std::move(f)});
      break;
    }

    const uint64_t avail = session.total_written - att.sent_offset;
    const uint64_t budget = att.window_bytes - in_flight;
    const std::size_t chunk_len = static_cast<std::size_t>(
        std::min<uint64_t>({avail, budget, kMaxChunk}));
    if (chunk_len == 0) break;

    const std::size_t idx =
        static_cast<std::size_t>(att.sent_offset - session.ring_base_offset);
    std::string payload(
        session.delta_ring.begin() + static_cast<std::ptrdiff_t>(idx),
        session.delta_ring.begin() + static_cast<std::ptrdiff_t>(idx + chunk_len));
    att.sent_offset += chunk_len;

    terminal_wire::Frame f;
    f.opcode = terminal_wire::Opcode::DataOut;
    f.term_num = session.summary.term_num;
    f.stream_offset = att.sent_offset;
    f.payload = std::move(payload);
    out_frames.push_back(PendingFrame{att.viewer_id, std::move(f)});
  }
}

void HostPtyManager::ReaderLoop(std::shared_ptr<PtySession> session) {
  char buf[8192];
  std::optional<int32_t> exit_code;
  std::string exit_reason = "eof";

  while (!session->stop_requested.load()) {
    std::ptrdiff_t n = 0;
#if defined(_WIN32)
    DWORD bytes_read = 0;
    if (!ReadFile(session->out_read, buf, sizeof(buf), &bytes_read, nullptr) || bytes_read == 0) {
      if (session->proc_handle != INVALID_HANDLE_VALUE) {
        WaitForSingleObject(session->proc_handle, 500);
        DWORD code = 0;
        if (GetExitCodeProcess(session->proc_handle, &code) && code != STILL_ACTIVE) {
          exit_code = static_cast<int32_t>(code);
        }
      }
      break;
    }
    n = static_cast<std::ptrdiff_t>(bytes_read);
#elif defined(CROSSDESK_HAS_POSIX_PTY)
    struct pollfd pfd{};
    pfd.fd = session->master_fd;
    pfd.events = POLLIN | POLLHUP;
    const int pr = poll(&pfd, 1, 100);
    if (pr == 0) {
      int status = 0;
      const pid_t pid = session->child_pid.load();
      if (pid > 0 && waitpid(pid, &status, WNOHANG) == pid) {
        if (WIFEXITED(status)) {
          exit_code = WEXITSTATUS(status);
        } else if (WIFSIGNALED(status)) {
          exit_code = 128 + WTERMSIG(status);
          exit_reason = "Terminated by signal " + std::to_string(WTERMSIG(status));
        }
        session->child_pid.store(-1);
        // Drain any remaining buffered output in master_fd before exiting.
        n = read(session->master_fd, buf, sizeof(buf));
        if (n <= 0) break;
      } else {
        continue;
      }
    } else if (pr < 0) {
      if (errno == EINTR) continue;
      break;
    } else {
      n = read(session->master_fd, buf, sizeof(buf));
      if (n <= 0) {
        if (n < 0 && (errno == EINTR || errno == EAGAIN)) continue;
        // Bounded non-blocking reap so StopAndJoin() never stalls on a lingering grandchild.
        const pid_t pid = session->child_pid.load();
        if (pid > 0) {
          int status = 0;
          for (int attempt = 0; attempt < 30 && !session->stop_requested.load(); ++attempt) {
            const pid_t wr = waitpid(pid, &status, WNOHANG);
            if (wr == pid) {
              if (WIFEXITED(status)) {
                exit_code = WEXITSTATUS(status);
              } else if (WIFSIGNALED(status)) {
                exit_code = 128 + WTERMSIG(status);
                exit_reason = "Terminated by signal " + std::to_string(WTERMSIG(status));
              }
              session->child_pid.store(-1);
              break;
            }
            if (wr < 0) {
              session->child_pid.store(-1);
              break;
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
          }
        }
        break;
      }
    }
#else
    break;
#endif

    if (n > 0) {
      std::vector<PendingFrame> out_frames;
      std::vector<std::string> dsr_replies;
      {
        std::lock_guard<std::mutex> lock(session->io_mutex);
        if (session->vt) {
          session->vt->Feed(std::string_view(buf, static_cast<std::size_t>(n)));
        }
        if (!session->pending_dsr_replies.empty()) {
          dsr_replies.swap(session->pending_dsr_replies);
        }
        if (!session->pending_osc_clips.empty()) {
          const uint16_t tnum = session->summary.term_num;
          for (const auto& clip : session->pending_osc_clips) {
            for (const auto& [vid, _] : session->viewers) {
              terminal_wire::Frame f;
              f.opcode = terminal_wire::Opcode::OscClipboard;
              f.term_num = tnum;
              f.payload = clip;
              out_frames.push_back(PendingFrame{vid, std::move(f)});
            }
          }
          session->pending_osc_clips.clear();
        }
        session->delta_ring.insert(session->delta_ring.end(), buf, buf + n);
        session->total_written += static_cast<uint64_t>(n);
        session->summary.stream_offset = session->total_written;
        while (session->delta_ring.size() > kDeltaRingCapacity) {
          const std::size_t drop = session->delta_ring.size() - kDeltaRingCapacity;
          session->delta_ring.erase(session->delta_ring.begin(),
                                    session->delta_ring.begin() + static_cast<std::ptrdiff_t>(drop));
          session->ring_base_offset += drop;
        }
        for (auto& [_, att] : session->viewers) {
          FlushViewerOutputLocked(*session, att, out_frames);
        }
      }
      for (const auto& reply : dsr_replies) {
        if (session->stop_requested.load()) break;
        session->WriteInput(reply.data(), reply.size());
      }
      if (!session->stop_requested.load()) {
        EmitFrames(out_frames);
      }
    }
  }

  session->alive.store(false);
  std::vector<std::string> notify_viewers;
  uint16_t tnum = 0;
  {
    std::lock_guard<std::mutex> lock(session->io_mutex);
    session->summary.state = "exited";
    session->summary.exit_code = exit_code;
    tnum = session->summary.term_num;
    for (const auto& [vid, _] : session->viewers) notify_viewers.push_back(vid);
  }
  if (!session->stop_requested.load()) {
    terminal_wire::Frame ex;
    ex.opcode = terminal_wire::Opcode::Exited;
    ex.term_num = tnum;
    ex.payload = terminal_wire::EncodeExited(exit_code, exit_reason);
    for (const auto& vid : notify_viewers) {
      EmitFrame(vid, ex);
    }

    std::vector<std::shared_ptr<PtySession>> pruned;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      pruned = PruneTombstonesLocked();
    }
    for (auto& old : pruned) {
      if (old.get() != session.get()) {
        old->StopAndJoin();
      }
    }
  }
}

std::vector<std::shared_ptr<HostPtyManager::PtySession>> HostPtyManager::PruneTombstonesLocked() {
  std::vector<uint16_t> exited_nums;
  for (const auto& [num, s] : sessions_) {
    if (!s->alive.load()) exited_nums.push_back(num);
  }
  std::vector<std::shared_ptr<PtySession>> pruned;
  while (exited_nums.size() > kMaxExitedTombstones) {
    auto it = sessions_.find(exited_nums.front());
    if (it != sessions_.end()) {
      pruned.push_back(std::move(it->second));
      sessions_.erase(it);
    }
    exited_nums.erase(exited_nums.begin());
  }
  return pruned;
}

std::shared_ptr<HostPtyManager::PtySession> HostPtyManager::FindByNumLocked(
    uint16_t term_num) const {
  auto it = sessions_.find(term_num);
  return it != sessions_.end() ? it->second : nullptr;
}

std::shared_ptr<HostPtyManager::PtySession> HostPtyManager::FindByIdLocked(
    const std::string& term_id) const {
  for (const auto& [_, s] : sessions_) {
    if (s->summary.term_id == term_id) return s;
  }
  return nullptr;
}

}  // namespace crossdesk::host_pty
