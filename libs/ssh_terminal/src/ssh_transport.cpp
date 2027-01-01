#include "ssh_terminal/ssh_transport.h"

#include <libssh2.h>
#include <libssh2_sftp.h>
#include <openssl/crypto.h>
#include <openssl/evp.h>
#include <openssl/sha.h>

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <deque>
#include <filesystem>
#include <fstream>
#include <map>
#include <sstream>
#include <thread>

#if defined(_WIN32)
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <winsock2.h>
#include <ws2tcpip.h>
using SocketFd = SOCKET;
constexpr SocketFd kInvalidSock = INVALID_SOCKET;
inline void CloseSock(SocketFd s) { if (s != INVALID_SOCKET) closesocket(s); }
inline void ShutdownSock(SocketFd s) { if (s != INVALID_SOCKET) shutdown(s, SD_BOTH); }
inline void ShutdownSockWrite(SocketFd s) { if (s != INVALID_SOCKET) shutdown(s, SD_SEND); }
inline void SetSockNonBlocking(SocketFd s, bool nb) {
  u_long mode = nb ? 1 : 0;
  ioctlsocket(s, FIONBIO, &mode);
}
inline bool LastSockWouldBlock() {
  int e = WSAGetLastError();
  return e == WSAEWOULDBLOCK || e == WSAEINTR;
}
inline ssize_t SendNoSigPipe(SocketFd s, const char* buf, std::size_t len) {
  return send(s, buf, static_cast<int>(len), 0);
}
#else
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <unistd.h>
using SocketFd = int;
constexpr SocketFd kInvalidSock = -1;
inline void CloseSock(SocketFd s) { if (s >= 0) close(s); }
inline void ShutdownSock(SocketFd s) { if (s >= 0) shutdown(s, SHUT_RDWR); }
inline void ShutdownSockWrite(SocketFd s) { if (s >= 0) shutdown(s, SHUT_WR); }
inline void SetSockNonBlocking(SocketFd s, bool nb) {
  int flags = fcntl(s, F_GETFL, 0);
  if (flags < 0) return;
  fcntl(s, F_SETFL, nb ? (flags | O_NONBLOCK) : (flags & ~O_NONBLOCK));
}
inline bool LastSockWouldBlock() {
  return errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR;
}
inline ssize_t SendNoSigPipe(SocketFd s, const char* buf, std::size_t len) {
#if defined(MSG_NOSIGNAL)
  return send(s, buf, len, MSG_NOSIGNAL);
#else
  return send(s, buf, len, 0);
#endif
}
#endif

namespace crossdesk::ssh_term {

namespace {
std::mutex g_translator_mutex;
MessageTranslator g_translator;
}  // namespace

void SetMessageTranslator(MessageTranslator translator) {
  std::lock_guard<std::mutex> lock(g_translator_mutex);
  g_translator = std::move(translator);
}

std::string TrMsg(const std::string& key) {
  MessageTranslator fn;
  {
    std::lock_guard<std::mutex> lock(g_translator_mutex);
    fn = g_translator;
  }
  if (!fn) return key;
  std::string out = fn(key);
  return out.empty() ? key : out;
}

std::string FmtMsg(const std::string& key, std::initializer_list<std::string_view> args) {
  const std::string tpl = TrMsg(key);
  std::vector<std::string_view> values(args);
  std::string out;
  out.reserve(tpl.size() + 32);
  for (std::size_t i = 0; i < tpl.size();) {
    if (tpl[i] == '{') {
      std::size_t j = i + 1;
      while (j < tpl.size() && tpl[j] >= '0' && tpl[j] <= '9') ++j;
      if (j > i + 1 && j < tpl.size() && tpl[j] == '}') {
        const std::size_t idx = static_cast<std::size_t>(std::stoul(tpl.substr(i + 1, j - i - 1)));
        if (idx < values.size()) {
          out.append(values[idx].data(), values[idx].size());
          i = j + 1;
          continue;
        }
      }
    }
    out.push_back(tpl[i++]);
  }
  return out;
}

namespace {

void EnsureLibssh2Init() {
  static std::once_flag once;
  std::call_once(once, []() {
#if defined(_WIN32)
    WSADATA wsa{};
    WSAStartup(MAKEWORD(2, 2), &wsa);
#endif
    libssh2_init(0);
  });
}

void ZeroizeString(std::string& s) {
  if (!s.empty()) {
    OPENSSL_cleanse(s.data(), s.size());
    s.clear();
  }
}

void ZeroizeConfig(SshConnectConfig& cfg) {
  ZeroizeString(cfg.password);
  ZeroizeString(cfg.private_key_pem);
  ZeroizeString(cfg.private_key_passphrase);
  for (auto& hop : cfg.jump_hops) {
    ZeroizeString(hop.password);
    ZeroizeString(hop.private_key_pem);
    ZeroizeString(hop.private_key_passphrase);
  }
}

void ConfigureSocketOptions(SocketFd sock) {
  if (sock == kInvalidSock) return;
  int one = 1;
  setsockopt(sock, IPPROTO_TCP, TCP_NODELAY, reinterpret_cast<const char*>(&one),
             static_cast<int>(sizeof(one)));
  setsockopt(sock, SOL_SOCKET, SO_KEEPALIVE, reinterpret_cast<const char*>(&one),
             static_cast<int>(sizeof(one)));
#if defined(SO_NOSIGPIPE)
  setsockopt(sock, SOL_SOCKET, SO_NOSIGPIPE, reinterpret_cast<const char*>(&one),
             static_cast<int>(sizeof(one)));
#endif
#if defined(TCP_KEEPIDLE) && defined(TCP_KEEPINTVL) && defined(TCP_KEEPCNT)
  int idle = 30, intvl = 10, cnt = 3;
  setsockopt(sock, IPPROTO_TCP, TCP_KEEPIDLE, reinterpret_cast<const char*>(&idle),
             static_cast<int>(sizeof(idle)));
  setsockopt(sock, IPPROTO_TCP, TCP_KEEPINTVL, reinterpret_cast<const char*>(&intvl),
             static_cast<int>(sizeof(intvl)));
  setsockopt(sock, IPPROTO_TCP, TCP_KEEPCNT, reinterpret_cast<const char*>(&cnt),
             static_cast<int>(sizeof(cnt)));
#elif defined(TCP_KEEPALIVE)
  int idle = 30;
  setsockopt(sock, IPPROTO_TCP, TCP_KEEPALIVE, reinterpret_cast<const char*>(&idle),
             static_cast<int>(sizeof(idle)));
#endif
}

std::string HostKeyTypeName(int type) {
  switch (type) {
    case LIBSSH2_HOSTKEY_TYPE_RSA: return "ssh-rsa";
    case LIBSSH2_HOSTKEY_TYPE_DSS: return "ssh-dss";
    case LIBSSH2_HOSTKEY_TYPE_ECDSA_256: return "ecdsa-sha2-nistp256";
    case LIBSSH2_HOSTKEY_TYPE_ECDSA_384: return "ecdsa-sha2-nistp384";
    case LIBSSH2_HOSTKEY_TYPE_ECDSA_521: return "ecdsa-sha2-nistp521";
    case LIBSSH2_HOSTKEY_TYPE_ED25519: return "ssh-ed25519";
    default: return "unknown";
  }
}

std::string FormatDialError(const std::string& host, uint16_t port, int so_err, bool timed_out,
                            bool cancelled) {
  if (cancelled) return TrMsg("已取消连接");
  const std::string target = host + ":" + std::to_string(port);
  if (timed_out) {
    return FmtMsg("连接超时（{0}）：请检查主机 IP、端口与防火墙设置", {target});
  }
#if defined(_WIN32)
  if (so_err == WSAECONNREFUSED) {
    return FmtMsg("连接被拒绝（{0}）：请确认目标主机 SSH 服务已启动且端口正确", {target});
  }
  if (so_err == WSAETIMEDOUT) {
    return FmtMsg("连接超时（{0}）：网络不可达或防火墙拦截", {target});
  }
  if (so_err == WSAEHOSTUNREACH || so_err == WSAENETUNREACH) {
    return FmtMsg("网络不可达（{0}）：请检查当前网络或路由", {target});
  }
#else
  if (so_err == ECONNREFUSED) {
    return FmtMsg("连接被拒绝（{0}）：请确认目标主机 SSH 服务已启动且端口正确", {target});
  }
  if (so_err == ETIMEDOUT) {
    return FmtMsg("连接超时（{0}）：网络不可达或防火墙拦截", {target});
  }
  if (so_err == EHOSTUNREACH || so_err == ENETUNREACH) {
    return FmtMsg("网络不可达（{0}）：请检查当前网络或路由", {target});
  }
#endif
  return FmtMsg("无法连接到 {0}", {target}) +
         (so_err ? (" (errno=" + std::to_string(so_err) + ")") : "");
}

std::string SessionLastError(LIBSSH2_SESSION* session, const std::string& fallback) {
  if (!session) return fallback;
  char* emsg = nullptr;
  int elen = 0;
  const int code = libssh2_session_last_error(session, &emsg, &elen, 0);
  if (emsg && elen > 0) {
    std::string raw(emsg, static_cast<std::size_t>(elen));
    const std::string lower = ToLowerAscii(raw);
    if (lower.find("bcrypted without passphrase") != std::string::npos ||
        lower.find("passphrase") != std::string::npos) {
      return TrMsg("私钥受口令保护或口令错误，请填写正确的私钥口令");
    }
    if (lower.find("unable to extract public key") != std::string::npos ||
        (lower.find("invalid") != std::string::npos && lower.find("key") != std::string::npos)) {
      return TrMsg("私钥格式无效或不受支持（建议使用 OpenSSH Ed25519 / RSA PEM）");
    }
    return fallback + ": " + raw;
  }
  if (code == LIBSSH2_ERROR_TIMEOUT) return FmtMsg("{0}（握手超时）", {fallback});
  if (code == LIBSSH2_ERROR_KEX_FAILURE) return FmtMsg("{0}（密钥交换算法不兼容）", {fallback});
  return fallback;
}

std::string FormatSftpError(LIBSSH2_SFTP* sftp, const std::string& action) {
  if (!sftp) return action;
  const unsigned long fx = libssh2_sftp_last_error(sftp);
  switch (fx) {
    case LIBSSH2_FX_NO_SUCH_FILE: return FmtMsg("{0}：文件或目录不存在", {action});
    case LIBSSH2_FX_PERMISSION_DENIED: return FmtMsg("{0}：权限不足", {action});
    case LIBSSH2_FX_FILE_ALREADY_EXISTS: return FmtMsg("{0}：目标已存在", {action});
    case LIBSSH2_FX_WRITE_PROTECT: return FmtMsg("{0}：目标只读或受写保护", {action});
    case LIBSSH2_FX_NO_SPACE_ON_FILESYSTEM: return FmtMsg("{0}：远端磁盘空间不足", {action});
    case LIBSSH2_FX_FAILURE: return FmtMsg("{0}：操作失败（若为目录请确认目录为空）", {action});
    default:
      return fx > 0 ? (action + " (SFTP code " + std::to_string(fx) + ")") : action;
  }
}

std::filesystem::path PathFromUtf8(const std::string& utf8) {
#if defined(_WIN32)
  return std::filesystem::u8path(utf8);
#else
  return std::filesystem::path(utf8);
#endif
}

int64_t SteadyNowMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::steady_clock::now().time_since_epoch())
      .count();
}

int WaitSockets(const std::vector<SocketFd>& rfds,
                const std::vector<SocketFd>& wfds,
                int timeout_ms,
                bool check_except_win32 = false) {
#if defined(_WIN32)
  fd_set rset, wset, eset;
  FD_ZERO(&rset);
  FD_ZERO(&wset);
  FD_ZERO(&eset);
  bool any = false;
  for (SocketFd fd : rfds) {
    if (fd != kInvalidSock) {
      FD_SET(fd, &rset);
      any = true;
    }
  }
  for (SocketFd fd : wfds) {
    if (fd != kInvalidSock) {
      FD_SET(fd, &wset);
      if (check_except_win32) FD_SET(fd, &eset);
      any = true;
    }
  }
  if (!any) {
    if (timeout_ms > 0) std::this_thread::sleep_for(std::chrono::milliseconds(timeout_ms));
    return 0;
  }
  struct timeval tv{};
  tv.tv_sec = timeout_ms / 1000;
  tv.tv_usec = (timeout_ms % 1000) * 1000;
  return select(0, &rset, &wset, check_except_win32 ? &eset : nullptr, &tv);
#else
  (void)check_except_win32;
  std::vector<struct pollfd> pfds;
  pfds.reserve(rfds.size() + wfds.size());
  auto add_event = [&](SocketFd fd, short ev) {
    if (fd == kInvalidSock) return;
    for (auto& p : pfds) {
      if (p.fd == fd) {
        p.events |= ev;
        return;
      }
    }
    struct pollfd p{};
    p.fd = fd;
    p.events = ev;
    pfds.push_back(p);
  };
  for (SocketFd fd : rfds) add_event(fd, POLLIN);
  for (SocketFd fd : wfds) add_event(fd, POLLOUT);
  if (pfds.empty()) {
    if (timeout_ms > 0) std::this_thread::sleep_for(std::chrono::milliseconds(timeout_ms));
    return 0;
  }
  return poll(pfds.data(), static_cast<nfds_t>(pfds.size()), timeout_ms);
#endif
}

