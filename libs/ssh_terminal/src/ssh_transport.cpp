#include "ssh_terminal/ssh_transport.h"

#include <libssh2.h>
#include <libssh2_sftp.h>
#include <openssl/crypto.h>
#include <openssl/evp.h>
#include <openssl/sha.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <deque>
#include <fstream>
#include <map>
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
inline void SetSockNonBlocking(SocketFd s, bool nb) {
  u_long mode = nb ? 1 : 0;
  ioctlsocket(s, FIONBIO, &mode);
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
inline void SetSockNonBlocking(SocketFd s, bool nb) {
  int flags = fcntl(s, F_GETFL, 0);
  if (flags < 0) return;
  fcntl(s, F_SETFL, nb ? (flags | O_NONBLOCK) : (flags & ~O_NONBLOCK));
}
#endif

namespace crossdesk::ssh_term {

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

SocketFd DialTcp(const std::string& host, uint16_t port, int timeout_sec, std::string& err) {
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
    err = std::string("DNS resolution failed for ") + host + ": " +
          (gai_msg ? gai_msg : "unknown error");
    return kInvalidSock;
  }

  SocketFd sock = kInvalidSock;
  for (struct addrinfo* rp = res; rp != nullptr; rp = rp->ai_next) {
    sock = socket(rp->ai_family, rp->ai_socktype, rp->ai_protocol);
    if (sock == kInvalidSock) continue;
    SetSockNonBlocking(sock, true);
    int rc = connect(sock, rp->ai_addr, static_cast<int>(rp->ai_addrlen));
    bool connected = (rc == 0);
    if (!connected) {
#if defined(_WIN32)
      int werr = WSAGetLastError();
      bool in_progress = (werr == WSAEWOULDBLOCK || werr == WSAEINPROGRESS);
#else
      bool in_progress = (errno == EINPROGRESS);
#endif
      if (in_progress) {
        fd_set wfds;
        FD_ZERO(&wfds);
        FD_SET(sock, &wfds);
        struct timeval tv{};
        tv.tv_sec = std::max(1, timeout_sec);
        tv.tv_usec = 0;
        int sel = select(static_cast<int>(sock) + 1, nullptr, &wfds, nullptr, &tv);
        if (sel > 0) {
          int so_err = 0;
          socklen_t len = sizeof(so_err);
          getsockopt(sock, SOL_SOCKET, SO_ERROR, reinterpret_cast<char*>(&so_err), &len);
          connected = (so_err == 0);
        }
      }
    }
    if (connected) {
      int one = 1;
      setsockopt(sock, IPPROTO_TCP, TCP_NODELAY, reinterpret_cast<const char*>(&one), sizeof(one));
      SetSockNonBlocking(sock, false);
      break;
    }
    CloseSock(sock);
    sock = kInvalidSock;
  }
  freeaddrinfo(res);
  if (sock == kInvalidSock) {
    err = "Unable to connect to " + host + ":" + port_str;
  }
  return sock;
}

// Creates a connected loopback TCP pair (a, b) working identically across macOS/iOS/Android/Linux/Windows.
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
  b = accept(listener, nullptr, nullptr);
  CloseSock(listener);
  if (b == kInvalidSock) {
    CloseSock(a);
    a = kInvalidSock;
    return false;
  }
  int one = 1;
  setsockopt(a, IPPROTO_TCP, TCP_NODELAY, reinterpret_cast<const char*>(&one), sizeof(one));
  setsockopt(b, IPPROTO_TCP, TCP_NODELAY, reinterpret_cast<const char*>(&one), sizeof(one));
  return true;
}

struct KbdInteractiveContext {
  std::function<std::vector<std::string>(const std::string&, const std::string&,
                                         const std::vector<std::string>&)> cb;
  std::string fallback_password;
};

void Libssh2KbdCallback(const char* name, int name_len,
                        const char* instruction, int instruction_len,
                        int num_prompts,
                        const LIBSSH2_USERAUTH_KBDINT_PROMPT* prompts,
                        LIBSSH2_USERAUTH_KBDINT_RESPONSE* responses,
                        void** abstract) {
  auto* ctx = static_cast<KbdInteractiveContext*>(abstract ? *abstract : nullptr);
  if (!ctx || num_prompts <= 0) return;
  std::vector<std::string> prompt_texts;
  prompt_texts.reserve(static_cast<std::size_t>(num_prompts));
  for (int i = 0; i < num_prompts; ++i) {
    prompt_texts.emplace_back(
        reinterpret_cast<const char*>(prompts[i].text), prompts[i].length);
  }
  std::vector<std::string> answers;
  if (ctx->cb) {
    answers = ctx->cb(
        std::string(name ? name : "", name_len > 0 ? static_cast<std::size_t>(name_len) : 0),
        std::string(instruction ? instruction : "",
                    instruction_len > 0 ? static_cast<std::size_t>(instruction_len) : 0),
        prompt_texts);
  } else if (!ctx->fallback_password.empty()) {
    answers.assign(static_cast<std::size_t>(num_prompts), ctx->fallback_password);
  }
  for (int i = 0; i < num_prompts; ++i) {
    const std::string ans = i < static_cast<int>(answers.size()) ? answers[i] : std::string{};
    char* copy = static_cast<char*>(std::malloc(ans.size() + 1));
    if (copy) {
      std::memcpy(copy, ans.data(), ans.size());
      copy[ans.size()] = '\0';
      responses[i].text = copy;
      responses[i].length = static_cast<unsigned int>(ans.size());
    }
  }
}

