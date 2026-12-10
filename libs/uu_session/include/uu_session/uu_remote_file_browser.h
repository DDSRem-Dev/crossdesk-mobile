#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace crossdesk::uu {

// Lightweight C++17 client-side implementation of CrossDesk's "file_browser" v1 wire protocol
// over kControlStream. Uses Pimpl so Objective-C++ / JNI callers need zero third-party headers.
class UuRemoteFileBrowser {
 public:
  using SendControlFn = std::function<bool(const std::string& json_payload)>;
  using EventCallbackFn = std::function<void(const std::string& event_json)>;

  UuRemoteFileBrowser(SendControlFn send_control, EventCallbackFn on_event);
  ~UuRemoteFileBrowser();

  void Reset();

  // Requests remote directory listing ("" = remote home, "@roots" = drives/root, or path).
  // Returns request_id (> 0) or 0 if send failed.
  uint32_t RequestList(const std::string& remote_path);
  void CancelList(uint32_t request_id);

  // Requests remote host to push |remote_paths| down kFileStream to this mobile client.
  uint32_t RequestDownload(const std::vector<std::string>& remote_paths);

  // Inspects a raw JSON string arriving on kControlStream.
  // Returns true if the packet was a "file_browser" packet and was consumed.
  bool TryHandleControlPacket(const char* data, std::size_t size);

 private:
  struct Impl;
  std::unique_ptr<Impl> impl_;
};

}  // namespace crossdesk::uu