std::string ResolveSftpPathLocked(LIBSSH2_SFTP* sftp, const std::string& raw_path) {
  std::string resolved = TrimShellSpec(raw_path);
  std::replace(resolved.begin(), resolved.end(), '\\', '/');
  if (resolved.empty() || resolved == "." || resolved == "~") {
    char real_buf[4096]{};
    int rlen = libssh2_sftp_realpath(sftp, ".", real_buf, sizeof(real_buf) - 1);
    resolved = (rlen > 0) ? std::string(real_buf, static_cast<std::size_t>(rlen)) : "/";
    std::replace(resolved.begin(), resolved.end(), '\\', '/');
  } else if (resolved.rfind("~/", 0) == 0) {
    char real_buf[4096]{};
    int rlen = libssh2_sftp_realpath(sftp, ".", real_buf, sizeof(real_buf) - 1);
    std::string home = (rlen > 0) ? std::string(real_buf, static_cast<std::size_t>(rlen)) : "/";
    std::replace(home.begin(), home.end(), '\\', '/');
    const std::string sub = resolved.substr(2);
    const std::string sep = (!home.empty() && home.back() == '/') ? "" : "/";
    resolved = home + sep + sub;
  }
  auto is_windows_drive_root = [](const std::string& p) {
    if (p.size() == 4 && p[0] == '/' &&
        std::isalpha(static_cast<unsigned char>(p[1])) && p[2] == ':' && p[3] == '/') {
      return true;
    }
    if (p.size() == 3 &&
        std::isalpha(static_cast<unsigned char>(p[0])) && p[1] == ':' && p[2] == '/') {
      return true;
    }
    return false;
  };
  while (resolved.size() > 1 && resolved.back() == '/' && !is_windows_drive_root(resolved)) {
    resolved.pop_back();
  }
  return resolved.empty() ? "/" : resolved;
}

bool IsSafeSftpEntryName(std::string_view name) {
  if (name.empty() || name == "." || name == "..") return false;
  for (char c : name) {
    if (c == '/' || c == '\\' || c == '\0') return false;
  }
  if (name.find("..") != std::string_view::npos &&
      (name == ".." || name.rfind("../", 0) == 0 || name.find("/..") != std::string_view::npos)) {
    return false;
  }
  return true;
}

std::string ReadSmallKeyFile(const std::string& path) {
  if (path.empty()) return {};
  std::ifstream in(PathFromUtf8(ExpandHomePath(path)), std::ios::binary);
  if (!in.is_open()) return {};
  std::ostringstream ss;
  ss << in.rdbuf();
  return ss.str();
}

SocketFd DialTcp(const std::string& host, uint16_t port, int timeout_sec,
                 std::atomic<bool>* stop_flag,
                 std::atomic<SocketFd>* active_dial_sock,
                 std::string& err) {
  if (stop_flag && stop_flag->load()) {
    err = TrMsg("已取消连接");
    return kInvalidSock;
  }
  struct addrinfo hints{};
  hints.ai_family = AF_UNSPEC;
  hints.ai_socktype = SOCK_STREAM;
  const std::string port_str = std::to_string(port);
  struct addrinfo* res = nullptr;
  const int gai = getaddrinfo(host.c_str(), port_str.c_str(), &hints, &res);
  if (gai != 0 || !res) {
#if defined(_WIN32)
    const char* gai_msg = gai_strerrorA(gai);
#else
    const char* gai_msg = gai_strerror(gai);
#endif
    err = FmtMsg("域名解析失败（{0}）：{1}", {host, gai_msg ? std::string_view(gai_msg) : std::string_view(TrMsg("未知错误"))});
    return kInvalidSock;
  }

  int addr_count = 0;
  for (struct addrinfo* rp = res; rp != nullptr; rp = rp->ai_next) ++addr_count;
  const auto overall_deadline =
      std::chrono::steady_clock::now() + std::chrono::seconds(std::max(2, timeout_sec));
  const int per_addr_cap_sec = (addr_count > 1) ? std::min(std::max(2, timeout_sec), 6)
                                                : std::max(2, timeout_sec);

  SocketFd sock = kInvalidSock;
  int last_so_err = 0;
  bool any_timeout = false;

  for (struct addrinfo* rp = res; rp != nullptr; rp = rp->ai_next) {
    if (stop_flag && stop_flag->load()) break;
    const auto now = std::chrono::steady_clock::now();
    if (now >= overall_deadline) {
      any_timeout = true;
      break;
    }

    sock = socket(rp->ai_family, rp->ai_socktype, rp->ai_protocol);
    if (sock == kInvalidSock) continue;
    ConfigureSocketOptions(sock);
    SetSockNonBlocking(sock, true);
    if (active_dial_sock) active_dial_sock->store(sock);

    int rc = connect(sock, rp->ai_addr, static_cast<int>(rp->ai_addrlen));
    bool connected = (rc == 0);
    if (!connected) {
#if defined(_WIN32)
      int werr = WSAGetLastError();
      bool in_progress = (werr == WSAEWOULDBLOCK || werr == WSAEINPROGRESS);
      if (!in_progress) last_so_err = werr;
#else
      bool in_progress = (errno == EINPROGRESS);
      if (!in_progress) last_so_err = errno;
#endif
      if (in_progress) {
        const auto attempt_deadline =
            std::min(overall_deadline, now + std::chrono::seconds(per_addr_cap_sec));
        while (std::chrono::steady_clock::now() < attempt_deadline) {
          if (stop_flag && stop_flag->load()) break;
          const int sel = WaitSockets({}, {sock}, 100, /*check_except_win32=*/true);
          if (sel > 0) {
            int so_err = 0;
            socklen_t len = sizeof(so_err);
            getsockopt(sock, SOL_SOCKET, SO_ERROR, reinterpret_cast<char*>(&so_err), &len);
            if (so_err == 0) {
              connected = true;
            } else {
              last_so_err = so_err;
            }
            break;
          } else if (sel < 0) {
            break;
          }
        }
        if (!connected && last_so_err == 0 && !(stop_flag && stop_flag->load())) {
          any_timeout = true;
        }
      }
    }
    if (active_dial_sock) active_dial_sock->store(kInvalidSock);
    if (connected) {
      SetSockNonBlocking(sock, false);
      break;
    }
    CloseSock(sock);
    sock = kInvalidSock;
  }
  freeaddrinfo(res);
  if (sock == kInvalidSock) {
    err = FormatDialError(host, port, last_so_err, any_timeout,
                          stop_flag && stop_flag->load());
  }
  return sock;
}

// Creates a connected loopback TCP pair (a, b) working identically across all 5 platforms.
bool CreateLoopbackSocketPair(SocketFd& a, SocketFd& b) {
  a = kInvalidSock;
  b = kInvalidSock;
  SocketFd listener = socket(AF_INET, SOCK_STREAM, 0);
  if (listener == kInvalidSock) return false;
  struct sockaddr_in addr{};
  addr.sin_family = AF_INET;
  addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  addr.sin_port = 0;
  if (bind(listener, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) != 0 ||
      listen(listener, 1) != 0) {
    CloseSock(listener);
    return false;
  }
  socklen_t alen = sizeof(addr);
  if (getsockname(listener, reinterpret_cast<struct sockaddr*>(&addr), &alen) != 0) {
    CloseSock(listener);
    return false;
  }
  a = socket(AF_INET, SOCK_STREAM, 0);
  if (a == kInvalidSock) {
    CloseSock(listener);
    return false;
  }
  if (connect(a, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) != 0) {
    CloseSock(a);
    CloseSock(listener);
    a = kInvalidSock;
    return false;
  }
  struct sockaddr_in client_local{};
  socklen_t clen = sizeof(client_local);
  if (getsockname(a, reinterpret_cast<struct sockaddr*>(&client_local), &clen) != 0) {
    CloseSock(a);
    CloseSock(listener);
    a = kInvalidSock;
    return false;
  }
  struct sockaddr_in peer{};
  socklen_t plen = sizeof(peer);
  b = accept(listener, reinterpret_cast<struct sockaddr*>(&peer), &plen);
  CloseSock(listener);
  if (b == kInvalidSock || peer.sin_family != AF_INET ||
      peer.sin_addr.s_addr != htonl(INADDR_LOOPBACK) ||
      peer.sin_port != client_local.sin_port) {
    CloseSock(b);
    CloseSock(a);
    a = kInvalidSock;
    b = kInvalidSock;
    return false;
  }
  ConfigureSocketOptions(a);
  ConfigureSocketOptions(b);
  return true;
}

using Libssh2RecvFn = LIBSSH2_RECV_FUNC((*));

struct KbdInteractiveContext {
  std::string host;
  uint16_t port = 22;
  std::function<std::optional<std::vector<std::string>>(const SshAuthChallenge&)> cb;
  std::string fallback_password;
  bool allow_password_fallback = false;
  bool used_password_fallback = false;
  bool cancelled = false;
  Libssh2RecvFn orig_recv = nullptr;
  std::atomic<int64_t>* last_transport_rx_ms = nullptr;
};

LIBSSH2_RECV_FUNC(TrackingRecvCallback) {
  auto* ctx = static_cast<KbdInteractiveContext*>(abstract ? *abstract : nullptr);
  ssize_t rc = -1;
  if (ctx && ctx->orig_recv) {
    rc = ctx->orig_recv(socket, buffer, length, flags, abstract);
  } else {
    rc = recv(socket, static_cast<char*>(buffer), static_cast<int>(length), flags);
  }
  if (rc > 0 && ctx && ctx->last_transport_rx_ms) {
    ctx->last_transport_rx_ms->store(SteadyNowMs(), std::memory_order_relaxed);
  }
  return rc;
}

void InstallRecvTracker(LIBSSH2_SESSION* sess, KbdInteractiveContext& ctx,
                        std::atomic<int64_t>* rx_ms_target) {
  ctx.last_transport_rx_ms = rx_ms_target;
  if (rx_ms_target) {
    rx_ms_target->store(SteadyNowMs(), std::memory_order_relaxed);
  }
  libssh2_cb_generic* prev = libssh2_session_callback_set2(
      sess, LIBSSH2_CALLBACK_RECV,
      reinterpret_cast<libssh2_cb_generic*>(&TrackingRecvCallback));
  ctx.orig_recv = reinterpret_cast<Libssh2RecvFn>(prev);
}

void Libssh2KbdCallback(const char* name, int name_len,
                        const char* instruction, int instruction_len,
                        int num_prompts,
                        const LIBSSH2_USERAUTH_KBDINT_PROMPT* prompts,
                        LIBSSH2_USERAUTH_KBDINT_RESPONSE* responses,
                        void** abstract) {
  auto* ctx = static_cast<KbdInteractiveContext*>(abstract ? *abstract : nullptr);
  if (!ctx || num_prompts <= 0) return;

  SshAuthChallenge ch;
  ch.host = ctx->host;
  ch.port = ctx->port;
  ch.name.assign(name ? name : "", name_len > 0 ? static_cast<std::size_t>(name_len) : 0);
  ch.instruction.assign(instruction ? instruction : "",
                        instruction_len > 0 ? static_cast<std::size_t>(instruction_len) : 0);
  ch.prompts.reserve(static_cast<std::size_t>(num_prompts));
  for (int i = 0; i < num_prompts; ++i) {
    SshKbdPrompt p;
    p.text.assign(reinterpret_cast<const char*>(prompts[i].text), prompts[i].length);
    p.echo = (prompts[i].echo != 0);
    ch.prompts.push_back(std::move(p));
  }

  std::vector<std::string> answers;
  // Standard PAM Password mode: auto-supply password once for a single hidden prompt,
  // while still prompting interactively for multi-step / visible 2FA OTP challenges!
  if (ctx->allow_password_fallback && !ctx->used_password_fallback &&
      num_prompts == 1 && !ch.prompts[0].echo && !ctx->fallback_password.empty()) {
    ctx->used_password_fallback = true;
    answers.push_back(ctx->fallback_password);
  } else if (ctx->cb) {
    auto res = ctx->cb(ch);
    if (!res.has_value()) {
      ctx->cancelled = true;
      return;
    }
    answers = std::move(*res);
  } else if (!ctx->fallback_password.empty()) {
    answers.assign(static_cast<std::size_t>(num_prompts), ctx->fallback_password);
  }

  for (int i = 0; i < num_prompts; ++i) {
    const std::string& ans = i < static_cast<int>(answers.size()) ? answers[i] : std::string{};
    char* copy = static_cast<char*>(std::malloc(ans.size() + 1));
    if (copy) {
      std::memcpy(copy, ans.data(), ans.size());
      copy[ans.size()] = '\0';
      responses[i].text = copy;
      responses[i].length = static_cast<unsigned int>(ans.size());
    }
  }
  for (auto& a : answers) ZeroizeString(a);
}