bool AuthenticateSession(LIBSSH2_SESSION* session,
                         const std::string& username,
                         SshAuthKind auth_kind,
                         const std::string& password,
                         const std::string& private_key_pem,
                         const std::string& private_key_passphrase,
                         KbdInteractiveContext& kbd_ctx,
                         std::string& error_out) {
  const char* methods_c = libssh2_userauth_list(
      session, username.c_str(), static_cast<unsigned int>(username.size()));
  const std::string methods = methods_c ? std::string(methods_c) : std::string{};
  if (libssh2_userauth_authenticated(session)) return true;

  auto last_err = [&]() {
    char* emsg = nullptr;
    int elen = 0;
    libssh2_session_last_error(session, &emsg, &elen, 0);
    return (emsg && elen > 0) ? std::string(emsg, static_cast<std::size_t>(elen))
                              : std::string("Authentication failed");
  };

  if (auth_kind == SshAuthKind::PrivateKey) {
    if (private_key_pem.empty()) {
      error_out = "Private key PEM is empty";
      return false;
    }
    const int rc = libssh2_userauth_publickey_frommemory(
        session, username.c_str(), username.size(),
        nullptr, 0,
        private_key_pem.data(), private_key_pem.size(),
        private_key_passphrase.empty() ? nullptr : private_key_passphrase.c_str());
    if (rc == 0) return true;
    error_out = "Public key authentication failed: " + last_err();
    return false;
  }

  if (auth_kind == SshAuthKind::KeyboardInteractive) {
    const int rc = libssh2_userauth_keyboard_interactive(
        session, username.c_str(), &Libssh2KbdCallback);
    if (rc == 0) return true;
    error_out = "Keyboard-interactive authentication failed: " + last_err();
    return false;
  }

  // Password mode: try standard password auth, fall back to keyboard-interactive if server requires PAM.
  if (methods.empty() || methods.find("password") != std::string::npos) {
    if (libssh2_userauth_password(session, username.c_str(), password.c_str()) == 0) {
      return true;
    }
  }
  if (methods.find("keyboard-interactive") != std::string::npos) {
    kbd_ctx.fallback_password = password;
    if (libssh2_userauth_keyboard_interactive(
            session, username.c_str(), &Libssh2KbdCallback) == 0) {
      return true;
    }
  }
  error_out = "Password authentication failed: " + last_err();
  return false;
}

struct JumpTunnelHandle {
  SocketFd outer_sock = kInvalidSock;
  LIBSSH2_SESSION* outer_session = nullptr;
  LIBSSH2_CHANNEL* direct_channel = nullptr;
  SocketFd pump_sock = kInvalidSock;
  std::atomic<bool> stop{false};
  std::thread pump_thread;

  ~JumpTunnelHandle() {
    stop.store(true);
    if (pump_sock != kInvalidSock) {
      CloseSock(pump_sock);
      pump_sock = kInvalidSock;
    }
    if (pump_thread.joinable()) pump_thread.join();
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
  }
};

