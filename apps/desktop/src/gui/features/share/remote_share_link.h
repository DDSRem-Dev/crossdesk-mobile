/*
 * Unified cross-platform remote share link protocol (Desktop + iOS + Android).
 * Format: crossdesk://connect?v=1&p=<Base64URL(compact JSON)>
 */

#ifndef CROSSDESK_GUI_FEATURES_SHARE_REMOTE_SHARE_LINK_H_
#define CROSSDESK_GUI_FEATURES_SHARE_REMOTE_SHARE_LINK_H_

#include <algorithm>
#include <cctype>
#include <cstddef>
#include <cstdint>
#include <nlohmann/json.hpp>
#include <optional>
#include <string>
#include <string_view>

namespace crossdesk::share {

inline constexpr int kDefaultSignalPort = 9099;

struct RemoteSharePayload {
  std::string remote_id;     // Normalized 9-digit device ID or LAN host:port
  std::string device_name;   // Optional human-readable device name
  std::string password;      // Optional access password (fixed or temporary)
  std::string server_host;   // Empty => Official CrossDesk server
  int server_port = 0;       // 0 or 9099 when official; 1..65535 when self-hosted
  bool view_only = false;    // Optional view-only mode flag
  std::string raw_token;     // Extracted Base64URL payload `p` for deduping

  bool IsSelfHosted() const { return !server_host.empty(); }
  int EffectiveServerPort() const {
    return (server_port >= 1 && server_port <= 65535) ? server_port : kDefaultSignalPort;
  }
  std::string ServerDisplay(const std::string& official_label) const {
    if (!IsSelfHosted()) return official_label;
    return server_host + ":" + std::to_string(EffectiveServerPort());
  }
  std::string ServerDisplay(bool zh) const {
    return ServerDisplay(zh ? std::string("官方服务器") : std::string("Official Server"));
  }
};

namespace detail {

inline std::string Base64UrlEncode(std::string_view in) {
  static constexpr char kAlphabet[] =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
  std::string out;
  out.reserve(((in.size() + 2) / 3) * 4);
  size_t i = 0;
  while (i + 3 <= in.size()) {
    const uint32_t v = (static_cast<uint8_t>(in[i]) << 16) |
                       (static_cast<uint8_t>(in[i + 1]) << 8) |
                       static_cast<uint8_t>(in[i + 2]);
    out.push_back(kAlphabet[(v >> 18) & 63]);
    out.push_back(kAlphabet[(v >> 12) & 63]);
    out.push_back(kAlphabet[(v >> 6) & 63]);
    out.push_back(kAlphabet[v & 63]);
    i += 3;
  }
  if (i < in.size()) {
    const uint32_t b0 = static_cast<uint8_t>(in[i]);
    const uint32_t b1 = (i + 1 < in.size()) ? static_cast<uint8_t>(in[i + 1]) : 0;
    const uint32_t v = (b0 << 16) | (b1 << 8);
    out.push_back(kAlphabet[(v >> 18) & 63]);
    out.push_back(kAlphabet[(v >> 12) & 63]);
    if (i + 1 < in.size()) out.push_back(kAlphabet[(v >> 6) & 63]);
  }
  return out;
}

inline std::optional<std::string> Base64UrlDecode(std::string_view in) {
  if (in.empty() || in.size() > 2048) return std::nullopt;
  auto val = [](char c) -> int {
    if (c >= 'A' && c <= 'Z') return c - 'A';
    if (c >= 'a' && c <= 'z') return c - 'a' + 26;
    if (c >= '0' && c <= '9') return c - '0' + 52;
    if (c == '-' || c == '+') return 62;
    if (c == '_' || c == '/') return 63;
    return -1;
  };
  std::string out;
  out.reserve((in.size() * 3) / 4);
  uint32_t buf = 0;
  int bits = 0;
  for (char c : in) {
    if (c == '=') break;
    const int v = val(c);
    if (v < 0) return std::nullopt;
    buf = (buf << 6) | static_cast<uint32_t>(v);
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      out.push_back(static_cast<char>((buf >> bits) & 0xffu));
    }
  }
  return out;
}

inline std::string Trim(std::string_view s) {
  size_t a = 0, b = s.size();
  while (a < b && std::isspace(static_cast<unsigned char>(s[a]))) ++a;
  while (b > a && std::isspace(static_cast<unsigned char>(s[b - 1]))) --b;
  return std::string(s.substr(a, b - a));
}

inline bool HasControlChars(std::string_view s) {
  return std::any_of(s.begin(), s.end(),
                     [](unsigned char c) { return c < 32 || c == 127; });
}

inline std::string NormalizeRemoteId(std::string_view raw) {
  std::string trimmed = Trim(raw);
  if (trimmed.find(':') != std::string::npos) return trimmed;
  std::string digits;
  for (char c : trimmed) {
    if (std::isdigit(static_cast<unsigned char>(c))) digits.push_back(c);
    else if (!std::isspace(static_cast<unsigned char>(c)) && c != '-') return trimmed;
  }
  return digits;
}

}  // namespace detail