bool TrySshAgentAuth(LIBSSH2_SESSION* session, const std::string& username, std::string& detail_out) {
  LIBSSH2_AGENT* agent = libssh2_agent_init(session);
  if (!agent) {
    detail_out = TrMsg("无法初始化 SSH Agent");
    return false;
  }
  bool ok = false;
  if (libssh2_agent_connect(agent) != 0) {
    detail_out = TrMsg("未检测到运行中的 SSH Agent");
  } else if (libssh2_agent_list_identities(agent) != 0) {
    detail_out = TrMsg("无法读取 SSH Agent 密钥列表");
  } else {
    struct libssh2_agent_publickey* identity = nullptr;
    struct libssh2_agent_publickey* prev_identity = nullptr;
    int tried = 0;
    while (true) {
      const int rc = libssh2_agent_get_identity(agent, &identity, prev_identity);
      if (rc == 1) break;
      if (rc < 0) break;
      ++tried;
      if (libssh2_agent_userauth(agent, username.c_str(), identity) == 0) {
        ok = true;
        break;
      }
      if (libssh2_userauth_authenticated(session)) {
        ok = true;
        break;
      }
      prev_identity = identity;
    }
    if (!ok) {
      detail_out = TrMsg(tried == 0 ? "SSH Agent 中没有已加载的密钥" : "SSH Agent 中的密钥均被服务端拒绝");
    }
  }
  libssh2_agent_disconnect(agent);
  libssh2_agent_free(agent);
  return ok;
}

bool AuthenticateSession(LIBSSH2_SESSION* session,
                         const std::string& username,
                         SshAuthKind auth_kind,
                         const std::string& password,
                         const std::string& private_key_pem,
                         const std::string& private_key_path,
                         const std::string& private_key_passphrase,
                         KbdInteractiveContext& kbd_ctx,
                         std::string& error_out) {
  const char* methods_c = libssh2_userauth_list(
      session, username.c_str(), static_cast<unsigned int>(username.size()));
  std::string methods = methods_c ? std::string(methods_c) : std::string{};
  if (libssh2_userauth_authenticated(session)) return true;

  auto refresh_methods_for_partial = [&]() -> bool {
    if (libssh2_userauth_authenticated(session)) return true;
    const char* next_m = libssh2_userauth_list(
        session, username.c_str(), static_cast<unsigned int>(username.size()));
    if (!next_m) return false;
    const std::string next_str(next_m);
    if (next_str != methods && !next_str.empty()) {
      methods = next_str;
      return true;  // Server accepted first factor and requests second factor!
    }
    return false;
  };

  auto try_second_factor = [&]() -> bool {
    if (methods.find("keyboard-interactive") != std::string::npos) {
      // Never auto-submit login password as a second factor (OTP / TOTP / Duo).
      kbd_ctx.allow_password_fallback = false;
      kbd_ctx.used_password_fallback = true;
      if (libssh2_userauth_keyboard_interactive(session, username.c_str(), &Libssh2KbdCallback) == 0 ||
          libssh2_userauth_authenticated(session)) {
        return true;
      }
      if (kbd_ctx.cancelled) {
        error_out = TrMsg("已取消二次验证");
        return false;
      }
    }
    if (!password.empty() && methods.find("password") != std::string::npos) {
      if (libssh2_userauth_password(session, username.c_str(), password.c_str()) == 0 ||
          libssh2_userauth_authenticated(session)) {
        return true;
      }
    }
    return libssh2_userauth_authenticated(session) != 0;
  };

  if (auth_kind == SshAuthKind::Agent) {
    std::string agent_err;
    if (TrySshAgentAuth(session, username, agent_err)) {
      if (libssh2_userauth_authenticated(session)) return true;
      if (refresh_methods_for_partial() && try_second_factor()) return true;
    }
    // Optional fallback to IdentityFile or standard Desktop ~/.ssh/id_* keys
    std::vector<std::string> key_candidates;
    if (!private_key_path.empty()) key_candidates.push_back(private_key_path);
    key_candidates.push_back("~/.ssh/id_ed25519");
    key_candidates.push_back("~/.ssh/id_ecdsa");
    key_candidates.push_back("~/.ssh/id_rsa");
    for (const auto& kp : key_candidates) {
      std::string pem = ReadSmallKeyFile(kp);
      if (pem.empty()) continue;
      const int rc = libssh2_userauth_publickey_frommemory(
          session, username.c_str(), username.size(),
          nullptr, 0, pem.data(), pem.size(),
          private_key_passphrase.empty() ? nullptr : private_key_passphrase.c_str());
      ZeroizeString(pem);
      if (rc == 0 || libssh2_userauth_authenticated(session)) return true;
      if (refresh_methods_for_partial() && try_second_factor()) return true;
    }
    error_out = FmtMsg("SSH Agent 认证失败（{0}）", {agent_err});
    return false;
  }

  if (auth_kind == SshAuthKind::PrivateKey) {
    std::string pem_buf = private_key_pem;
    if (pem_buf.empty() && !private_key_path.empty()) {
      pem_buf = ReadSmallKeyFile(private_key_path);
    }
    if (pem_buf.empty()) {
      error_out = TrMsg("私钥 PEM 为空，请粘贴私钥或选择密钥文件");
      return false;
    }
    const int rc = libssh2_userauth_publickey_frommemory(
        session, username.c_str(), username.size(),
        nullptr, 0,
        pem_buf.data(), pem_buf.size(),
        private_key_passphrase.empty() ? nullptr : private_key_passphrase.c_str());
    ZeroizeString(pem_buf);
    if (rc == 0 || libssh2_userauth_authenticated(session)) return true;
    if (refresh_methods_for_partial() && try_second_factor()) return true;
    if (!error_out.empty()) return false;
    error_out = SessionLastError(session, TrMsg("私钥认证失败"));
    return false;
  }

  if (auth_kind == SshAuthKind::KeyboardInteractive) {
    kbd_ctx.allow_password_fallback = false;
    const int rc = libssh2_userauth_keyboard_interactive(
        session, username.c_str(), &Libssh2KbdCallback);
    if (rc == 0 || libssh2_userauth_authenticated(session)) return true;
    if (kbd_ctx.cancelled) {
      error_out = TrMsg("已取消 2FA / 交互认证");
      return false;
    }
    error_out = SessionLastError(session, TrMsg("2FA / 交互认证失败"));
    return false;
  }

  // Password mode: try standard password auth, then PAM keyboard-interactive fallback
  // (plus automatic 2FA prompt if server asks a second OTP question after password).
  if (methods.empty() || methods.find("password") != std::string::npos) {
    if (libssh2_userauth_password(session, username.c_str(), password.c_str()) == 0 ||
        libssh2_userauth_authenticated(session)) {
      return true;
    }
    if (refresh_methods_for_partial() && try_second_factor()) return true;
  }
  if (methods.find("keyboard-interactive") != std::string::npos) {
    kbd_ctx.fallback_password = password;
    kbd_ctx.allow_password_fallback = true;
    kbd_ctx.used_password_fallback = false;
    if (libssh2_userauth_keyboard_interactive(
            session, username.c_str(), &Libssh2KbdCallback) == 0 ||
        libssh2_userauth_authenticated(session)) {
      return true;
    }
    if (kbd_ctx.cancelled) {
      error_out = TrMsg("已取消交互验证");
      return false;
    }
  }
  error_out = SessionLastError(session, TrMsg("密码认证失败，请核对用户名与密码"));
  return false;
}

struct JumpTunnelHandle {
  SocketFd outer_sock = kInvalidSock;
  LIBSSH2_SESSION* outer_session = nullptr;
  LIBSSH2_CHANNEL* direct_channel = nullptr;
  SocketFd pump_sock = kInvalidSock;
  std::unique_ptr<KbdInteractiveContext> kbd_ctx;
  std::atomic<int64_t> last_transport_rx_ms{0};
  std::atomic<bool> stop{false};
  std::thread pump_thread;

  void InterruptSockets() {
    stop.store(true);
    if (pump_sock != kInvalidSock) ShutdownSock(pump_sock);
    if (outer_sock != kInvalidSock) ShutdownSock(outer_sock);
  }

  ~JumpTunnelHandle() {
    // Signal and shutdown sockets FIRST, then join pump_thread BEFORE closing
    // any socket fd so the pump thread never operates on a closed/invalid fd.
    InterruptSockets();
    if (pump_thread.joinable()) pump_thread.join();
    if (pump_sock != kInvalidSock) {
      CloseSock(pump_sock);
      pump_sock = kInvalidSock;
    }
    if (direct_channel) {
      libssh2_channel_free(direct_channel);
      direct_channel = nullptr;
    }
    if (outer_session) {
      libssh2_session_disconnect(outer_session, "Closing jump hop");
      libssh2_session_free(outer_session);
      outer_session = nullptr;
    }
    if (outer_sock != kInvalidSock) {
      CloseSock(outer_sock);
      outer_sock = kInvalidSock;
    }
    if (kbd_ctx) ZeroizeString(kbd_ctx->fallback_password);
  }
};

