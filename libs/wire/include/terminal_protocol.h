#ifndef CROSSDESK_WIRE_TERMINAL_PROTOCOL_H_
#define CROSSDESK_WIRE_TERMINAL_PROTOCOL_H_

#include <cstddef>
#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

#include <stream_names.h>

namespace crossdesk::terminal_wire {

inline constexpr uint16_t kFrameMagic = 0x5854;  // 'XT'
inline constexpr uint8_t kProtocolVersion = 1;
inline constexpr std::size_t kFrameHeaderSize = 18;  // 2 + 1 + 1 + 2 + 8 + 4

enum class Opcode : uint8_t {
  OpenReq = 0x01,
  OpenAck = 0x02,
  AttachReq = 0x03,
  HydrateAck = 0x04,
  DataIn = 0x05,
  DataOut = 0x06,
  WindowAck = 0x07,
  Resize = 0x08,
  Signal = 0x09,
  ListReq = 0x0A,
  ListResp = 0x0B,
  Close = 0x0C,
  Exited = 0x0D,
  OscClipboard = 0x0E,
  Error = 0x0F,
};

enum class SignalCode : int32_t {
  Hup = 1,
  Int = 2,
  Kill = 9,
  Term = 15,
};

struct Frame {
  Opcode opcode = Opcode::Error;
  uint16_t term_num = 0;
  uint64_t stream_offset = 0;
  std::string payload;
};

struct SessionSummary {
  std::string term_id;
  uint16_t term_num = 0;
  std::string title;
  std::string dynamic_title;
  std::string cwd;
  std::string shell;
  uint16_t cols = 80;
  uint16_t rows = 24;
  std::string state = "running";  // "running" | "exited"
  std::optional<int32_t> exit_code;
  bool persistent = true;
  uint64_t stream_offset = 0;
};

struct OpenRequest {
  uint32_t request_id = 0;
  std::string custom_title;
  std::string shell;
  std::string cwd;
  uint16_t cols = 80;
  uint16_t rows = 24;
  bool persistent = true;
};

struct OpenAck {
  uint32_t request_id = 0;
  bool ok = false;
  std::string error;
  SessionSummary summary;
};

struct AttachRequest {
  std::string term_id;
  uint64_t known_offset = 0;
  uint32_t window_bytes = static_cast<uint32_t>(kTerminalWindowBytes);
  uint16_t cols = 0;
  uint16_t rows = 0;
};

struct HydrateAck {
  bool ok = false;
  std::string error;
  SessionSummary summary;
  std::string hydrate_mode;  // "delta" | "vt_snapshot"
  std::string data;
};

struct ResizePayload {
  uint16_t cols = 80;
  uint16_t rows = 24;
};

struct WindowAckPayload {
  uint64_t consumed_offset = 0;
  uint32_t window_bytes = static_cast<uint32_t>(kTerminalWindowBytes);
};

// Encodes a binary terminal frame (18-byte little-endian header + payload).
// Returns empty vector if payload exceeds kMaxTerminalFrameBytes.
std::vector<char> EncodeFrame(const Frame& frame);

// Decodes a binary terminal frame. Returns nullopt on malformed or oversized input.
std::optional<Frame> DecodeFrame(const char* data, std::size_t size);
inline std::optional<Frame> DecodeFrame(std::string_view bytes) {
  return DecodeFrame(bytes.data(), bytes.size());
}

// Payload codecs
std::string EncodeOpenRequest(const OpenRequest& req);
std::optional<OpenRequest> DecodeOpenRequest(std::string_view payload);

std::string EncodeOpenAck(const OpenAck& ack);
std::optional<OpenAck> DecodeOpenAck(std::string_view payload);

std::string EncodeAttachRequest(const AttachRequest& req);
std::optional<AttachRequest> DecodeAttachRequest(std::string_view payload);

// HydrateAck packs [4-byte LE meta_json_len][meta_json][raw_vt_bytes]
// so raw terminal bytes never undergo Base64 expansion.
std::string EncodeHydrateAck(const HydrateAck& ack);
std::optional<HydrateAck> DecodeHydrateAck(std::string_view payload);

std::string EncodeListResponse(const std::vector<SessionSummary>& sessions);
std::optional<std::vector<SessionSummary>> DecodeListResponse(std::string_view payload);

std::string EncodeResize(uint16_t cols, uint16_t rows);
std::optional<ResizePayload> DecodeResize(std::string_view payload);

std::string EncodeWindowAck(uint64_t consumed_offset, uint32_t window_bytes);
std::optional<WindowAckPayload> DecodeWindowAck(std::string_view payload);

std::string EncodeSignal(int32_t signal_code);
std::optional<int32_t> DecodeSignal(std::string_view payload);

std::string EncodeExited(std::optional<int32_t> exit_code, std::string_view reason);
bool DecodeExited(std::string_view payload, std::optional<int32_t>& exit_code, std::string& reason);

}  // namespace crossdesk::terminal_wire

#endif  // CROSSDESK_WIRE_TERMINAL_PROTOCOL_H_