// Opens a connected socket to (target_host:target_port), optionally chaining through 1..N ProxyJump hops.
SocketFd EstablishTransportSocket(
    const SshConnectConfig& cfg,
    std::vector<std::unique_ptr<JumpTunnelHandle>>& jump_handles,
    KbdInteractiveContext& kbd_ctx,
    std::optional<SshHostKeyPrompt>& host_key_prompt_out,
    std::string& error_out) {
  if (cfg.jump_hops.empty()) {
    return DialTcp(cfg.host, cfg.port, cfg.connect_timeout_sec, error_out);
  }

  SocketFd current_sock = DialTcp(
      cfg.jump_hops[0].host, cfg.jump_hops[0].port, cfg.connect_timeout_sec, error_out);
  if (current_sock == kInvalidSock) return kInvalidSock;

  for (std::size_t i = 0; i < cfg.jump_hops.size(); ++i) {
    const auto& hop = cfg.jump_hops[i];
    const std::string& next_host = (i + 1 < cfg.jump_hops.size()) ? cfg.jump_hops[i + 1].host : cfg.host;
    const uint16_t next_port = (i + 1 < cfg.jump_hops.size()) ? cfg.jump_hops[i + 1].port : cfg.port;

    auto handle = std::make_unique<JumpTunnelHandle>();
    handle->outer_sock = current_sock;
    handle->outer_session = libssh2_session_init_ex(nullptr, nullptr, nullptr, &kbd_ctx);
    if (!handle->outer_session) {
      error_out = "Failed to initialize jump host SSH session";
      return kInvalidSock;
    }
    libssh2_session_set_timeout(handle->outer_session, cfg.connect_timeout_sec * 1000L);
    if (libssh2_session_handshake(handle->outer_session, current_sock) != 0) {
      error_out = "Jump host SSH handshake failed (" + hop.host + ")";
      return kInvalidSock;
    }

    std::size_t hk_len = 0;
    int hk_type = LIBSSH2_HOSTKEY_TYPE_UNKNOWN;
    const char* hk_raw = libssh2_session_hostkey(handle->outer_session, &hk_len, &hk_type);
    const std::string fp = SshTransport::ComputeHostKeyFingerprintSha256(hk_raw, hk_len);
    const std::string algo = HostKeyTypeName(hk_type);
    if (auto prompt = SshTransport::EvaluateTofuPolicy(
            hop.host, hop.port, algo, fp,
            hop.expected_fingerprint_sha256, hop.accept_fingerprint_sha256)) {
      host_key_prompt_out = *prompt;
      error_out = prompt->is_changed ? "Jump host key changed" : "Jump host key untrusted";
      return kInvalidSock;
    }

    if (!AuthenticateSession(handle->outer_session, hop.username, hop.auth_kind,
                             hop.password, hop.private_key_pem, hop.private_key_passphrase,
                             kbd_ctx, error_out)) {
      error_out = "Jump host (" + hop.host + ") " + error_out;
      return kInvalidSock;
    }

    handle->direct_channel = libssh2_channel_direct_tcpip_ex(
        handle->outer_session, next_host.c_str(), next_port, "127.0.0.1", 0);
    if (!handle->direct_channel) {
      error_out = "Jump host (" + hop.host + ") refused direct-tcpip to " +
                  next_host + ":" + std::to_string(next_port);
      return kInvalidSock;
    }

    SocketFd local_for_next = kInvalidSock;
    SocketFd local_for_pump = kInvalidSock;
    if (!CreateLoopbackSocketPair(local_for_next, local_for_pump)) {
      error_out = "Failed to create local ProxyJump tunnel socketpair";
      return kInvalidSock;
    }
    handle->pump_sock = local_for_pump;
    SetSockNonBlocking(local_for_pump, true);
    libssh2_session_set_blocking(handle->outer_session, 0);

    JumpTunnelHandle* raw = handle.get();
    handle->pump_thread = std::thread([raw]() {
      char buf[16384];
      while (!raw->stop.load()) {
        bool did_work = false;
        // Pump channel -> local socket
        ssize_t n = libssh2_channel_read(raw->direct_channel, buf, sizeof(buf));
        if (n > 0) {
          did_work = true;
          ssize_t sent = 0;
          while (sent < n && !raw->stop.load()) {
            ssize_t w = send(raw->pump_sock, buf + sent, static_cast<int>(n - sent), 0);
            if (w > 0) sent += w;
            else std::this_thread::sleep_for(std::chrono::milliseconds(1));
          }
        } else if (n == 0 && libssh2_channel_eof(raw->direct_channel)) {
          break;
        }
        // Pump local socket -> channel
        ssize_t r = recv(raw->pump_sock, buf, sizeof(buf), 0);
        if (r > 0) {
          did_work = true;
          ssize_t sent = 0;
          while (sent < r && !raw->stop.load()) {
            ssize_t w = libssh2_channel_write(raw->direct_channel, buf + sent, static_cast<std::size_t>(r - sent));
            if (w > 0) sent += w;
            else if (w == LIBSSH2_ERROR_EAGAIN) std::this_thread::sleep_for(std::chrono::milliseconds(1));
            else break;
          }
        } else if (r == 0) {
          break;
        }
        if (!did_work) {
          std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
      }
      CloseSock(raw->pump_sock);
      raw->pump_sock = kInvalidSock;
    });

    jump_handles.push_back(std::move(handle));
    current_sock = local_for_next;
  }

  return current_sock;
}

}  // namespace

struct SshTransport::Impl {
  struct ForwardConn {
    SocketFd client_sock = kInvalidSock;
    LIBSSH2_CHANNEL* channel = nullptr;
  };
  struct ActiveForward {
    PortForwardRule rule;
    SocketFd listen_sock = kInvalidSock;
    PortForwardStatus status;
    std::vector<ForwardConn> conns;
  };

  mutable std::mutex session_mutex;
  mutable std::mutex queue_mutex;
  std::atomic<bool> stop_flag{false};
  std::atomic<bool> connected{false};

  SocketFd sock = kInvalidSock;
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