// Opens a connected socket to (target_host:target_port), optionally chaining through 1..N ProxyJump hops.
SocketFd EstablishTransportSocket(
    const SshConnectConfig& cfg,
    std::vector<std::unique_ptr<JumpTunnelHandle>>& jump_handles,
    const std::function<std::optional<std::vector<std::string>>(const SshAuthChallenge&)>& kbd_cb,
    std::atomic<bool>* stop_flag,
    std::atomic<SocketFd>* active_dial_sock,
    std::optional<SshHostKeyPrompt>& host_key_prompt_out,
    std::string& error_out) {
  if (cfg.jump_hops.empty()) {
    return DialTcp(cfg.host, cfg.port, cfg.connect_timeout_sec, stop_flag, active_dial_sock, error_out);
  }

  bool committed = false;
  struct JumpRollback {
    bool& ok;
    std::vector<std::unique_ptr<JumpTunnelHandle>>& handles;
    ~JumpRollback() {
      if (!ok) handles.clear();
    }
  } rollback{committed, jump_handles};

  SocketFd current_sock = DialTcp(
      cfg.jump_hops[0].host, cfg.jump_hops[0].port, cfg.connect_timeout_sec,
      stop_flag, active_dial_sock, error_out);
  if (current_sock == kInvalidSock) return kInvalidSock;

  for (std::size_t i = 0; i < cfg.jump_hops.size(); ++i) {
    if (stop_flag && stop_flag->load()) {
      CloseSock(current_sock);
      error_out = TrMsg("已取消连接");
      return kInvalidSock;
    }
    const auto& hop = cfg.jump_hops[i];
    const std::string& next_host = (i + 1 < cfg.jump_hops.size()) ? cfg.jump_hops[i + 1].host : cfg.host;
    const uint16_t next_port = (i + 1 < cfg.jump_hops.size()) ? cfg.jump_hops[i + 1].port : cfg.port;

    auto handle = std::make_unique<JumpTunnelHandle>();
    handle->outer_sock = current_sock;
    handle->kbd_ctx = std::make_unique<KbdInteractiveContext>();
    handle->kbd_ctx->host = hop.host;
    handle->kbd_ctx->port = hop.port;
    handle->kbd_ctx->cb = kbd_cb;
    handle->kbd_ctx->fallback_password = hop.password;

    handle->outer_session = libssh2_session_init_ex(nullptr, nullptr, nullptr, handle->kbd_ctx.get());
    if (!handle->outer_session) {
      error_out = TrMsg("无法初始化跳板机 SSH 会话");
      return kInvalidSock;
    }
    InstallRecvTracker(handle->outer_session, *handle->kbd_ctx, &handle->last_transport_rx_ms);
    libssh2_session_set_timeout(handle->outer_session, cfg.connect_timeout_sec * 1000L);
    if (active_dial_sock) active_dial_sock->store(current_sock);
    const int hs = libssh2_session_handshake(handle->outer_session, current_sock);
    if (active_dial_sock) active_dial_sock->store(kInvalidSock);
    if (hs != 0) {
      error_out = SessionLastError(handle->outer_session, FmtMsg("跳板机 SSH 握手失败 ({0})", {hop.host}));
      return kInvalidSock;
    }

    std::size_t hk_len = 0;
    int hk_type = LIBSSH2_HOSTKEY_TYPE_UNKNOWN;
    const char* hk_raw = libssh2_session_hostkey(handle->outer_session, &hk_len, &hk_type);
    const std::string fp = SshTransport::ComputeHostKeyFingerprintSha256(hk_raw, hk_len);
    const std::string algo = HostKeyTypeName(hk_type);
    if (auto prompt = SshTransport::EvaluateTofuPolicy(
            hop.host, hop.port, algo, fp,
            hop.expected_fingerprint_sha256, hop.accept_fingerprint_sha256,
            static_cast<int32_t>(i))) {
      host_key_prompt_out = *prompt;
      error_out = TrMsg(prompt->is_changed ? "跳板机公钥指纹已变更" : "需要核对跳板机公钥指纹");
      return kInvalidSock;
    }

    if (!AuthenticateSession(handle->outer_session, hop.username, hop.auth_kind,
                             hop.password, hop.private_key_pem, hop.private_key_path,
                             hop.private_key_passphrase, *handle->kbd_ctx, error_out)) {
      error_out = FmtMsg("跳板机 ({0}) {1}", {hop.host, error_out});
      return kInvalidSock;
    }
    ZeroizeString(handle->kbd_ctx->fallback_password);

    handle->direct_channel = libssh2_channel_direct_tcpip_ex(
        handle->outer_session, next_host.c_str(), next_port, "127.0.0.1", 0);
    if (!handle->direct_channel) {
      error_out = SessionLastError(
          handle->outer_session,
          FmtMsg("跳板机 ({0}) 拒绝转发至 {1}（请检查 AllowTcpForwarding）",
                 {hop.host, next_host + ":" + std::to_string(next_port)}));
      return kInvalidSock;
    }

    SocketFd local_for_next = kInvalidSock;
    SocketFd local_for_pump = kInvalidSock;
    if (!CreateLoopbackSocketPair(local_for_next, local_for_pump)) {
      error_out = TrMsg("创建本地跳板隧道失败");
      return kInvalidSock;
    }
    handle->pump_sock = local_for_pump;
    SetSockNonBlocking(local_for_pump, true);
    libssh2_session_set_blocking(handle->outer_session, 0);
    if (cfg.keepalive_sec > 0) {
      libssh2_keepalive_config(handle->outer_session, 1, static_cast<unsigned int>(cfg.keepalive_sec));
    }

    JumpTunnelHandle* raw = handle.get();
    const int ka_sec = cfg.keepalive_sec;
    handle->pump_thread = std::thread([raw, ka_sec]() {
      char buf[16384];
      std::string to_sock;
      std::string to_chan;
      auto last_ka = std::chrono::steady_clock::now();
      int missed_ka = 0;

      while (!raw->stop.load()) {
        bool did_work = false;
        bool fatal = false;

        // Flush pending channel -> local socket bytes
        if (!to_sock.empty()) {
          ssize_t w = SendNoSigPipe(raw->pump_sock, to_sock.data(), to_sock.size());
          if (w > 0) {
            to_sock.erase(0, static_cast<std::size_t>(w));
            did_work = true;
          } else if (w < 0 && !LastSockWouldBlock()) {
            fatal = true;
          }
        }
        // Read channel -> local socket
        if (!fatal && to_sock.size() < 65536) {
          ssize_t n = libssh2_channel_read(raw->direct_channel, buf, sizeof(buf));
          if (n > 0) {
            to_sock.append(buf, static_cast<std::size_t>(n));
            did_work = true;
          } else if (n == 0 && libssh2_channel_eof(raw->direct_channel)) {
            fatal = true;
          } else if (n < 0 && n != LIBSSH2_ERROR_EAGAIN) {
            fatal = true;
          }
        }

        // Flush pending local socket -> channel bytes
        if (!fatal && !to_chan.empty()) {
          ssize_t w = libssh2_channel_write(raw->direct_channel, to_chan.data(), to_chan.size());
          if (w > 0) {
            to_chan.erase(0, static_cast<std::size_t>(w));
            did_work = true;
          } else if (w < 0 && w != LIBSSH2_ERROR_EAGAIN) {
            fatal = true;
          }
        }
        // Read local socket -> channel
        if (!fatal && to_chan.size() < 65536) {
          ssize_t r = recv(raw->pump_sock, buf, static_cast<int>(sizeof(buf)), 0);
          if (r > 0) {
            to_chan.append(buf, static_cast<std::size_t>(r));
            did_work = true;
          } else if (r == 0) {
            fatal = true;
          } else if (r < 0 && !LastSockWouldBlock()) {
            fatal = true;
          }
        }

        if (fatal) break;

        if (ka_sec > 0) {
          const auto now = std::chrono::steady_clock::now();
          if (std::chrono::duration_cast<std::chrono::seconds>(now - last_ka).count() >= ka_sec) {
            const int64_t rx_ms = raw->last_transport_rx_ms.load(std::memory_order_relaxed);
            if (SteadyNowMs() - rx_ms >= static_cast<int64_t>(ka_sec) * 1000LL) {
              if (++missed_ka >= 3) break;
            } else {
              missed_ka = 0;
            }
            int next_s = 0;
            const int rc = libssh2_keepalive_send(raw->outer_session, &next_s);
            if (rc < 0 && rc != LIBSSH2_ERROR_EAGAIN) break;
            last_ka = now;
          }
        }

        if (!did_work) {
          std::vector<SocketFd> rfds{raw->pump_sock, raw->outer_sock};
          std::vector<SocketFd> wfds;
          if (!to_sock.empty()) wfds.push_back(raw->pump_sock);
          if (!to_chan.empty()) wfds.push_back(raw->outer_sock);
          WaitSockets(rfds, wfds, 25);
        }
      }
      // Signal EOF to inner session without closing pump_sock (destructor closes after join).
      ShutdownSock(raw->pump_sock);
    });

    jump_handles.push_back(std::move(handle));
    current_sock = local_for_next;
  }

  committed = true;
  return current_sock;
}

}  // namespace

struct SshTransport::Impl {
  struct ForwardConn {
    SocketFd client_sock = kInvalidSock;
    LIBSSH2_CHANNEL* channel = nullptr;
    std::string to_channel;
    std::string to_client;
    bool client_eof = false;
    bool channel_eof = false;
    bool sent_channel_eof = false;
    bool sent_client_fin = false;
  };
  struct ActiveForward {
    PortForwardRule rule;
    SocketFd listen_sock = kInvalidSock;
    PortForwardStatus status;
    std::vector<ForwardConn> conns;
  };

  mutable std::mutex lifecycle_mutex;
  mutable std::mutex session_mutex;
  mutable std::mutex sftp_op_mutex;
  mutable std::mutex queue_mutex;
  mutable std::mutex wake_mutex;
  std::atomic<bool> stop_flag{false};
  std::atomic<bool> connected{false};
  std::atomic<bool> probe_requested{false};
  std::atomic<int64_t> last_transport_rx_ms{0};
  std::atomic<SocketFd> active_dial_sock{kInvalidSock};

  SocketFd sock = kInvalidSock;
  SocketFd wake_tx = kInvalidSock;
  SocketFd wake_rx = kInvalidSock;
  LIBSSH2_SESSION* session = nullptr;
  LIBSSH2_CHANNEL* shell_channel = nullptr;
  LIBSSH2_SFTP* sftp = nullptr;
  std::vector<std::unique_ptr<JumpTunnelHandle>> jump_handles;
  KbdInteractiveContext kbd_ctx;
  SshTransportCallbacks callbacks;
  std::thread worker;

  std::deque<std::string> pending_input;
  bool resize_pending = false;
  int pending_cols = 80;
  int pending_rows = 24;

  std::map<std::string, std::unique_ptr<ActiveForward>> forwards;

  void InitWakePair() {
    std::lock_guard<std::mutex> lock(wake_mutex);
    if (wake_rx != kInvalidSock) return;
    if (CreateLoopbackSocketPair(wake_tx, wake_rx)) {
      SetSockNonBlocking(wake_tx, true);
      SetSockNonBlocking(wake_rx, true);
    }
  }

  void WakeWorker() {
    std::lock_guard<std::mutex> lock(wake_mutex);
    if (wake_tx != kInvalidSock) {
      const char b = 1;
      (void)SendNoSigPipe(wake_tx, &b, 1);
    }
  }

  void DrainWake() {
    std::lock_guard<std::mutex> lock(wake_mutex);
    if (wake_rx == kInvalidSock) return;
    char tmp[64];
    while (recv(wake_rx, tmp, static_cast<int>(sizeof(tmp)), 0) > 0) {}
  }

  SocketFd WakeRxFd() const {
    std::lock_guard<std::mutex> lock(wake_mutex);
    return wake_rx;
  }

  void CleanupForwardsLocked() {
    for (auto& [_, fwd] : forwards) {
      for (auto& c : fwd->conns) {
        if (c.channel) libssh2_channel_free(c.channel);
        CloseSock(c.client_sock);
      }
      fwd->conns.clear();
      CloseSock(fwd->listen_sock);
      fwd->listen_sock = kInvalidSock;
      fwd->status.listening = false;
      fwd->status.active_connections = 0;
    }
    forwards.clear();
  }

  bool StartForwardLocked(const PortForwardRule& rule, std::string& error_out,
                          bool record_failure = false) {
    const std::string bind_host = rule.local_host.empty() ? "127.0.0.1" : rule.local_host;
    if (rule.id.empty() || rule.local_port == 0 || rule.remote_port == 0 || rule.remote_host.empty()) {
      error_out = TrMsg("端口转发规则参数无效");
      return false;
    }
    RemoveForwardLocked(rule.id);

    struct addrinfo hints{};
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_flags = AI_PASSIVE;
    const std::string port_str = std::to_string(rule.local_port);
    struct addrinfo* res = nullptr;
    const int gai = getaddrinfo(bind_host.c_str(), port_str.c_str(), &hints, &res);

    SocketFd ls = kInvalidSock;
    if (gai == 0 && res) {
      for (int pass = 0; pass < 2 && ls == kInvalidSock; ++pass) {
        for (struct addrinfo* rp = res; rp != nullptr; rp = rp->ai_next) {
          // Prefer IPv4 on first pass for "localhost" compatibility, then IPv6.
          if (pass == 0 && rp->ai_family != AF_INET) continue;
          if (pass == 1 && rp->ai_family == AF_INET) continue;
          SocketFd cand = socket(rp->ai_family, rp->ai_socktype, rp->ai_protocol);
          if (cand == kInvalidSock) continue;
#if defined(_WIN32)
          int exclusive = 1;
          setsockopt(cand, SOL_SOCKET, SO_EXCLUSIVEADDRUSE,
                     reinterpret_cast<const char*>(&exclusive),
                     static_cast<int>(sizeof(exclusive)));
#else
          int reuse = 1;
          setsockopt(cand, SOL_SOCKET, SO_REUSEADDR,
                     reinterpret_cast<const char*>(&reuse),
                     static_cast<int>(sizeof(reuse)));
#endif
          if (bind(cand, rp->ai_addr, static_cast<int>(rp->ai_addrlen)) == 0 &&
              listen(cand, 16) == 0) {
            ls = cand;
            break;
          }
          CloseSock(cand);
        }
      }
      freeaddrinfo(res);
    }

    auto af = std::make_unique<ActiveForward>();
    af->rule = rule;
    af->listen_sock = ls;
    af->status.rule_id = rule.id;
    af->status.label = rule.label;
    af->status.local_host = bind_host;
    af->status.local_port = rule.local_port;
    af->status.remote_host = rule.remote_host;
    af->status.remote_port = rule.remote_port;

    if (ls == kInvalidSock) {
      error_out = FmtMsg("无法监听本地端口 {0}（端口可能已被占用或地址无效）",
                         {bind_host + ":" + std::to_string(rule.local_port)});
      if (record_failure) {
        af->status.listening = false;
        af->status.error = error_out;
        forwards[rule.id] = std::move(af);
      }
      return false;
    }

    SetSockNonBlocking(ls, true);
    af->status.listening = true;
    forwards[rule.id] = std::move(af);
    WakeWorker();
    return true;
  }