inline std::string FormatSpacedId(std::string_view id) {
  const std::string norm = detail::NormalizeRemoteId(id);
  if (norm.size() == 9 &&
      std::all_of(norm.begin(), norm.end(), [](unsigned char c) { return std::isdigit(c); })) {
    return norm.substr(0, 3) + " " + norm.substr(3, 3) + " " + norm.substr(6, 3);
  }
  return norm;
}

inline std::string EncodeShareUri(const RemoteSharePayload& payload) {
  nlohmann::json j = nlohmann::json::object();
  j["id"] = detail::NormalizeRemoteId(payload.remote_id);
  if (!payload.device_name.empty()) {
    std::string name = payload.device_name;
    if (name.size() > 64) name.resize(64);
    j["n"] = name;
  }
  if (!payload.password.empty()) j["pw"] = payload.password;
  if (!payload.server_host.empty()) {
    j["s"] = detail::Trim(payload.server_host);
    if (payload.server_port >= 1 && payload.server_port <= 65535 &&
        payload.server_port != kDefaultSignalPort) {
      j["pt"] = payload.server_port;
    }
  }
  if (payload.view_only) j["vo"] = 1;
  return "crossdesk://connect?v=1&p=" + detail::Base64UrlEncode(j.dump());
}

struct ShareCardStrings {
  std::string header;
  std::string device_label;
  std::string server_label;
  std::string link_label;
  std::string official_server;
  std::string pwd_included;
  std::string pwd_required;
  std::string footer;
};

inline std::string FormatShareCard(const RemoteSharePayload& payload,
                                   const ShareCardStrings& s) {
  const std::string uri = EncodeShareUri(payload);
  const std::string id_fmt = FormatSpacedId(payload.remote_id);
  const std::string dev_line =
      payload.device_name.empty() ? id_fmt : (payload.device_name + " (" + id_fmt + ")");
  const std::string server = payload.ServerDisplay(s.official_server);
  const std::string pwd_note = !payload.password.empty() ? s.pwd_included : s.pwd_required;
  return s.header + "\n" +
         s.device_label + dev_line + "\n" +
         s.server_label + server + " · " + pwd_note + "\n" +
         s.link_label + uri + "\n" +
         s.footer;
}

inline std::string FormatShareCard(const RemoteSharePayload& payload, bool zh) {
  if (zh) {
    return FormatShareCard(
        payload,
        {"CrossDesk 远控分享", "设备：", "节点：", "口令：", "官方服务器", "含访问密码",
         "连接时输入密码", "复制整段内容打开 CrossDesk 即可一键连接"});
  }
  return FormatShareCard(
      payload,
      {"CrossDesk Remote Share", "Device: ", "Server: ", "Link: ", "Official Server",
       "includes password", "password required on connect",
       "Copy this message and open CrossDesk to connect in one click"});
}