  bool StartForwardLocked(const PortForwardRule& rule, std::string& error_out) {
    if (rule.id.empty() || rule.local_port == 0 || rule.remote_port == 0 || rule.remote_host.empty()) {
      error_out = "Invalid port forwarding rule";
      return false;
    }
    RemoveForwardLocked(rule.id);

    SocketFd ls = socket(AF_INET, SOCK_STREAM, 0);
    if (ls == kInvalidSock) {
      error_out = "Failed to create listen socket";
      return false;
    }
    int reuse = 1;
    setsockopt(ls, SOL_SOCKET, SO_REUSEADDR, reinterpret_cast<const char*>(&reuse), sizeof(reuse));

    struct sockaddr_in addr{};
    addr.sin_family = AF_INET;
    const std::string bind_host = rule.local_host.empty() ? "127.0.0.1" : rule.local_host;
    if (inet_pton(AF_INET, bind_host.c_str(), &addr.sin_addr) != 1) {
      addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    }
    addr.sin_port = htons(rule.local_port);
    if (bind(ls, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) != 0 ||
        listen(ls, 16) != 0) {
      CloseSock(ls);
      error_out = "Cannot bind " + bind_host + ":" + std::to_string(rule.local_port);
      return false;
    }
    SetSockNonBlocking(ls, true);

    auto af = std::make_unique<ActiveForward>();
    af->rule = rule;
    af->listen_sock = ls;
    af->status.rule_id = rule.id;
    af->status.label = rule.label;
    af->status.local_host = bind_host;
    af->status.local_port = rule.local_port;
    af->status.remote_host = rule.remote_host;
    af->status.remote_port = rule.remote_port;
    af->status.listening = true;
    forwards[rule.id] = std::move(af);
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
    char buf[8192];
    for (auto& [_, fwd] : forwards) {
      if (fwd->listen_sock == kInvalidSock) continue;
      // Accept any incoming local TCP connection without blocking
      SocketFd client = accept(fwd->listen_sock, nullptr, nullptr);
      if (client != kInvalidSock) {
        did_work = true;
        SetSockNonBlocking(client, true);
        libssh2_session_set_blocking(session, 1);
        LIBSSH2_CHANNEL* ch = libssh2_channel_direct_tcpip_ex(
            session, fwd->rule.remote_host.c_str(), fwd->rule.remote_port,
            fwd->status.local_host.c_str(), fwd->rule.local_port);
        libssh2_session_set_blocking(session, 0);
        if (ch) {
          fwd->conns.push_back(ForwardConn{client, ch});
          fwd->status.active_connections = static_cast<uint32_t>(fwd->conns.size());
        } else {
          CloseSock(client);
          fwd->status.error = "Remote target refused forwarded connection";
        }
      }

      // Pump active forwarded connections
      for (auto it = fwd->conns.begin(); it != fwd->conns.end();) {
        bool closed = false;
        ssize_t r = recv(it->client_sock, buf, sizeof(buf), 0);
        if (r > 0) {
          did_work = true;
          ssize_t sent = 0;
          while (sent < r) {
            ssize_t w = libssh2_channel_write(it->channel, buf + sent, static_cast<std::size_t>(r - sent));
            if (w > 0) {
              sent += w;
              fwd->status.bytes_tx += static_cast<uint64_t>(w);
            } else if (w == LIBSSH2_ERROR_EAGAIN) {
              break;
            } else {
              closed = true;
              break;
            }
          }
        } else if (r == 0) {
          closed = true;
        }

        if (!closed) {
          ssize_t n = libssh2_channel_read(it->channel, buf, sizeof(buf));
          if (n > 0) {
            did_work = true;
            fwd->status.bytes_rx += static_cast<uint64_t>(n);
            send(it->client_sock, buf, static_cast<int>(n), 0);
          } else if (n == 0 && libssh2_channel_eof(it->channel)) {
            closed = true;
          } else if (n < 0 && n != LIBSSH2_ERROR_EAGAIN) {
            closed = true;
          }
        }

        if (closed) {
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
      error_out = "SSH session is not connected";
      return nullptr;
    }
    if (sftp) return sftp;
    libssh2_session_set_blocking(session, 1);
    sftp = libssh2_sftp_init(session);
    libssh2_session_set_blocking(session, 0);
    if (!sftp) {
      error_out = "Failed to initialize SFTP subsystem on remote host";
    }
    return sftp;
  }

  void CleanupSession() {
    std::lock_guard<std::mutex> lock(session_mutex);
    connected.store(false);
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
  }
};

SshTransport::SshTransport() : impl_(std::make_unique<Impl>()) {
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
    const std::string& expected_fp, const std::string& accept_fp) {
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
  p.host = host;
  p.port = port;
  p.algorithm = algorithm;
  p.fingerprint_sha256 = act;
  return p;
}

SshTestResult SshTransport::TestConnection(
    SshConnectConfig config,
    std::function<std::vector<std::string>(const std::string&, const std::string&,
                                           const std::vector<std::string>&)> on_kbd_interactive) {
  EnsureLibssh2Init();
  SshTestResult result;
  const auto t0 = std::chrono::steady_clock::now();

  KbdInteractiveContext kbd_ctx{std::move(on_kbd_interactive), config.password};
  std::vector<std::unique_ptr<JumpTunnelHandle>> jumps;
  std::optional<SshHostKeyPrompt> prompt;
  std::string err;

  SocketFd sock = EstablishTransportSocket(config, jumps, kbd_ctx, prompt, err);
  if (sock == kInvalidSock) {
    result.error = err;
    result.host_key_prompt = prompt;
    ZeroizeString(config.password);
    ZeroizeString(config.private_key_pem);
    ZeroizeString(config.private_key_passphrase);
    return result;
  }

  LIBSSH2_SESSION* sess = libssh2_session_init_ex(nullptr, nullptr, nullptr, &kbd_ctx);
  if (!sess) {
    CloseSock(sock);
    result.error = "libssh2_session_init failed";
    return result;
  }
  libssh2_session_set_timeout(sess, config.connect_timeout_sec * 1000L);
  if (libssh2_session_handshake(sess, sock) != 0) {
    result.error = "SSH handshake failed";
    libssh2_session_free(sess);
    CloseSock(sock);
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
                                     config.accept_fingerprint_sha256)) {
    result.host_key_prompt = *tofu;
    result.error = tofu->is_changed ? "SSH host key changed" : "SSH host key untrusted";
    libssh2_session_disconnect(sess, "Host key verification pending");
    libssh2_session_free(sess);
    CloseSock(sock);
    ZeroizeString(config.password);
    ZeroizeString(config.private_key_pem);
    ZeroizeString(config.private_key_passphrase);
    return result;
  }

  if (!AuthenticateSession(sess, config.username, config.auth_kind,
                           config.password, config.private_key_pem,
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
  ZeroizeString(config.password);
  ZeroizeString(config.private_key_pem);
  ZeroizeString(config.private_key_passphrase);
  return result;
}

void SshTransport::Connect(SshConnectConfig config, SshTransportCallbacks callbacks) {
  Disconnect();
  impl_->stop_flag.store(false);
  impl_->callbacks = std::move(callbacks);

  impl_->worker = std::thread([this, cfg = std::move(config)]() mutable {
    impl_->kbd_ctx.cb = impl_->callbacks.on_kbd_interactive;
    impl_->kbd_ctx.fallback_password = cfg.password;

    std::string err;
    std::optional<SshHostKeyPrompt> prompt;
    SocketFd sock = EstablishTransportSocket(cfg, impl_->jump_handles, impl_->kbd_ctx, prompt, err);
    if (sock == kInvalidSock) {
      ZeroizeString(cfg.password);
      ZeroizeString(cfg.private_key_pem);
      ZeroizeString(cfg.private_key_passphrase);
      if (prompt && impl_->callbacks.on_host_key_prompt) {
        impl_->callbacks.on_host_key_prompt(*prompt);
      } else if (impl_->callbacks.on_disconnected) {
        impl_->callbacks.on_disconnected(err);
      }
      return;
    }

    LIBSSH2_SESSION* sess = libssh2_session_init_ex(nullptr, nullptr, nullptr, &impl_->kbd_ctx);
    if (!sess) {
      CloseSock(sock);
      if (impl_->callbacks.on_disconnected) impl_->callbacks.on_disconnected("libssh2 init failed");
      return;
    }
    libssh2_session_set_timeout(sess, cfg.connect_timeout_sec * 1000L);
    if (libssh2_session_handshake(sess, sock) != 0) {
      libssh2_session_free(sess);
      CloseSock(sock);
      if (impl_->callbacks.on_disconnected) impl_->callbacks.on_disconnected("SSH handshake failed");
      return;
    }

    std::size_t hk_len = 0;
    int hk_type = LIBSSH2_HOSTKEY_TYPE_UNKNOWN;
    const char* hk_raw = libssh2_session_hostkey(sess, &hk_len, &hk_type);
    const std::string fp = ComputeHostKeyFingerprintSha256(hk_raw, hk_len);
    const std::string algo = HostKeyTypeName(hk_type);

    if (auto tofu = EvaluateTofuPolicy(cfg.host, cfg.port, algo, fp,
                                       cfg.expected_fingerprint_sha256,
                                       cfg.accept_fingerprint_sha256)) {
      libssh2_session_disconnect(sess, "Host key verification required");
      libssh2_session_free(sess);
      CloseSock(sock);
      ZeroizeString(cfg.password);
      ZeroizeString(cfg.private_key_pem);
      ZeroizeString(cfg.private_key_passphrase);
      if (impl_->callbacks.on_host_key_prompt) impl_->callbacks.on_host_key_prompt(*tofu);
      return;
    }

    if (!AuthenticateSession(sess, cfg.username, cfg.auth_kind,
                             cfg.password, cfg.private_key_pem,
                             cfg.private_key_passphrase, impl_->kbd_ctx, err)) {
      libssh2_session_disconnect(sess, "Auth failed");
      libssh2_session_free(sess);
      CloseSock(sock);
      ZeroizeString(cfg.password);
      ZeroizeString(cfg.private_key_pem);
      ZeroizeString(cfg.private_key_passphrase);
      if (impl_->callbacks.on_disconnected) impl_->callbacks.on_disconnected(err);
      return;
    }
    ZeroizeString(cfg.password);
    ZeroizeString(cfg.private_key_pem);
    ZeroizeString(cfg.private_key_passphrase);

    // Detect remote Windows OpenSSH server from the SSH protocol banner
    // (e.g. "SSH-2.0-OpenSSH_for_Windows_9.5") and resolve preferred shell.
    const char* remote_banner = libssh2_session_banner_get(sess);
    const bool remote_is_windows = IsWindowsSshBanner(remote_banner ? remote_banner : "");

    auto probe_remote_exec = [&](std::string_view candidate) -> bool {
      if (candidate.empty()) return false;
      std::string probe_cmd;
      if (remote_is_windows) {
        const auto sep = candidate.find_last_of("\\/");
        if (sep != std::string_view::npos) {
          // where.exe /Q "dir:filename" works across cmd.exe, powershell.exe, and pwsh.exe
          // without shell-specific operators.
          std::string dir(candidate.substr(0, sep));
          std::string file(candidate.substr(sep + 1));
          probe_cmd = "where.exe /Q \"" + dir + ":" + file + "\"";
        } else {
          probe_cmd = "where.exe /Q " + std::string(candidate);
        }
      } else {
        // Keep probe strictly POSIX-safe even if the user's login shell is fish/csh/nu.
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

    LIBSSH2_CHANNEL* ch = libssh2_channel_open_session(sess);
    if (!ch) {
      libssh2_session_disconnect(sess, "Cannot open channel");
      libssh2_session_free(sess);
      CloseSock(sock);
      if (impl_->callbacks.on_disconnected) impl_->callbacks.on_disconnected("Failed to open SSH channel");
      return;
    }

    const int cols = std::clamp(cfg.cols, 4, 1000);
    const int rows = std::clamp(cfg.rows, 4, 500);
    const bool pty_ok = (libssh2_channel_request_pty_ex(ch, "xterm-256color", 14, nullptr, 0,
                                                        cols, rows, 0, 0) == 0);
    bool launch_ok = false;
    if (pty_ok) {
      if (shell_plan.use_exec && !shell_plan.exec_command.empty()) {
        launch_ok = (libssh2_channel_exec(ch, shell_plan.exec_command.c_str()) == 0);
        if (!launch_ok) {
          // Graceful fallback to default interactive shell if exec is disallowed by sshd policy.
          launch_ok = (libssh2_channel_shell(ch) == 0);
        }
      } else {
        launch_ok = (libssh2_channel_shell(ch) == 0);
      }
    }
    if (!pty_ok || !launch_ok) {
      libssh2_channel_free(ch);
      libssh2_session_disconnect(sess, "PTY/shell failed");
      libssh2_session_free(sess);
      CloseSock(sock);
      if (impl_->callbacks.on_disconnected) impl_->callbacks.on_disconnected("Failed to allocate remote PTY/shell");
      return;
    }

    if (cfg.keepalive_sec > 0) {
      libssh2_keepalive_config(sess, 1, static_cast<unsigned int>(cfg.keepalive_sec));
    }
    libssh2_session_set_blocking(sess, 0);

    {
      std::lock_guard<std::mutex> lock(impl_->session_mutex);
      impl_->sock = sock;
      impl_->session = sess;
      impl_->shell_channel = ch;
      impl_->connected.store(true);
      for (const auto& rule : cfg.port_forwards) {
        if (rule.auto_start) {
          std::string fwd_err;
          impl_->StartForwardLocked(rule, fwd_err);
        }
      }
    }

    if (impl_->callbacks.on_connected) {
      impl_->callbacks.on_connected(fp, algo);
    }

    if (!cfg.startup_command.empty()) {
      SendInput(cfg.startup_command + "\n");
    }

    auto last_keepalive = std::chrono::steady_clock::now();
    std::string disconnect_reason = "Session closed";
    char buf[16384];

    while (!impl_->stop_flag.load()) {
      bool did_work = false;
      std::string out_chunk;
      bool eof_hit = false;

      {
        std::lock_guard<std::mutex> lock(impl_->session_mutex);
        if (!impl_->session || !impl_->shell_channel) break;

        // 1. Drain outbound user keystrokes
        std::deque<std::string> inputs;
        bool do_resize = false;
        int rcols = 80, rrows = 24;
        {
          std::lock_guard<std::mutex> qlock(impl_->queue_mutex);
          inputs.swap(impl_->pending_input);
          if (impl_->resize_pending) {
            do_resize = true;
            rcols = impl_->pending_cols;
            rrows = impl_->pending_rows;
            impl_->resize_pending = false;
          }
        }

        if (do_resize) {
          libssh2_channel_request_pty_size(impl_->shell_channel, rcols, rrows);
          did_work = true;
        }

        for (auto& chunk : inputs) {
          std::size_t off = 0;
          while (off < chunk.size() && !impl_->stop_flag.load()) {
            ssize_t w = libssh2_channel_write(
                impl_->shell_channel, chunk.data() + off, chunk.size() - off);
            if (w > 0) {
              off += static_cast<std::size_t>(w);
              did_work = true;
            } else if (w == LIBSSH2_ERROR_EAGAIN) {
              std::this_thread::sleep_for(std::chrono::milliseconds(1));
            } else {
              eof_hit = true;
              disconnect_reason = "SSH write error";
              break;
            }
          }
        }

        // 2. Read PTY stdout & stderr
        if (!eof_hit) {
          for (int stream_id : {0, SSH_EXTENDED_DATA_STDERR}) {
            ssize_t n = libssh2_channel_read_ex(impl_->shell_channel, stream_id, buf, sizeof(buf));
            if (n > 0) {
              out_chunk.append(buf, static_cast<std::size_t>(n));
              did_work = true;
            } else if (n < 0 && n != LIBSSH2_ERROR_EAGAIN) {
              eof_hit = true;
              disconnect_reason = "SSH connection lost";
              break;
            }
          }
          if (!eof_hit && libssh2_channel_eof(impl_->shell_channel)) {
            eof_hit = true;
            disconnect_reason = "Remote shell exited";
          }
        }

        // 3. Pump any active Local (-L) port forwards
        if (!eof_hit) {
          impl_->PumpForwardsLocked(did_work);
        }

        // 4. Periodic SSH keepalive
        if (!eof_hit && cfg.keepalive_sec > 0) {
          const auto now = std::chrono::steady_clock::now();
          if (std::chrono::duration_cast<std::chrono::seconds>(now - last_keepalive).count() >=
              cfg.keepalive_sec) {
            int next_sec = 0;
            libssh2_keepalive_send(impl_->session, &next_sec);
            last_keepalive = now;
          }
        }
      }

      if (!out_chunk.empty() && impl_->callbacks.on_output) {
        impl_->callbacks.on_output(out_chunk);
      }
      if (eof_hit) break;
      if (!did_work) {
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
      }
    }

    impl_->CleanupSession();
    if (!impl_->stop_flag.load() && impl_->callbacks.on_disconnected) {
      impl_->callbacks.on_disconnected(disconnect_reason);
    }
  });
}

void SshTransport::Disconnect() {
  impl_->stop_flag.store(true);
  if (impl_->worker.joinable()) {
    impl_->worker.join();
  }
  impl_->CleanupSession();
}

bool SshTransport::IsConnected() const { return impl_->connected.load(); }

void SshTransport::SendInput(std::string_view bytes) {
  if (bytes.empty() || !impl_->connected.load()) return;
  std::lock_guard<std::mutex> lock(impl_->queue_mutex);
  impl_->pending_input.emplace_back(bytes.data(), bytes.size());
}

void SshTransport::Resize(int cols, int rows) {
  std::lock_guard<std::mutex> lock(impl_->queue_mutex);
  impl_->pending_cols = std::clamp(cols, 4, 1000);
  impl_->pending_rows = std::clamp(rows, 4, 500);
  impl_->resize_pending = true;
}

bool SshTransport::AddPortForward(const PortForwardRule& rule, std::string& error_out) {
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  if (!impl_->connected.load()) {
    error_out = "SSH session is not connected";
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
                               std::string& error_out) {
  entries_out.clear();
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;

  libssh2_session_set_blocking(impl_->session, 1);
  std::string resolved = remote_path;
  if (resolved.empty() || resolved == "~") {
    char real_buf[1024]{};
    int rlen = libssh2_sftp_realpath(sftp, ".", real_buf, sizeof(real_buf) - 1);
    resolved = (rlen > 0) ? std::string(real_buf, static_cast<std::size_t>(rlen)) : "/";
  }

  LIBSSH2_SFTP_HANDLE* dir = libssh2_sftp_opendir(sftp, resolved.c_str());
  if (!dir) {
    libssh2_session_set_blocking(impl_->session, 0);
    error_out = "Failed to open remote directory: " + resolved;
    return false;
  }

  char name_buf[512];
  LIBSSH2_SFTP_ATTRIBUTES attrs{};
  while (libssh2_sftp_readdir(dir, name_buf, sizeof(name_buf), &attrs) > 0) {
    std::string name(name_buf);
    if (name == "." || name == "..") continue;
    SftpEntry e;
    e.name = name;
    e.path = (resolved == "/" ? "/" : resolved + "/") + name;
    e.is_dir = (attrs.flags & LIBSSH2_SFTP_ATTR_PERMISSIONS) != 0 &&
               LIBSSH2_SFTP_S_ISDIR(attrs.permissions);
    e.size = (attrs.flags & LIBSSH2_SFTP_ATTR_SIZE) ? attrs.filesize : 0;
    e.mtime = (attrs.flags & LIBSSH2_SFTP_ATTR_ACMODTIME) ? attrs.mtime : 0;
    e.permissions = (attrs.flags & LIBSSH2_SFTP_ATTR_PERMISSIONS) ? attrs.permissions : 0;
    entries_out.push_back(std::move(e));
  }
  libssh2_sftp_closedir(dir);
  libssh2_session_set_blocking(impl_->session, 0);

  std::sort(entries_out.begin(), entries_out.end(), [](const SftpEntry& a, const SftpEntry& b) {
    if (a.is_dir != b.is_dir) return a.is_dir > b.is_dir;
    return a.name < b.name;
  });
  return true;
}

bool SshTransport::SftpDownloadFile(const std::string& remote_path,
                                    const std::string& local_path,
                                    std::function<void(const SftpTransferProgress&)> progress,
                                    std::atomic<bool>* cancel_flag,
                                    std::string& error_out) {
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;

  libssh2_session_set_blocking(impl_->session, 1);
  LIBSSH2_SFTP_ATTRIBUTES attrs{};
  uint64_t total = 0;
  if (libssh2_sftp_stat(sftp, remote_path.c_str(), &attrs) == 0 &&
      (attrs.flags & LIBSSH2_SFTP_ATTR_SIZE)) {
    total = attrs.filesize;
  }

  LIBSSH2_SFTP_HANDLE* rh = libssh2_sftp_open(sftp, remote_path.c_str(), LIBSSH2_FXF_READ, 0);
  if (!rh) {
    libssh2_session_set_blocking(impl_->session, 0);
    error_out = "Cannot open remote file for download: " + remote_path;
    return false;
  }

  std::ofstream out(local_path, std::ios::binary | std::ios::trunc);
  if (!out.is_open()) {
    libssh2_sftp_close(rh);
    libssh2_session_set_blocking(impl_->session, 0);
    error_out = "Cannot open local file for writing: " + local_path;
    return false;
  }

  char buf[32768];
  uint64_t transferred = 0;
  bool ok = true;
  while (true) {
    if (cancel_flag && cancel_flag->load()) {
      error_out = "Cancelled";
      ok = false;
      break;
    }
    ssize_t n = libssh2_sftp_read(rh, buf, sizeof(buf));
    if (n > 0) {
      out.write(buf, n);
      if (!out.good()) {
        error_out = "Local disk write failed";
        ok = false;
        break;
      }
      transferred += static_cast<uint64_t>(n);
      if (progress) progress(SftpTransferProgress{transferred, total});
    } else if (n == 0) {
      break;
    } else {
      error_out = "SFTP read failed";
      ok = false;
      break;
    }
  }
  out.close();
  libssh2_sftp_close(rh);
  libssh2_session_set_blocking(impl_->session, 0);
  return ok;
}

bool SshTransport::SftpUploadFile(const std::string& local_path,
                                  const std::string& remote_path,
                                  std::function<void(const SftpTransferProgress&)> progress,
                                  std::atomic<bool>* cancel_flag,
                                  std::string& error_out) {
  std::ifstream in(local_path, std::ios::binary | std::ios::ate);
  if (!in.is_open()) {
    error_out = "Cannot open local file for upload: " + local_path;
    return false;
  }
  const uint64_t total = static_cast<uint64_t>(in.tellg());
  in.seekg(0, std::ios::beg);

  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;

  libssh2_session_set_blocking(impl_->session, 1);
  LIBSSH2_SFTP_HANDLE* rh = libssh2_sftp_open(
      sftp, remote_path.c_str(),
      LIBSSH2_FXF_WRITE | LIBSSH2_FXF_CREAT | LIBSSH2_FXF_TRUNC,
      LIBSSH2_SFTP_S_IRUSR | LIBSSH2_SFTP_S_IWUSR | LIBSSH2_SFTP_S_IRGRP | LIBSSH2_SFTP_S_IROTH);
  if (!rh) {
    libssh2_session_set_blocking(impl_->session, 0);
    error_out = "Cannot create remote file: " + remote_path;
    return false;
  }

  char buf[32768];
  uint64_t transferred = 0;
  bool ok = true;
  while (in.good()) {
    if (cancel_flag && cancel_flag->load()) {
      error_out = "Cancelled";
      ok = false;
      break;
    }
    in.read(buf, sizeof(buf));
    const std::streamsize got = in.gcount();
    if (got <= 0) break;
    std::size_t off = 0;
    while (off < static_cast<std::size_t>(got)) {
      ssize_t w = libssh2_sftp_write(rh, buf + off, static_cast<std::size_t>(got) - off);
      if (w < 0) {
        error_out = "SFTP write failed";
        ok = false;
        break;
      }
      off += static_cast<std::size_t>(w);
      transferred += static_cast<uint64_t>(w);
    }
    if (!ok) break;
    if (progress) progress(SftpTransferProgress{transferred, total});
  }
  libssh2_sftp_close(rh);
  libssh2_session_set_blocking(impl_->session, 0);
  return ok;
}

bool SshTransport::SftpMkdir(const std::string& remote_path, std::string& error_out) {
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;
  libssh2_session_set_blocking(impl_->session, 1);
  int rc = libssh2_sftp_mkdir(sftp, remote_path.c_str(), 0755);
  libssh2_session_set_blocking(impl_->session, 0);
  if (rc != 0) {
    error_out = "Failed to create remote directory";
    return false;
  }
  return true;
}

bool SshTransport::SftpRename(const std::string& old_path, const std::string& new_path,
                              std::string& error_out) {
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;
  libssh2_session_set_blocking(impl_->session, 1);
  int rc = libssh2_sftp_rename(sftp, old_path.c_str(), new_path.c_str());
  libssh2_session_set_blocking(impl_->session, 0);
  if (rc != 0) {
    error_out = "Failed to rename remote path";
    return false;
  }
  return true;
}

bool SshTransport::SftpRemove(const std::string& remote_path, bool is_dir,
                              std::string& error_out) {
  std::lock_guard<std::mutex> lock(impl_->session_mutex);
  LIBSSH2_SFTP* sftp = impl_->EnsureSftpLocked(error_out);
  if (!sftp) return false;
  libssh2_session_set_blocking(impl_->session, 1);
  int rc = is_dir ? libssh2_sftp_rmdir(sftp, remote_path.c_str())
                  : libssh2_sftp_unlink(sftp, remote_path.c_str());
  libssh2_session_set_blocking(impl_->session, 0);
  if (rc != 0) {
    error_out = is_dir ? "Failed to remove remote directory" : "Failed to delete remote file";
    return false;
  }
  return true;
}

}  // namespace crossdesk::ssh_term