  bool RemoveForwardLocked(const std::string& rule_id) {
    auto it = forwards.find(rule_id);
    if (it == forwards.end()) return false;
    for (auto& c : it->second->conns) {
      if (c.channel) libssh2_channel_free(c.channel);
      CloseSock(c.client_sock);
    }
    CloseSock(it->second->listen_sock);
    forwards.erase(it);
    return true;
  }

  void PumpForwardsLocked(bool& did_work) {
    if (!session) return;
    char buf[16384];
    for (auto& [_, fwd] : forwards) {
      if (fwd->listen_sock == kInvalidSock) continue;
      SocketFd client = accept(fwd->listen_sock, nullptr, nullptr);
      if (client != kInvalidSock) {
        did_work = true;
        ConfigureSocketOptions(client);
        SetSockNonBlocking(client, true);
        libssh2_session_set_blocking(session, 1);
        LIBSSH2_CHANNEL* ch = libssh2_channel_direct_tcpip_ex(
            session, fwd->rule.remote_host.c_str(), fwd->rule.remote_port,
            fwd->status.local_host.c_str(), fwd->rule.local_port);
        libssh2_session_set_blocking(session, 0);
        if (ch) {
          fwd->status.error.clear();
          fwd->conns.push_back(ForwardConn{client, ch, {}, {}, false, false, false, false});
          fwd->status.active_connections = static_cast<uint32_t>(fwd->conns.size());
        } else {
          CloseSock(client);
          fwd->status.error = SessionLastError(session, TrMsg("远端目标拒绝转发连接"));
        }
      }

      for (auto it = fwd->conns.begin(); it != fwd->conns.end();) {
        bool fatal = false;

        // 1. Flush buffered client -> channel bytes without dropping on EAGAIN
        if (!it->to_channel.empty()) {
          ssize_t w = libssh2_channel_write(it->channel, it->to_channel.data(), it->to_channel.size());
          if (w > 0) {
            it->to_channel.erase(0, static_cast<std::size_t>(w));
            fwd->status.bytes_tx += static_cast<uint64_t>(w);
            did_work = true;
          } else if (w < 0 && w != LIBSSH2_ERROR_EAGAIN) {
            fatal = true;
          }
        }
        if (!fatal && !it->client_eof && it->to_channel.size() < 65536) {
          ssize_t r = recv(it->client_sock, buf, static_cast<int>(sizeof(buf)), 0);
          if (r > 0) {
            it->to_channel.append(buf, static_cast<std::size_t>(r));
            did_work = true;
            ssize_t w = libssh2_channel_write(it->channel, it->to_channel.data(), it->to_channel.size());
            if (w > 0) {
              it->to_channel.erase(0, static_cast<std::size_t>(w));
              fwd->status.bytes_tx += static_cast<uint64_t>(w);
            } else if (w < 0 && w != LIBSSH2_ERROR_EAGAIN) {
              fatal = true;
            }
          } else if (r == 0) {
            it->client_eof = true;
          } else if (r < 0 && !LastSockWouldBlock()) {
            fatal = true;
          }
        }
        if (!fatal && it->client_eof && it->to_channel.empty() && !it->sent_channel_eof) {
          const int eof_rc = libssh2_channel_send_eof(it->channel);
          if (eof_rc == 0) {
            it->sent_channel_eof = true;
            did_work = true;
          } else if (eof_rc != LIBSSH2_ERROR_EAGAIN) {
            fatal = true;
          }
        }

        // 2. Flush buffered channel -> client bytes without dropping on partial send / EAGAIN
        if (!fatal && !it->to_client.empty()) {
          ssize_t w = SendNoSigPipe(it->client_sock, it->to_client.data(), it->to_client.size());
          if (w > 0) {
            it->to_client.erase(0, static_cast<std::size_t>(w));
            did_work = true;
          } else if (w < 0 && !LastSockWouldBlock()) {
            fatal = true;
          }
        }
        if (!fatal && !it->channel_eof && it->to_client.size() < 65536) {
          ssize_t n = libssh2_channel_read(it->channel, buf, sizeof(buf));
          if (n > 0) {
            did_work = true;
            fwd->status.bytes_rx += static_cast<uint64_t>(n);
            it->to_client.append(buf, static_cast<std::size_t>(n));
            ssize_t w = SendNoSigPipe(it->client_sock, it->to_client.data(), it->to_client.size());
            if (w > 0) {
              it->to_client.erase(0, static_cast<std::size_t>(w));
            } else if (w < 0 && !LastSockWouldBlock()) {
              fatal = true;
            }
          } else if (n == 0 && libssh2_channel_eof(it->channel)) {
            it->channel_eof = true;
          } else if (n < 0 && n != LIBSSH2_ERROR_EAGAIN) {
            fatal = true;
          }
        }
        if (!fatal && it->channel_eof && it->to_client.empty() && !it->sent_client_fin) {
          ShutdownSockWrite(it->client_sock);
          it->sent_client_fin = true;
          did_work = true;
        }

        const bool both_done = it->client_eof && it->channel_eof &&
                               it->to_channel.empty() && it->to_client.empty();
        if (fatal || both_done) {
          if (it->channel) libssh2_channel_free(it->channel);
          CloseSock(it->client_sock);
          it = fwd->conns.erase(it);
        } else {
          ++it;
        }
      }
      fwd->status.active_connections = static_cast<uint32_t>(fwd->conns.size());
    }
  }

  LIBSSH2_SFTP* EnsureSftpLocked(std::string& error_out) {
    if (!session || !connected.load()) {
      error_out = TrMsg("SSH 会话未连接");
      return nullptr;
    }
    if (sftp) return sftp;
    libssh2_session_set_blocking(session, 1);
    sftp = libssh2_sftp_init(session);
    libssh2_session_set_blocking(session, 0);
    if (!sftp) {
      error_out = SessionLastError(session, TrMsg("无法在远端主机初始化 SFTP 子系统"));
    }
    return sftp;
  }

  void CleanupSession() {
    connected.store(false);
    probe_requested.store(false);
    {
      std::lock_guard<std::mutex> qlock(queue_mutex);
      pending_input.clear();
      resize_pending = false;
    }
    // Serialize against any in-flight chunked SFTP operation before tearing down sftp/session.
    std::lock_guard<std::mutex> sftp_lock(sftp_op_mutex);
    std::lock_guard<std::mutex> lock(session_mutex);
    CleanupForwardsLocked();
    if (sftp) {
      libssh2_session_set_blocking(session, 1);
      libssh2_sftp_shutdown(sftp);
      sftp = nullptr;
    }
    if (shell_channel) {
      libssh2_session_set_blocking(session, 1);
      libssh2_channel_close(shell_channel);
      libssh2_channel_free(shell_channel);
      shell_channel = nullptr;
    }
    if (session) {
      libssh2_session_disconnect(session, "Disconnected by CrossDesk");
      libssh2_session_free(session);
      session = nullptr;
    }
    CloseSock(sock);
    sock = kInvalidSock;
    jump_handles.clear();
    ZeroizeString(kbd_ctx.fallback_password);
    {
      std::lock_guard<std::mutex> wlock(wake_mutex);
      CloseSock(wake_tx);
      CloseSock(wake_rx);
      wake_tx = kInvalidSock;
      wake_rx = kInvalidSock;
    }
  }
};

SshTransport::SshTransport() : impl_(std::make_shared<Impl>()) {
  EnsureLibssh2Init();
}

SshTransport::~SshTransport() { Disconnect(); }

std::string SshTransport::ComputeHostKeyFingerprintSha256(const char* raw_key, std::size_t len) {
  if (!raw_key || len == 0) return {};
  unsigned char hash[SHA256_DIGEST_LENGTH];
  SHA256(reinterpret_cast<const unsigned char*>(raw_key), len, hash);
  char b64[64]{};
  const int encoded_len = EVP_EncodeBlock(reinterpret_cast<unsigned char*>(b64), hash, SHA256_DIGEST_LENGTH);
  std::string out = "SHA256:";
  if (encoded_len > 0) {
    out.append(b64, static_cast<std::size_t>(encoded_len));
    while (!out.empty() && out.back() == '=') out.pop_back();
  }
  return out;
}

std::optional<SshHostKeyPrompt> SshTransport::EvaluateTofuPolicy(
    const std::string& host, uint16_t port,
    const std::string& algorithm, const std::string& actual_fp,
    const std::string& expected_fp, const std::string& accept_fp,
    int32_t jump_hop_index) {
  auto trim = [](std::string s) {
    while (!s.empty() && std::isspace(static_cast<unsigned char>(s.front()))) s.erase(s.begin());
    while (!s.empty() && std::isspace(static_cast<unsigned char>(s.back()))) s.pop_back();
    return s;
  };
  const std::string exp = trim(expected_fp);
  const std::string acc = trim(accept_fp);
  const std::string act = trim(actual_fp);
  if (!exp.empty()) {
    if (exp == act || (!acc.empty() && acc == act)) return std::nullopt;
    SshHostKeyPrompt p;
    p.is_changed = true;
    p.jump_hop_index = jump_hop_index;
    p.host = host;
    p.port = port;
    p.algorithm = algorithm;
    p.fingerprint_sha256 = act;
    p.expected_fingerprint_sha256 = exp;
    return p;
  }
  if (!acc.empty() && acc == act) return std::nullopt;
  SshHostKeyPrompt p;
  p.is_changed = false;
  p.jump_hop_index = jump_hop_index;
  p.host = host;
  p.port = port;
  p.algorithm = algorithm;
  p.fingerprint_sha256 = act;
  return p;
}

SshTestResult SshTransport::TestConnection(
    SshConnectConfig config,
    std::function<std::optional<std::vector<std::string>>(const SshAuthChallenge&)> on_kbd_interactive) {
  EnsureLibssh2Init();
  SshTestResult result;
  const auto t0 = std::chrono::steady_clock::now();

  KbdInteractiveContext kbd_ctx;
  kbd_ctx.host = config.host;
  kbd_ctx.port = config.port;
  kbd_ctx.cb = on_kbd_interactive;
  kbd_ctx.fallback_password = config.password;
  std::vector<std::unique_ptr<JumpTunnelHandle>> jumps;
  std::optional<SshHostKeyPrompt> prompt;
  std::string err;

  SocketFd sock = EstablishTransportSocket(
      config, jumps, on_kbd_interactive, nullptr, nullptr, prompt, err);
  if (sock == kInvalidSock) {
    result.error = err;
    result.host_key_prompt = prompt;
    ZeroizeConfig(config);
    ZeroizeString(kbd_ctx.fallback_password);
    return result;
  }

  LIBSSH2_SESSION* sess = libssh2_session_init_ex(nullptr, nullptr, nullptr, &kbd_ctx);
  if (!sess) {
    CloseSock(sock);
    result.error = TrMsg("libssh2 会话初始化失败");
    ZeroizeConfig(config);
    ZeroizeString(kbd_ctx.fallback_password);
    return result;
  }
  libssh2_session_set_timeout(sess, config.connect_timeout_sec * 1000L);
  if (libssh2_session_handshake(sess, sock) != 0) {
    result.error = SessionLastError(sess, TrMsg("SSH 握手失败"));
    libssh2_session_free(sess);
    CloseSock(sock);
    ZeroizeConfig(config);
    ZeroizeString(kbd_ctx.fallback_password);
    return result;
  }

  std::size_t hk_len = 0;
  int hk_type = LIBSSH2_HOSTKEY_TYPE_UNKNOWN;
  const char* hk_raw = libssh2_session_hostkey(sess, &hk_len, &hk_type);
  result.fingerprint_sha256 = ComputeHostKeyFingerprintSha256(hk_raw, hk_len);
  result.algorithm = HostKeyTypeName(hk_type);

  if (auto tofu = EvaluateTofuPolicy(config.host, config.port, result.algorithm,
                                     result.fingerprint_sha256,
                                     config.expected_fingerprint_sha256,
                                     config.accept_fingerprint_sha256, -1)) {
    result.host_key_prompt = *tofu;
    result.error = TrMsg(tofu->is_changed ? "主机公钥指纹已变更" : "需要核对主机公钥指纹");
    libssh2_session_disconnect(sess, "Host key verification pending");
    libssh2_session_free(sess);
    CloseSock(sock);
    ZeroizeConfig(config);
    ZeroizeString(kbd_ctx.fallback_password);
    return result;
  }

  if (!AuthenticateSession(sess, config.username, config.auth_kind,
                           config.password, config.private_key_pem, config.private_key_path,
                           config.private_key_passphrase, kbd_ctx, err)) {
    result.error = err;
  } else {
    result.ok = true;
    result.latency_ms = static_cast<int>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - t0).count());
  }

  libssh2_session_disconnect(sess, "Connection test complete");
  libssh2_session_free(sess);
  CloseSock(sock);
  ZeroizeConfig(config);
  ZeroizeString(kbd_ctx.fallback_password);
  return result;
}

