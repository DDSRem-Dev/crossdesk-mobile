#include "terminal_protocol.h"

#include <algorithm>
#include <cstring>
#include <nlohmann/json.hpp>

namespace crossdesk::terminal_wire {

namespace {

using nlohmann::json;

void WriteU16LE(char* dst, uint16_t v) {
  dst[0] = static_cast<char>(v & 0xFF);
  dst[1] = static_cast<char>((v >> 8) & 0xFF);
}

void WriteU32LE(char* dst, uint32_t v) {
  dst[0] = static_cast<char>(v & 0xFF);
  dst[1] = static_cast<char>((v >> 8) & 0xFF);
  dst[2] = static_cast<char>((v >> 16) & 0xFF);
  dst[3] = static_cast<char>((v >> 24) & 0xFF);
}

void WriteU64LE(char* dst, uint64_t v) {
  for (int i = 0; i < 8; ++i) {
    dst[i] = static_cast<char>((v >> (i * 8)) & 0xFF);
  }
}

uint16_t ReadU16LE(const char* src) {
  return static_cast<uint16_t>(static_cast<uint8_t>(src[0])) |
         (static_cast<uint16_t>(static_cast<uint8_t>(src[1])) << 8);
}

uint32_t ReadU32LE(const char* src) {
  return static_cast<uint32_t>(static_cast<uint8_t>(src[0])) |
         (static_cast<uint32_t>(static_cast<uint8_t>(src[1])) << 8) |
         (static_cast<uint32_t>(static_cast<uint8_t>(src[2])) << 16) |
         (static_cast<uint32_t>(static_cast<uint8_t>(src[3])) << 24);
}

uint64_t ReadU64LE(const char* src) {
  uint64_t v = 0;
  for (int i = 0; i < 8; ++i) {
    v |= static_cast<uint64_t>(static_cast<uint8_t>(src[i])) << (i * 8);
  }
  return v;
}

std::string SafeDump(const json& j) {
  return j.dump(-1, ' ', false, json::error_handler_t::replace);
}

uint16_t ClampCols(uint16_t v, uint16_t fallback) {
  if (v == 0) return fallback;
  return std::min<uint16_t>(std::max<uint16_t>(v, 4), 1000);
}

uint16_t ClampRows(uint16_t v, uint16_t fallback) {
  if (v == 0) return fallback;
  return std::min<uint16_t>(std::max<uint16_t>(v, 2), 500);
}

json SummaryToJson(const SessionSummary& s) {
  json j = {
      {"term_id", s.term_id},
      {"term_num", s.term_num},
      {"title", s.title},
      {"dynamic_title", s.dynamic_title},
      {"cwd", s.cwd},
      {"shell", s.shell},
      {"cols", s.cols},
      {"rows", s.rows},
      {"state", s.state},
      {"persistent", s.persistent},
      {"stream_offset", s.stream_offset},
  };
  if (s.exit_code.has_value()) {
    j["exit_code"] = *s.exit_code;
  }
  return j;
}

SessionSummary SummaryFromJson(const json& j) {
  SessionSummary s;
  s.term_id = j.value("term_id", std::string{});
  s.term_num = static_cast<uint16_t>(j.value("term_num", 0));
  s.title = j.value("title", std::string{});
  s.dynamic_title = j.value("dynamic_title", std::string{});
  s.cwd = j.value("cwd", std::string{});
  s.shell = j.value("shell", std::string{});
  s.cols = ClampCols(static_cast<uint16_t>(j.value("cols", 80)), 80);
  s.rows = ClampRows(static_cast<uint16_t>(j.value("rows", 24)), 24);
  s.state = j.value("state", std::string{"running"});
  s.persistent = j.value("persistent", true);
  s.stream_offset = j.value("stream_offset", uint64_t{0});
  if (j.contains("exit_code") && j["exit_code"].is_number_integer()) {
    s.exit_code = j["exit_code"].get<int32_t>();
  }
  return s;
}

}  // namespace

std::vector<char> EncodeFrame(const Frame& frame) {
  if (frame.payload.size() > kMaxTerminalFrameBytes) {
    return {};
  }
  std::vector<char> out(kFrameHeaderSize + frame.payload.size());
  WriteU16LE(out.data() + 0, kFrameMagic);
  out[2] = static_cast<char>(kProtocolVersion);
  out[3] = static_cast<char>(frame.opcode);
  WriteU16LE(out.data() + 4, frame.term_num);
  WriteU64LE(out.data() + 6, frame.stream_offset);
  WriteU32LE(out.data() + 14, static_cast<uint32_t>(frame.payload.size()));
  if (!frame.payload.empty()) {
    std::memcpy(out.data() + kFrameHeaderSize, frame.payload.data(), frame.payload.size());
  }
  return out;
}

std::optional<Frame> DecodeFrame(const char* data, std::size_t size) {
  if (!data || size < kFrameHeaderSize) return std::nullopt;
  if (ReadU16LE(data + 0) != kFrameMagic) return std::nullopt;
  if (static_cast<uint8_t>(data[2]) != kProtocolVersion) return std::nullopt;
  const uint8_t op_raw = static_cast<uint8_t>(data[3]);
  if (op_raw < static_cast<uint8_t>(Opcode::OpenReq) ||
      op_raw > static_cast<uint8_t>(Opcode::Error)) {
    return std::nullopt;
  }
  const uint32_t payload_len = ReadU32LE(data + 14);
  if (payload_len > kMaxTerminalFrameBytes || size != kFrameHeaderSize + payload_len) {
    return std::nullopt;
  }
  Frame f;
  f.opcode = static_cast<Opcode>(op_raw);
  f.term_num = ReadU16LE(data + 4);
  f.stream_offset = ReadU64LE(data + 6);
  if (payload_len > 0) {
    f.payload.assign(data + kFrameHeaderSize, payload_len);
  }
  return f;
}

std::string EncodeOpenRequest(const OpenRequest& req) {
  return SafeDump(json{
      {"request_id", req.request_id},
      {"custom_title", req.custom_title},
      {"shell", req.shell},
      {"cwd", req.cwd},
      {"cols", ClampCols(req.cols, 80)},
      {"rows", ClampRows(req.rows, 24)},
      {"persistent", req.persistent},
  });
}

std::optional<OpenRequest> DecodeOpenRequest(std::string_view payload) {
  try {
    const auto j = json::parse(payload.begin(), payload.end());
    if (!j.is_object()) return std::nullopt;
    OpenRequest r;
    r.request_id = j.value("request_id", uint32_t{0});
    r.custom_title = j.value("custom_title", std::string{});
    r.shell = j.value("shell", std::string{});
    r.cwd = j.value("cwd", std::string{});
    r.cols = ClampCols(static_cast<uint16_t>(j.value("cols", 80)), 80);
    r.rows = ClampRows(static_cast<uint16_t>(j.value("rows", 24)), 24);
    r.persistent = j.value("persistent", true);
    return r;
  } catch (...) {
    return std::nullopt;
  }
}

std::string EncodeOpenAck(const OpenAck& ack) {
  return SafeDump(json{
      {"request_id", ack.request_id},
      {"ok", ack.ok},
      {"error", ack.error},
      {"summary", SummaryToJson(ack.summary)},
  });
}

std::optional<OpenAck> DecodeOpenAck(std::string_view payload) {
  try {
    const auto j = json::parse(payload.begin(), payload.end());
    if (!j.is_object()) return std::nullopt;
    OpenAck ack;
    ack.request_id = j.value("request_id", uint32_t{0});
    ack.ok = j.value("ok", false);
    ack.error = j.value("error", std::string{});
    if (j.contains("summary") && j["summary"].is_object()) {
      ack.summary = SummaryFromJson(j["summary"]);
    }
    return ack;
  } catch (...) {
    return std::nullopt;
  }
}

std::string EncodeAttachRequest(const AttachRequest& req) {
  return SafeDump(json{
      {"term_id", req.term_id},
      {"known_offset", req.known_offset},
      {"window_bytes", req.window_bytes},
      {"cols", req.cols},
      {"rows", req.rows},
  });
}

std::optional<AttachRequest> DecodeAttachRequest(std::string_view payload) {
  try {
    const auto j = json::parse(payload.begin(), payload.end());
    if (!j.is_object()) return std::nullopt;
    AttachRequest req;
    req.term_id = j.value("term_id", std::string{});
    req.known_offset = j.value("known_offset", uint64_t{0});
    req.window_bytes = j.value("window_bytes", static_cast<uint32_t>(kTerminalWindowBytes));
    req.cols = static_cast<uint16_t>(j.value("cols", 0));
    req.rows = static_cast<uint16_t>(j.value("rows", 0));
    return req;
  } catch (...) {
    return std::nullopt;
  }
}

std::string EncodeHydrateAck(const HydrateAck& ack) {
  const std::string meta = SafeDump(json{
      {"ok", ack.ok},
      {"error", ack.error},
      {"hydrate_mode", ack.hydrate_mode},
      {"summary", SummaryToJson(ack.summary)},
  });
  std::string out(4 + meta.size() + ack.data.size(), '\0');
  WriteU32LE(out.data(), static_cast<uint32_t>(meta.size()));
  std::memcpy(out.data() + 4, meta.data(), meta.size());
  if (!ack.data.empty()) {
    std::memcpy(out.data() + 4 + meta.size(), ack.data.data(), ack.data.size());
  }
  return out;
}

std::optional<HydrateAck> DecodeHydrateAck(std::string_view payload) {
  if (payload.size() < 4) return std::nullopt;
  const uint32_t meta_len = ReadU32LE(payload.data());
  if (meta_len == 0 || static_cast<std::size_t>(meta_len) > payload.size() - 4) return std::nullopt;
  try {
    const auto j = json::parse(payload.data() + 4, payload.data() + 4 + meta_len);
    if (!j.is_object()) return std::nullopt;
    HydrateAck ack;
    ack.ok = j.value("ok", false);
    ack.error = j.value("error", std::string{});
    ack.hydrate_mode = j.value("hydrate_mode", std::string{"delta"});
    if (j.contains("summary") && j["summary"].is_object()) {
      ack.summary = SummaryFromJson(j["summary"]);
    }
    const std::size_t data_off = static_cast<std::size_t>(4) + static_cast<std::size_t>(meta_len);
    if (data_off < payload.size()) {
      ack.data.assign(payload.data() + data_off, payload.size() - data_off);
    }
    return ack;
  } catch (...) {
    return std::nullopt;
  }
}

std::string EncodeListResponse(const std::vector<SessionSummary>& sessions) {
  json arr = json::array();
  for (const auto& s : sessions) arr.push_back(SummaryToJson(s));
  return SafeDump(arr);
}

std::optional<std::vector<SessionSummary>> DecodeListResponse(std::string_view payload) {
  try {
    const auto j = json::parse(payload.begin(), payload.end());
    if (!j.is_array()) return std::nullopt;
    std::vector<SessionSummary> out;
    out.reserve(j.size());
    for (const auto& item : j) {
      if (item.is_object()) out.push_back(SummaryFromJson(item));
    }
    return out;
  } catch (...) {
    return std::nullopt;
  }
}

std::string EncodeResize(uint16_t cols, uint16_t rows) {
  std::string out(4, '\0');
  WriteU16LE(out.data() + 0, ClampCols(cols, 80));
  WriteU16LE(out.data() + 2, ClampRows(rows, 24));
  return out;
}

std::optional<ResizePayload> DecodeResize(std::string_view payload) {
  if (payload.size() != 4) return std::nullopt;
  ResizePayload r;
  r.cols = ClampCols(ReadU16LE(payload.data() + 0), 80);
  r.rows = ClampRows(ReadU16LE(payload.data() + 2), 24);
  return r;
}

std::string EncodeWindowAck(uint64_t consumed_offset, uint32_t window_bytes) {
  std::string out(12, '\0');
  WriteU64LE(out.data() + 0, consumed_offset);
  WriteU32LE(out.data() + 8, window_bytes);
  return out;
}

std::optional<WindowAckPayload> DecodeWindowAck(std::string_view payload) {
  if (payload.size() != 12) return std::nullopt;
  WindowAckPayload w;
  w.consumed_offset = ReadU64LE(payload.data() + 0);
  w.window_bytes = ReadU32LE(payload.data() + 8);
  return w;
}

std::string EncodeSignal(int32_t signal_code) {
  std::string out(4, '\0');
  WriteU32LE(out.data(), static_cast<uint32_t>(signal_code));
  return out;
}

std::optional<int32_t> DecodeSignal(std::string_view payload) {
  if (payload.size() != 4) return std::nullopt;
  return static_cast<int32_t>(ReadU32LE(payload.data()));
}

std::string EncodeExited(std::optional<int32_t> exit_code, std::string_view reason) {
  json j = {{"reason", std::string(reason)}};
  if (exit_code.has_value()) j["exit_code"] = *exit_code;
  return SafeDump(j);
}

bool DecodeExited(std::string_view payload, std::optional<int32_t>& exit_code, std::string& reason) {
  try {
    const auto j = json::parse(payload.begin(), payload.end());
    if (!j.is_object()) return false;
    reason = j.value("reason", std::string{});
    if (j.contains("exit_code") && j["exit_code"].is_number_integer()) {
      exit_code = j["exit_code"].get<int32_t>();
    } else {
      exit_code = std::nullopt;
    }
    return true;
  } catch (...) {
    return false;
  }
}

}  // namespace crossdesk::terminal_wire