inline std::optional<RemoteSharePayload> ExtractAndParseShareLink(std::string_view text) {
  if (text.empty() || text.size() > 8192) return std::nullopt;
  // Case-insensitive search for "crossdesk://connect?"
  static constexpr std::string_view kNeedle = "crossdesk://connect?";
  std::string lower(text.size(), '\0');
  std::transform(text.begin(), text.end(), lower.begin(),
                 [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
  const size_t start = lower.find(kNeedle);
  if (start == std::string::npos) return std::nullopt;

  // Read URI until whitespace or delimiter.
  size_t end = start + kNeedle.size();
  while (end < text.size()) {
    const unsigned char c = static_cast<unsigned char>(text[end]);
    if (std::isspace(c) || c == '"' || c == '\'' || c == '>' || c == ')' || c == ']') break;
    ++end;
  }
  const std::string_view query = text.substr(start + kNeedle.size(), end - (start + kNeedle.size()));

  // Extract `p=` query parameter.
  std::string_view p_token;
  size_t pos = 0;
  while (pos < query.size()) {
    const size_t amp = query.find('&', pos);
    const std::string_view part =
        (amp == std::string_view::npos) ? query.substr(pos) : query.substr(pos, amp - pos);
    if (part.size() > 2 && part[0] == 'p' && part[1] == '=') {
      p_token = part.substr(2);
      break;
    }
    if (amp == std::string_view::npos) break;
    pos = amp + 1;
  }
  if (p_token.empty()) return std::nullopt;

  const auto decoded = detail::Base64UrlDecode(p_token);
  if (!decoded) return std::nullopt;

  const auto parsed = nlohmann::json::parse(*decoded, nullptr, false);
  if (!parsed.is_object()) return std::nullopt;

  RemoteSharePayload out;
  out.raw_token = std::string(p_token);
  if (!parsed.contains("id") || !parsed["id"].is_string()) return std::nullopt;
  out.remote_id = detail::NormalizeRemoteId(parsed["id"].get<std::string>());
  if (out.remote_id.empty() || detail::HasControlChars(out.remote_id)) return std::nullopt;
  // Require either 9-digit device ID or LAN host:port.
  const bool is_nine_digits = out.remote_id.size() == 9 &&
      std::all_of(out.remote_id.begin(), out.remote_id.end(),
                  [](unsigned char c) { return std::isdigit(c); });
  const bool is_lan = out.remote_id.find(':') != std::string::npos && out.remote_id.size() >= 3;
  if (!is_nine_digits && !is_lan) return std::nullopt;

  if (parsed.contains("n") && parsed["n"].is_string()) {
    std::string n = detail::Trim(parsed["n"].get<std::string>());
    if (!detail::HasControlChars(n)) out.device_name = n.substr(0, 64);
  }
  if (parsed.contains("pw") && parsed["pw"].is_string()) {
    std::string pw = parsed["pw"].get<std::string>();
    if (!detail::HasControlChars(pw) && pw.size() <= 64) out.password = std::move(pw);
  }
  if (parsed.contains("s") && parsed["s"].is_string()) {
    std::string host = detail::Trim(parsed["s"].get<std::string>());
    if (!detail::HasControlChars(host) && host.size() <= 253) {
      // Treat api.crossdesk.cn as official server.
      std::string hl = host;
      std::transform(hl.begin(), hl.end(), hl.begin(),
                     [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
      if (hl != "api.crossdesk.cn") {
        out.server_host = std::move(host);
        out.server_port = kDefaultSignalPort;
      }
    }
  }
  if (out.IsSelfHosted() && parsed.contains("pt") && parsed["pt"].is_number_integer()) {
    const int pt = parsed["pt"].get<int>();
    if (pt >= 1 && pt <= 65535) out.server_port = pt;
  }
  if (parsed.contains("vo")) {
    if (parsed["vo"].is_boolean()) out.view_only = parsed["vo"].get<bool>();
    else if (parsed["vo"].is_number_integer()) out.view_only = parsed["vo"].get<int>() != 0;
  }
  return out;
}

}  // namespace crossdesk::share

#endif