void SshTransport::Connect(SshConnectConfig config, SshTransportCallbacks callbacks) {
  Disconnect();
  std::lock_guard<std::mutex> life_lock(impl_->lifecycle_mutex);
  impl_->stop_flag.store(false);
  impl_->probe_requested.store(false);
  impl_->callbacks = std::move(callbacks);
  impl_->InitWakePair();

  std::shared_ptr<Impl> self = impl_;
  impl_->worker = std::thread([self, cfg = std::move(config)]() mutable {
    self->kbd_ctx = KbdInteractiveContext{};
    self->kbd_ctx.host = cfg.host;
    self->kbd_ctx.port = cfg.port;
    self->kbd_ctx.cb = self->callbacks.on_kbd_interactive;
    self->kbd_ctx.fallback_password = cfg.password;

    // Ensure any jump handles created during Connect() are cleaned up on every early exit
    // before CleanupSession() takes over at the end of the worker loop.
    bool entered_main_loop = false;
    struct EarlyJumpGuard {
      bool& entered;
      std::shared_ptr<Impl> s;
      ~EarlyJumpGuard() {
        if (!entered) {
          std::lock_guard<std::mutex> lock(s->session_mutex);
          s->jump_handles.clear();
          ZeroizeString(s->kbd_ctx.fallback_password);
        }
      }
    } early_guard{entered_main_loop, self};

    std::string err;
    std::optional<SshHostKeyPrompt> prompt;
    std::vector<std::unique_ptr<JumpTunnelHandle>> local_jumps;
    SocketFd sock = EstablishTransportSocket(
        cfg, local_jumps, self->callbacks.on_kbd_interactive,
        &self->stop_flag, &self->active_dial_sock, prompt, err);
    if (sock == kInvalidSock) {
      ZeroizeConfig(cfg);
      ZeroizeString(self->kbd_ctx.fallback_password);
      if (self->stop_flag.load()) return;
      if (prompt && self->callbacks.on_host_key_prompt) {
        self->callbacks.on_host_key_prompt(*prompt);
      } else if (self->callbacks.on_disconnected) {
        self->callbacks.on_disconnected(err);
      }
      return;
    }
    {
      std::lock_guard<std::mutex> lock(self->session_mutex);
      self->jump_handles = std::move(local_jumps);
    }

    LIBSSH2_SESSION* sess = libssh2_session_init_ex(nullptr, nullptr, nullptr, &self->kbd_ctx);
    if (!sess) {
      CloseSock(sock);
      ZeroizeConfig(cfg);
      ZeroizeString(self->kbd_ctx.fallback_password);
      if (!self->stop_flag.load() && self->callbacks.on_disconnected) {
        self->callbacks.on_disconnected(TrMsg("libssh2 会话初始化失败"));
      }
      return;
    }
    InstallRecvTracker(sess, self->kbd_ctx, &self->last_transport_rx_ms);
    libssh2_session_set_timeout(sess, cfg.connect_timeout_sec * 1000L);
    self->active_dial_sock.store(sock);
    const int hs = libssh2_session_handshake(sess, sock);
    self->active_dial_sock.store(kInvalidSock);
    if (hs != 0) {
      const std::string hs_err = SessionLastError(sess, TrMsg("SSH 握手失败"));
      libssh2_session_free(sess);
      CloseSock(sock);
      ZeroizeConfig(cfg);
      ZeroizeString(self->kbd_ctx.fallback_password);
      if (!self->stop_flag.load() && self->callbacks.on_disconnected) {
        self->callbacks.on_disconnected(hs_err);
      }
      return;
    }

    std::size_t hk_len = 0;
    int hk_type = LIBSSH2_HOSTKEY_TYPE_UNKNOWN;
    const char* hk_raw = libssh2_session_hostkey(sess, &hk_len, &hk_type);
    const std::string fp = ComputeHostKeyFingerprintSha256(hk_raw, hk_len);
    const std::string algo = HostKeyTypeName(hk_type);

    if (auto tofu = EvaluateTofuPolicy(cfg.host, cfg.port, algo, fp,
                                       cfg.expected_fingerprint_sha256,
                                       cfg.accept_fingerprint_sha256, -1)) {
      libssh2_session_disconnect(sess, "Host key verification required");
      libssh2_session_free(sess);
      CloseSock(sock);
      ZeroizeConfig(cfg);
      ZeroizeString(self->kbd_ctx.fallback_password);
      if (!self->stop_flag.load() && self->callbacks.on_host_key_prompt) {
        self->callbacks.on_host_key_prompt(*tofu);
      }
      return;
    }

    self->active_dial_sock.store(sock);
    const bool auth_ok = AuthenticateSession(
        sess, cfg.username, cfg.auth_kind,
        cfg.password, cfg.private_key_pem, cfg.private_key_path,
        cfg.private_key_passphrase, self->kbd_ctx, err);
    self->active_dial_sock.store(kInvalidSock);
    ZeroizeConfig(cfg);
    ZeroizeString(self->kbd_ctx.fallback_password);
    if (!auth_ok) {
      libssh2_session_disconnect(sess, "Auth failed");
      libssh2_session_free(sess);
      CloseSock(sock);
      if (!self->stop_flag.load() && self->callbacks.on_disconnected) {
        self->callbacks.on_disconnected(err);
      }
      return;
    }
    if (self->stop_flag.load()) {
      libssh2_session_disconnect(sess, "Cancelled");
      libssh2_session_free(sess);
      CloseSock(sock);
      return;
    }

    const char* remote_banner = libssh2_session_banner_get(sess);
    const bool remote_is_windows = IsWindowsSshBanner(remote_banner ? remote_banner : "");
    if (self->callbacks.on_remote_os_detected) {
      self->callbacks.on_remote_os_detected(remote_is_windows);
    }

    auto probe_remote_exec = [&](std::string_view candidate) -> bool {
      if (candidate.empty() || self->stop_flag.load()) return false;
      std::string probe_cmd;
      if (remote_is_windows) {
        const auto sep = candidate.find_last_of("\\/");
        if (sep != std::string_view::npos) {
          std::string dir(candidate.substr(0, sep));
          std::string file(candidate.substr(sep + 1));
          probe_cmd = "where.exe /Q \"" + dir + ":" + file + "\"";
        } else {
          probe_cmd = "where.exe /Q " + std::string(candidate);
        }
      } else {
        for (char c : candidate) {
          if (!std::isalnum(static_cast<unsigned char>(c)) &&
              c != '/' && c != '.' && c != '_' && c != '-' && c != '+') {
            return false;
          }
        }
        probe_cmd = "sh -c \"command -v " + std::string(candidate) + " >/dev/null 2>&1\"";
      }

      const long prev_timeout = libssh2_session_get_timeout(sess);
      libssh2_session_set_timeout(sess, 2500);
      LIBSSH2_CHANNEL* probe_ch = libssh2_channel_open_session(sess);
      if (!probe_ch) {
        libssh2_session_set_timeout(sess, prev_timeout);
        return false;
      }
      bool ok = false;
      if (libssh2_channel_exec(probe_ch, probe_cmd.c_str()) == 0) {
        char drain[512];
        while (libssh2_channel_read(probe_ch, drain, sizeof(drain)) > 0) {}
        while (libssh2_channel_read_stderr(probe_ch, drain, sizeof(drain)) > 0) {}
        libssh2_channel_wait_eof(probe_ch);
        libssh2_channel_close(probe_ch);
        libssh2_channel_wait_closed(probe_ch);
        ok = (libssh2_channel_get_exit_status(probe_ch) == 0);
      }
      libssh2_channel_free(probe_ch);
      libssh2_session_set_timeout(sess, prev_timeout);
      return ok;
    };

    const ResolvedSshShellPlan shell_plan =
        ResolveSshShellPlan(cfg.preferred_shell, remote_is_windows, probe_remote_exec);

    int cols = std::clamp(cfg.cols, 4, 1000);
    int rows = std::clamp(cfg.rows, 2, 500);
    {
      std::lock_guard<std::mutex> qlock(self->queue_mutex);
      if (self->resize_pending) {
        cols = std::clamp(self->pending_cols, 4, 1000);
        rows = std::clamp(self->pending_rows, 2, 500);
        self->resize_pending = false;
      }
    }

    auto open_pty_channel = [&]() -> LIBSSH2_CHANNEL* {
      LIBSSH2_CHANNEL* c = libssh2_channel_open_session(sess);
      if (!c) return nullptr;
      if (libssh2_channel_request_pty_ex(c, "xterm-256color", 14, nullptr, 0,
                                         cols, rows, 0, 0) != 0) {
        libssh2_channel_free(c);
        return nullptr;
      }
      return c;
    };

    LIBSSH2_CHANNEL* ch = open_pty_channel();
    bool launch_ok = false;
    if (ch) {
      if (shell_plan.use_exec && !shell_plan.exec_command.empty()) {
        launch_ok = (libssh2_channel_exec(ch, shell_plan.exec_command.c_str()) == 0);
        if (!launch_ok) {
          // RFC 4254 forbids reusing a channel after exec failed; open a fresh one for shell.
          libssh2_channel_close(ch);
          libssh2_channel_free(ch);
          ch = open_pty_channel();
          if (ch) launch_ok = (libssh2_channel_shell(ch) == 0);
        }
      } else {
        launch_ok = (libssh2_channel_shell(ch) == 0);
      }
    }
    if (!ch || !launch_ok) {
      const std::string pty_err = SessionLastError(sess, TrMsg("无法分配远端 PTY 或启动 Shell"));
      if (ch) libssh2_channel_free(ch);
      libssh2_session_disconnect(sess, "PTY/shell failed");
      libssh2_session_free(sess);
      CloseSock(sock);
      if (!self->stop_flag.load() && self->callbacks.on_disconnected) {
        self->callbacks.on_disconnected(pty_err);
      }
      return;
    }

    if (cfg.keepalive_sec > 0) {
      libssh2_keepalive_config(sess, 1, static_cast<unsigned int>(cfg.keepalive_sec));
    }
    libssh2_session_set_blocking(sess, 0);

    {
      std::lock_guard<std::mutex> lock(self->session_mutex);
      self->sock = sock;
      self->session = sess;
      self->shell_channel = ch;
      self->connected.store(true);
      for (const auto& rule : cfg.port_forwards) {
        if (rule.auto_start) {
          std::string fwd_err;
          self->StartForwardLocked(rule, fwd_err, /*record_failure=*/true);
        }
      }
    }
    entered_main_loop = true;

    if (self->callbacks.on_connected) {
      self->callbacks.on_connected(fp, algo);
    }

    // Defer startup_command until initial prompt output settles (180ms quiet window, 1.8s max cap)
    // and submit with "\r" so both POSIX shells and Windows ConPTY accept it cleanly.
    std::string pending_startup = cfg.startup_command;
    std::string outbound_buf;
    const auto connected_at = std::chrono::steady_clock::now();
    auto last_rx_at = connected_at;
    bool saw_initial_output = false;
    auto last_keepalive = connected_at;
    int keepalives_without_rx = 0;

    std::string disconnect_reason = TrMsg("会话已关闭");
    bool normal_exit = false;
    std::optional<int32_t> exit_code;
    char buf[16384];

    while (!self->stop_flag.load()) {
      bool did_work = false;
      std::string out_chunk;
      bool eof_hit = false;
      std::vector<SocketFd> poll_rfds;
      std::vector<SocketFd> poll_wfds;

      {
        std::lock_guard<std::mutex> lock(self->session_mutex);
        if (!self->session || !self->shell_channel) break;

        self->DrainWake();

        // Dispatch deferred startup command once prompt settles
        if (!pending_startup.empty()) {
          const auto now = std::chrono::steady_clock::now();
          const auto since_conn =
              std::chrono::duration_cast<std::chrono::milliseconds>(now - connected_at).count();
          const auto since_rx =
              std::chrono::duration_cast<std::chrono::milliseconds>(now - last_rx_at).count();
          if ((saw_initial_output && since_rx >= 180) || since_conn >= 1800) {
            std::lock_guard<std::mutex> qlock(self->queue_mutex);
            self->pending_input.push_back(pending_startup + "\r");
            pending_startup.clear();
          }
        }

        // 1. Drain outbound user keystrokes into persistent non-blocking buffer (no full-duplex deadlock)
        bool do_resize = false;
        int rcols = 80, rrows = 24;
        {
          std::lock_guard<std::mutex> qlock(self->queue_mutex);
          while (!self->pending_input.empty()) {
            outbound_buf.append(self->pending_input.front());
            self->pending_input.pop_front();
          }
          if (self->resize_pending) {
            do_resize = true;
            rcols = self->pending_cols;
            rrows = self->pending_rows;
            self->resize_pending = false;
          }
        }

        if (do_resize) {
          libssh2_channel_request_pty_size(self->shell_channel, rcols, rrows);
          did_work = true;
        }

        if (!outbound_buf.empty()) {
          ssize_t w = libssh2_channel_write(
              self->shell_channel, outbound_buf.data(), outbound_buf.size());
          if (w > 0) {
            outbound_buf.erase(0, static_cast<std::size_t>(w));
            did_work = true;
          } else if (w < 0 && w != LIBSSH2_ERROR_EAGAIN) {
            eof_hit = true;
            disconnect_reason = TrMsg("SSH 写入失败，连接已中断");
          }
        }

        // 2. Read PTY stdout & stderr
        if (!eof_hit) {
          for (int stream_id : {0, SSH_EXTENDED_DATA_STDERR}) {
            ssize_t n = libssh2_channel_read_ex(self->shell_channel, stream_id, buf, sizeof(buf));
            if (n > 0) {
              out_chunk.append(buf, static_cast<std::size_t>(n));
              did_work = true;
              saw_initial_output = true;
              last_rx_at = std::chrono::steady_clock::now();
              keepalives_without_rx = 0;
            } else if (n < 0 && n != LIBSSH2_ERROR_EAGAIN) {
              eof_hit = true;
              disconnect_reason = TrMsg("SSH 连接已断开");
              break;
            }
          }
          if (!eof_hit && libssh2_channel_eof(self->shell_channel)) {
            eof_hit = true;
            normal_exit = true;
            disconnect_reason = TrMsg("远端 Shell 进程已结束");
            libssh2_session_set_blocking(self->session, 1);
            libssh2_session_set_timeout(self->session, 1000);
            libssh2_channel_close(self->shell_channel);
            libssh2_channel_wait_closed(self->shell_channel);
            exit_code = libssh2_channel_get_exit_status(self->shell_channel);
            libssh2_session_set_blocking(self->session, 0);
          }
        }

        // 3. Pump any active Local (-L) port forwards
        if (!eof_hit) {
          self->PumpForwardsLocked(did_work);
        }

        // 4. Periodic SSH keepalive & on-demand ProbeAlive with real transport-level dead-peer detection
        const bool forced_probe = self->probe_requested.exchange(false);
        if (!eof_hit && (cfg.keepalive_sec > 0 || forced_probe)) {
          const auto now = std::chrono::steady_clock::now();
          const bool due = forced_probe ||
                           (cfg.keepalive_sec > 0 &&
                            std::chrono::duration_cast<std::chrono::seconds>(now - last_keepalive)
                                    .count() >= cfg.keepalive_sec);
          if (due) {
            const int64_t rx_ms = self->last_transport_rx_ms.load(std::memory_order_relaxed);
            const int64_t idle_transport_ms = SteadyNowMs() - rx_ms;
            if (!forced_probe && cfg.keepalive_sec > 0) {
              if (idle_transport_ms >= static_cast<int64_t>(cfg.keepalive_sec) * 1000LL) {
                ++keepalives_without_rx;
              } else {
                keepalives_without_rx = 0;
              }
            }
            if (keepalives_without_rx >= 3) {
              eof_hit = true;
              disconnect_reason = TrMsg("网络已中断，SSH 心跳超时未响应");
            } else {
              int next_sec = 0;
              const int ka_rc = libssh2_keepalive_send(self->session, &next_sec);
              last_keepalive = now;
              if (ka_rc < 0 && ka_rc != LIBSSH2_ERROR_EAGAIN) {
                eof_hit = true;
                disconnect_reason = TrMsg("SSH 心跳失败，连接已断开");
              } else {
                int so_err = 0;
                socklen_t slen = sizeof(so_err);
                if (getsockopt(self->sock, SOL_SOCKET, SO_ERROR,
                               reinterpret_cast<char*>(&so_err), &slen) == 0 &&
                    so_err != 0) {
                  eof_hit = true;
                  disconnect_reason = TrMsg("网络已中断，SSH 连接超时断开");
                }
              }
            }
          }
        }

        // Collect FDs for power-efficient poll()/select() wait when idle
        if (!eof_hit && !did_work) {
          if (self->sock != kInvalidSock) {
            poll_rfds.push_back(self->sock);
            if (!outbound_buf.empty()) poll_wfds.push_back(self->sock);
          }
          const SocketFd wrx = self->WakeRxFd();
          if (wrx != kInvalidSock) poll_rfds.push_back(wrx);
          for (const auto& [_, fwd] : self->forwards) {
            if (fwd->listen_sock != kInvalidSock) poll_rfds.push_back(fwd->listen_sock);
            for (const auto& c : fwd->conns) {
              if (c.client_sock != kInvalidSock) {
                if (!c.client_eof) poll_rfds.push_back(c.client_sock);
                if (!c.to_client.empty()) poll_wfds.push_back(c.client_sock);
              }
            }
          }
        }
      }

      if (!out_chunk.empty() && self->callbacks.on_output) {
        self->callbacks.on_output(out_chunk);
      }
      if (eof_hit) break;
      if (!did_work) {
        const int wait_ms = pending_startup.empty() ? 100 : 40;
        WaitSockets(poll_rfds, poll_wfds, wait_ms);
      }
    }

    self->CleanupSession();
    if (!self->stop_flag.load()) {
      if (normal_exit && self->callbacks.on_exited) {
        self->callbacks.on_exited(exit_code, disconnect_reason);
      } else if (self->callbacks.on_disconnected) {
        self->callbacks.on_disconnected(disconnect_reason);
      }
    }
  });
}

void SshTransport::Disconnect() {
  std::lock_guard<std::mutex> life_lock(impl_->lifecycle_mutex);
  impl_->stop_flag.store(true);
  // Immediately interrupt any blocking dial/handshake/session/jump sockets so worker exits quickly.
  const SocketFd dial_fd = impl_->active_dial_sock.exchange(kInvalidSock);
  if (dial_fd != kInvalidSock) {
    ShutdownSock(dial_fd);
  }
  {
    std::lock_guard<std::mutex> slock(impl_->session_mutex);
    if (impl_->sock != kInvalidSock) ShutdownSock(impl_->sock);
    for (auto& jh : impl_->jump_handles) {
      if (jh) jh->InterruptSockets();
    }
  }
  impl_->WakeWorker();
  if (impl_->worker.joinable()) {
    if (impl_->worker.get_id() == std::this_thread::get_id()) {
      impl_->worker.detach();
    } else {
      impl_->worker.join();
    }
  }
  impl_->CleanupSession();
}

bool SshTransport::ProbeAlive() {
  if (!impl_->connected.load()) return false;
  impl_->probe_requested.store(true);
  impl_->WakeWorker();
  return true;
}

bool SshTransport::IsConnected() const { return impl_->connected.load(); }

void SshTransport::SendInput(std::string_view bytes) {
  if (bytes.empty() || !impl_->connected.load()) return;
  {
    std::lock_guard<std::mutex> lock(impl_->queue_mutex);
    impl_->pending_input.emplace_back(bytes.data(), bytes.size());
  }
  impl_->WakeWorker();
}

void SshTransport::Resize(int cols, int rows) {
  {
    std::lock_guard<std::mutex> lock(impl_->queue_mutex);
    impl_->pending_cols = std::clamp(cols, 4, 1000);
    impl_->pending_rows = std::clamp(rows, 2, 500);
    impl_->resize_pending = true;
  }
  impl_->WakeWorker();
}

bool SshTransport::SendPosixSignal(int32_t signal_code) {
  const char* sig_name = nullptr;
  switch (signal_code) {
    case 1: sig_name = "HUP"; break;
    case 2: sig_name = "INT"; break;
    case 9: sig_name = "KILL"; break;
    case 15: sig_name = "TERM"; break;
    default: return false;
  }
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  if (!impl_->session || !impl_->shell_channel || !impl_->connected.load()) return false;
  libssh2_session_set_blocking(impl_->session, 1);
  const int rc = libssh2_channel_signal_ex(impl_->shell_channel, sig_name, std::strlen(sig_name));
  libssh2_session_set_blocking(impl_->session, 0);
  return rc == 0;
}

bool SshTransport::AddPortForward(const PortForwardRule& rule, std::string& error_out) {
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  if (!impl_->connected.load()) {
    error_out = TrMsg("SSH 会话未连接");
    return false;
  }
  return impl_->StartForwardLocked(rule, error_out);
}

bool SshTransport::RemovePortForward(const std::string& rule_id) {
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  return impl_->RemoveForwardLocked(rule_id);
}

std::vector<PortForwardStatus> SshTransport::ListPortForwards() const {
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  std::vector<PortForwardStatus> out;
  out.reserve(impl_->forwards.size());
  for (const auto& [_, fwd] : impl_->forwards) {
    out.push_back(fwd->status);
  }
  return out;
}

bool SshTransport::SftpListDir(const std::string& remote_path,
                               std::vector<SftpEntry>& entries_out,
                               std::string& resolved_path_out,
                               std::string& error_out) {
  entries_out.clear();
  resolved_path_out.clear();
  std::lock_guard<std::mutex> sftp_lock(impl_->sftp_op_mutex);
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;

  libssh2_session_set_blocking(impl_->session, 1);
  const std::string resolved = ResolveSftpPathLocked(sftp, remote_path);
  resolved_path_out = resolved;

  LIBSSH2_SFTP_HANDLE* dir = libssh2_sftp_opendir(sftp, resolved.c_str());
  if (!dir) {
    error_out = FormatSftpError(sftp, FmtMsg("无法打开远端目录 {0}", {resolved}));
    libssh2_session_set_blocking(impl_->session, 0);
    return false;
  }

  const std::string sep = (!resolved.empty() && resolved.back() == '/') ? "" : "/";
  char name_buf[1024];
  LIBSSH2_SFTP_ATTRIBUTES attrs{};
  int read_rc = 0;
  while ((read_rc = libssh2_sftp_readdir(dir, name_buf, sizeof(name_buf), &attrs)) > 0) {
    std::string name(name_buf, static_cast<std::size_t>(read_rc));
    if (!IsSafeSftpEntryName(name)) continue;
    SftpEntry e;
    e.name = name;
    e.path = resolved + sep + name;
    const bool has_perm = (attrs.flags & LIBSSH2_SFTP_ATTR_PERMISSIONS) != 0;
    e.is_symlink = has_perm && LIBSSH2_SFTP_S_ISLNK(attrs.permissions);
    e.is_dir = has_perm && LIBSSH2_SFTP_S_ISDIR(attrs.permissions);
    e.size = (attrs.flags & LIBSSH2_SFTP_ATTR_SIZE) ? attrs.filesize : 0;
    e.mtime = (attrs.flags & LIBSSH2_SFTP_ATTR_ACMODTIME) ? attrs.mtime : 0;
    e.permissions = has_perm ? attrs.permissions : 0;

    if (e.is_symlink) {
      LIBSSH2_SFTP_ATTRIBUTES target_attrs{};
      if (libssh2_sftp_stat(sftp, e.path.c_str(), &target_attrs) == 0) {
        if ((target_attrs.flags & LIBSSH2_SFTP_ATTR_PERMISSIONS) != 0) {
          e.is_dir = LIBSSH2_SFTP_S_ISDIR(target_attrs.permissions);
        }
        if ((target_attrs.flags & LIBSSH2_SFTP_ATTR_SIZE) != 0) {
          e.size = target_attrs.filesize;
        }
      }
      char link_buf[1024]{};
      const int llen = libssh2_sftp_readlink(sftp, e.path.c_str(), link_buf, sizeof(link_buf) - 1);
      if (llen > 0) e.link_target.assign(link_buf, static_cast<std::size_t>(llen));
    }
    entries_out.push_back(std::move(e));
  }
  if (read_rc < 0) {
    error_out = FormatSftpError(sftp, TrMsg("读取远端目录失败"));
  }
  libssh2_sftp_closedir(dir);
  libssh2_session_set_blocking(impl_->session, 0);
  if (read_rc < 0) {
    entries_out.clear();
    return false;
  }

  std::sort(entries_out.begin(), entries_out.end(), [](const SftpEntry& a, const SftpEntry& b) {
    if (a.is_dir != b.is_dir) return a.is_dir > b.is_dir;
    return ToLowerAscii(a.name) < ToLowerAscii(b.name);
  });
  return true;
}

bool SshTransport::SftpDownloadFile(const std::string& remote_path,
                                    const std::string& local_path,
                                    std::function<void(const SftpTransferProgress&)> progress,
                                    std::atomic<bool>* cancel_flag,
                                    std::string& error_out) {
  std::lock_guard<std::mutex> sftp_lock(impl_->sftp_op_mutex);
  uint64_t total = 0;
  LIBSSH2_SFTP_HANDLE* rh = nullptr;
  {
    std::lock_guard<std::mutex> lock(impl_->session_mutex);
    LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
    if (!sftp) return false;
    libssh2_session_set_blocking(impl_->session, 1);
    const std::string resolved_remote = ResolveSftpPathLocked(sftp, remote_path);
    LIBSSH2_SFTP_ATTRIBUTES attrs{};
    if (libssh2_sftp_stat(sftp, resolved_remote.c_str(), &attrs) == 0 &&
        (attrs.flags & LIBSSH2_SFTP_ATTR_SIZE)) {
      total = attrs.filesize;
    }
    rh = libssh2_sftp_open(sftp, resolved_remote.c_str(), LIBSSH2_FXF_READ, 0);
    if (!rh) {
      error_out = FormatSftpError(sftp, FmtMsg("无法打开远端文件 {0}", {resolved_remote}));
      libssh2_session_set_blocking(impl_->session, 0);
      return false;
    }
    libssh2_session_set_blocking(impl_->session, 0);
  }

  const auto final_fs_path = PathFromUtf8(local_path);
  const auto part_fs_path = PathFromUtf8(local_path + ".crossdesk.part");
  std::ofstream out(part_fs_path, std::ios::binary | std::ios::trunc);
  if (!out.is_open()) {
    std::lock_guard<std::mutex> lock(impl_->session_mutex);
    if (impl_->session && rh) {
      libssh2_session_set_blocking(impl_->session, 1);
      libssh2_sftp_close(rh);
      libssh2_session_set_blocking(impl_->session, 0);
    }
    error_out = FmtMsg("无法写入本地文件：{0}", {local_path});
    return false;
  }

  // Chunk-locked loop: releases session_mutex every 64 KiB so interactive shell typing
  // and Ctrl+C remain responsive during large SFTP transfers.
  std::vector<char> buf(65536);
  uint64_t transferred = 0;
  bool ok = true;
  if (progress) progress(SftpTransferProgress{0, total});

  while (true) {
    if (cancel_flag && cancel_flag->load()) {
      error_out = TrMsg("已取消下载");
      ok = false;
      break;
    }
    if (impl_->stop_flag.load() || !impl_->connected.load()) {
      error_out = TrMsg("SSH 连接已中断");
      ok = false;
      break;
    }
    ssize_t n = 0;
    {
      std::lock_guard<std::mutex> lock(impl_->session_mutex);
      if (!impl_->session || !impl_->sftp) {
        error_out = TrMsg("SSH 连接已中断");
        ok = false;
        break;
      }
      libssh2_session_set_blocking(impl_->session, 1);
      n = libssh2_sftp_read(rh, buf.data(), buf.size());
      if (n < 0) {
        error_out = FormatSftpError(impl_->sftp, TrMsg("SFTP 读取失败"));
      }
      libssh2_session_set_blocking(impl_->session, 0);
    }
    if (n > 0) {
      out.write(buf.data(), n);
      if (!out.good()) {
        error_out = TrMsg("写入本地磁盘失败（请检查磁盘空间或权限）");
        ok = false;
        break;
      }
      transferred += static_cast<uint64_t>(n);
      if (progress) progress(SftpTransferProgress{transferred, total});
    } else if (n == 0) {
      break;
    } else {
      ok = false;
      break;
    }
  }
  out.close();
  {
    std::lock_guard<std::mutex> lock(impl_->session_mutex);
    if (impl_->session && rh) {
      libssh2_session_set_blocking(impl_->session, 1);
      libssh2_sftp_close(rh);
      libssh2_session_set_blocking(impl_->session, 0);
    }
  }
  std::error_code ec;
  if (ok) {
    std::filesystem::remove(final_fs_path, ec);
    ec.clear();
    std::filesystem::rename(part_fs_path, final_fs_path, ec);
    if (ec) {
      error_out = FmtMsg("保存下载文件失败：{0}", {ec.message()});
      std::filesystem::remove(part_fs_path, ec);
      ok = false;
    }
  } else {
    std::filesystem::remove(part_fs_path, ec);
  }
  return ok;
}

bool SshTransport::SftpUploadFile(const std::string& local_path,
                                  const std::string& remote_path,
                                  std::function<void(const SftpTransferProgress&)> progress,
                                  std::atomic<bool>* cancel_flag,
                                  std::string& error_out) {
  std::ifstream in(PathFromUtf8(local_path), std::ios::binary | std::ios::ate);
  if (!in.is_open()) {
    error_out = FmtMsg("无法读取本地文件：{0}", {local_path});
    return false;
  }
  const std::streampos end_pos = in.tellg();
  const uint64_t total = (end_pos > 0) ? static_cast<uint64_t>(end_pos) : 0;
  in.seekg(0, std::ios::beg);

  std::lock_guard<std::mutex> sftp_lock(impl_->sftp_op_mutex);
  std::string resolved_remote;
  std::string temp_remote;
  LIBSSH2_SFTP_HANDLE* rh = nullptr;
  {
    std::lock_guard<std::mutex> lock(impl_->session_mutex);
    LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
    if (!sftp) return false;
    libssh2_session_set_blocking(impl_->session, 1);
    resolved_remote = ResolveSftpPathLocked(sftp, remote_path);
    temp_remote = resolved_remote + ".crossdesk.part." + std::to_string(SteadyNowMs());
    // Upload to a temporary .part sibling first so cancellation or mid-transfer errors
    // NEVER destroy a pre-existing file at resolved_remote!
    rh = libssh2_sftp_open(
        sftp, temp_remote.c_str(),
        LIBSSH2_FXF_WRITE | LIBSSH2_FXF_CREAT | LIBSSH2_FXF_TRUNC,
        LIBSSH2_SFTP_S_IRUSR | LIBSSH2_SFTP_S_IWUSR | LIBSSH2_SFTP_S_IRGRP | LIBSSH2_SFTP_S_IROTH);
    if (!rh) {
      error_out = FormatSftpError(sftp, FmtMsg("无法在远端创建临时文件 {0}", {temp_remote}));
      libssh2_session_set_blocking(impl_->session, 0);
      return false;
    }
    libssh2_session_set_blocking(impl_->session, 0);
  }

  std::vector<char> buf(65536);
  uint64_t transferred = 0;
  bool ok = true;
  if (progress) progress(SftpTransferProgress{0, total});

  while (in.good()) {
    if (cancel_flag && cancel_flag->load()) {
      error_out = TrMsg("已取消上传");
      ok = false;
      break;
    }
    if (impl_->stop_flag.load() || !impl_->connected.load()) {
      error_out = TrMsg("SSH 连接已中断");
      ok = false;
      break;
    }
    in.read(buf.data(), static_cast<std::streamsize>(buf.size()));
    const std::streamsize got = in.gcount();
    if (got <= 0) break;
    std::size_t off = 0;
    while (off < static_cast<std::size_t>(got)) {
      if (cancel_flag && cancel_flag->load()) {
        error_out = TrMsg("已取消上传");
        ok = false;
        break;
      }
      ssize_t w = 0;
      {
        std::lock_guard<std::mutex> lock(impl_->session_mutex);
        if (!impl_->session || !impl_->sftp) {
          error_out = TrMsg("SSH 连接已中断");
          ok = false;
          break;
        }
        libssh2_session_set_blocking(impl_->session, 1);
        w = libssh2_sftp_write(rh, buf.data() + off, static_cast<std::size_t>(got) - off);
        if (w <= 0) {
          error_out = FormatSftpError(impl_->sftp, TrMsg("SFTP 写入失败"));
        }
        libssh2_session_set_blocking(impl_->session, 0);
      }
      if (w <= 0) {
        ok = false;
        break;
      }
      off += static_cast<std::size_t>(w);
      transferred += static_cast<uint64_t>(w);
    }
    if (!ok) break;
    if (progress) progress(SftpTransferProgress{transferred, total});
  }
  if (ok && in.bad()) {
    error_out = FmtMsg("读取本地文件失败：{0}", {local_path});
    ok = false;
  }
  {
    std::lock_guard<std::mutex> lock(impl_->session_mutex);
    if (impl_->session && rh) {
      libssh2_session_set_blocking(impl_->session, 1);
      libssh2_sftp_close(rh);
      if (ok && impl_->sftp) {
        int rrc = libssh2_sftp_rename_ex(
            impl_->sftp,
            temp_remote.c_str(), static_cast<unsigned int>(temp_remote.size()),
            resolved_remote.c_str(), static_cast<unsigned int>(resolved_remote.size()),
            LIBSSH2_SFTP_RENAME_OVERWRITE | LIBSSH2_SFTP_RENAME_ATOMIC |
                LIBSSH2_SFTP_RENAME_NATIVE);
        if (rrc != 0) {
          // SFTPv3 servers (e.g., Windows OpenSSH / older sshd) reject overwrite rename when
          // target exists; unlink target ONLY after the full .part upload succeeded.
          libssh2_sftp_unlink(impl_->sftp, resolved_remote.c_str());
          rrc = libssh2_sftp_rename(impl_->sftp, temp_remote.c_str(), resolved_remote.c_str());
        }
        if (rrc != 0) {
          error_out = FormatSftpError(impl_->sftp, TrMsg("保存远端上传文件失败"));
          libssh2_sftp_unlink(impl_->sftp, temp_remote.c_str());
          ok = false;
        }
      } else if (!ok && impl_->sftp) {
        libssh2_sftp_unlink(impl_->sftp, temp_remote.c_str());
      }
      libssh2_session_set_blocking(impl_->session, 0);
    }
  }
  return ok;
}

bool SshTransport::SftpMkdir(const std::string& remote_path, std::string& error_out) {
  std::lock_guard<std::mutex> sftp_lock(impl_->sftp_op_mutex);
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;
  libssh2_session_set_blocking(impl_->session, 1);
  const std::string resolved = ResolveSftpPathLocked(sftp, remote_path);
  int rc = libssh2_sftp_mkdir(sftp, resolved.c_str(), 0755);
  if (rc != 0) error_out = FormatSftpError(sftp, TrMsg("创建远端目录失败"));
  libssh2_session_set_blocking(impl_->session, 0);
  return rc == 0;
}

bool SshTransport::SftpRename(const std::string& old_path, const std::string& new_path,
                              std::string& error_out) {
  std::lock_guard<std::mutex> sftp_lock(impl_->sftp_op_mutex);
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;
  libssh2_session_set_blocking(impl_->session, 1);
  const std::string resolved_old = ResolveSftpPathLocked(sftp, old_path);
  const std::string resolved_new = ResolveSftpPathLocked(sftp, new_path);
  int rc = libssh2_sftp_rename(sftp, resolved_old.c_str(), resolved_new.c_str());
  if (rc != 0) error_out = FormatSftpError(sftp, TrMsg("重命名远端路径失败"));
  libssh2_session_set_blocking(impl_->session, 0);
  return rc == 0;
}

bool SshTransport::SftpRemove(const std::string& remote_path, bool is_dir,
                              std::string& error_out) {
  std::lock_guard<std::mutex> sftp_lock(impl_->sftp_op_mutex);
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;
  libssh2_session_set_blocking(impl_->session, 1);
  const std::string resolved = ResolveSftpPathLocked(sftp, remote_path);
  int rc = is_dir ? libssh2_sftp_rmdir(sftp, resolved.c_str())
                  : libssh2_sftp_unlink(sftp, resolved.c_str());
  if (rc != 0) {
    error_out = FormatSftpError(sftp, TrMsg(is_dir ? "删除远端目录失败" : "删除远端文件失败"));
  }
  libssh2_session_set_blocking(impl_->session, 0);
  return rc == 0;
}

}  // namespace crossdesk::ssh_term
