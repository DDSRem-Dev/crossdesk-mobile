#include "uu_session/uu_remote_file_browser.h"

#include <cctype>
#include <map>
#include <mutex>
#include <string_view>
#include <utility>

#include <nlohmann/json.hpp>

namespace crossdesk::uu {

struct UuRemoteFileBrowser::Impl {
  struct PendingListing {
    uint32_t user_request_id = 0;
    std::string requested_path;
    std::string resolved_path;
    std::string parent_path;
    std::string active_cursor;
    nlohmann::json entries = nlohmann::json::array();
    bool cancelled = false;
  };

  struct WireWaiter {
    enum class Kind : uint8_t { ListPage = 0, DownloadCopy = 1 };
    Kind kind = Kind::ListPage;
    uint32_t user_request_id = 0;
  };

  SendControlFn send_control;
  EventCallbackFn on_event;
  std::mutex mutex;
  uint32_t next_id = 1;
  std::map<uint32_t, PendingListing> listings;
  std::map<uint32_t, WireWaiter> wire_waiters;

  Impl(SendControlFn sc, EventCallbackFn ev)
      : send_control(std::move(sc)), on_event(std::move(ev)) {}

  void EmitEvent(const nlohmann::json& j) const {
    if (on_event) {
      on_event(j.dump(-1, ' ', false, nlohmann::json::error_handler_t::replace));
    }
  }

  bool SendPacketLocked(nlohmann::json packet) {
    if (!send_control) return false;
    packet["type"] = "file_browser";
    packet["version"] = 1;
    return send_control(packet.dump(-1, ' ', false, nlohmann::json::error_handler_t::replace));
  }

  void RequestNextPageLocked(uint32_t user_request_id, const std::string& path,
                             const std::string& cursor) {
    const uint32_t wire_id = next_id++;
    nlohmann::json req = {
        {"id", wire_id},
        {"op", "list"},
        {"path", path},
        {"pagination", 1},
    };
    if (!cursor.empty()) {
      req["cursor"] = cursor;
    }
    wire_waiters[wire_id] = WireWaiter{WireWaiter::Kind::ListPage, user_request_id};
    if (!SendPacketLocked(std::move(req))) {
      wire_waiters.erase(wire_id);
      listings.erase(user_request_id);
      EmitEvent({
          {"event", "list_result"},
          {"requestId", user_request_id},
          {"ok", false},
          {"error", "send_failed"},
      });
    }
  }
};

UuRemoteFileBrowser::UuRemoteFileBrowser(SendControlFn send_control, EventCallbackFn on_event)
    : impl_(std::make_unique<Impl>(std::move(send_control), std::move(on_event))) {}

UuRemoteFileBrowser::~UuRemoteFileBrowser() = default;

void UuRemoteFileBrowser::Reset() {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  impl_->listings.clear();
  impl_->wire_waiters.clear();
}

uint32_t UuRemoteFileBrowser::RequestList(const std::string& remote_path) {
  std::lock_guard<std::mutex> lock(impl_->mutex);
  if (impl_->listings.size() >= 32) return 0;
  const uint32_t user_id = impl_->next_id++;
  Impl::PendingListing pl;
  pl.user_request_id = user_id;
  pl.requested_path = remote_path;
  impl_->listings[user_id] = std::move(pl);
  impl_->RequestNextPageLocked(user_id, remote_path, "");
  return user_id;
}

void UuRemoteFileBrowser::CancelList(uint32_t request_id) {
  std::string cursor_to_release;
  std::lock_guard<std::mutex> lock(impl_->mutex);
  auto it = impl_->listings.find(request_id);
  if (it != impl_->listings.end()) {
    it->second.cancelled = true;
    cursor_to_release = it->second.active_cursor;
    impl_->listings.erase(it);
  }
  if (!cursor_to_release.empty()) {
    impl_->SendPacketLocked({
        {"id", impl_->next_id++},
        {"op", "list_cancel"},
        {"cursor", cursor_to_release},
    });
  }
}

uint32_t UuRemoteFileBrowser::RequestDownload(const std::vector<std::string>& remote_paths) {
  if (remote_paths.empty()) return 0;
  std::lock_guard<std::mutex> lock(impl_->mutex);
  const uint32_t req_id = impl_->next_id++;
  const std::string tid = "dl-" + std::to_string(req_id);
  nlohmann::json req = {
      {"id", req_id},
      {"op", "copy"},
      {"paths", remote_paths},
      {"destination", "/mobile_received"},
      {"transfer_id", tid},
      {"file_results", true},
  };
  impl_->wire_waiters[req_id] = Impl::WireWaiter{Impl::WireWaiter::Kind::DownloadCopy, req_id};
  if (!impl_->SendPacketLocked(std::move(req))) {
    impl_->wire_waiters.erase(req_id);
    return 0;
  }
  return req_id;
}

bool UuRemoteFileBrowser::TryHandleControlPacket(const char* data, std::size_t size) {
  if (!data || size < 15) return false;
  const std::string_view sv(data, size);
  if (sv.find("\"file_browser\"") == std::string_view::npos) {
    return false;
  }
  auto msg = nlohmann::json::parse(data, data + size, nullptr, false);
  if (!msg.is_object() || msg.value("type", "") != "file_browser" || msg.value("version", 0) != 1) {
    return false;
  }
  if (!msg.contains("id") || !msg["id"].is_number_unsigned()) {
    return true;
  }
  const uint32_t wire_id = static_cast<uint32_t>(msg["id"].get<uint64_t>());
  const std::string op = msg.value("op", "");

  if (op == "prepare") {
    nlohmann::json reply = {
        {"id", wire_id},
        {"op", "reply"},
        {"ok", true},
    };
    if (msg.contains("transfer_id") && msg["transfer_id"].is_string()) {
      reply["transfer_id"] = msg["transfer_id"];
    }
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->SendPacketLocked(std::move(reply));
    return true;
  }

  if (op == "notice") {
    impl_->EmitEvent({
        {"event", "download_notice"},
        {"ok", msg.value("ok", false)},
        {"error", msg.value("error", "")},
        {"transferId", msg.value("transfer_id", "")},
    });
    return true;
  }

  if (op != "reply") {
    nlohmann::json reject = {
        {"id", wire_id},
        {"op", "reply"},
        {"ok", false},
        {"error", "unsupported"},
    };
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->SendPacketLocked(std::move(reject));
    return true;
  }

  nlohmann::json completed_event;
  {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    auto wit = impl_->wire_waiters.find(wire_id);
    if (wit == impl_->wire_waiters.end()) return false;
    const Impl::WireWaiter waiter = wit->second;
    impl_->wire_waiters.erase(wit);

    if (waiter.kind == Impl::WireWaiter::Kind::DownloadCopy) {
      completed_event = {
          {"event", "download_queued"},
          {"requestId", waiter.user_request_id},
          {"ok", msg.value("ok", false)},
          {"error", msg.value("error", "")},
      };
    } else {
      auto lit = impl_->listings.find(waiter.user_request_id);
      if (lit == impl_->listings.end() || lit->second.cancelled) {
        const std::string next_cur = msg.value("next", "");
        if (!next_cur.empty()) {
          impl_->SendPacketLocked(
              {{"id", impl_->next_id++}, {"op", "list_cancel"}, {"cursor", next_cur}});
        }
        return true;
      }
      auto& pl = lit->second;
      if (!msg.value("ok", false)) {
        completed_event = {
            {"event", "list_result"},
            {"requestId", pl.user_request_id},
            {"ok", false},
            {"path", pl.requested_path},
            {"error", msg.value("error", "directory_unavailable")},
        };
        impl_->listings.erase(lit);
      } else {
        pl.resolved_path = msg.value("path", pl.requested_path);
        pl.parent_path = msg.value("parent", "");
        const bool is_roots = (pl.resolved_path == "@roots" || pl.requested_path == "@roots");
        if (is_roots) {
          pl.parent_path.clear();
        } else if (pl.parent_path.empty() || pl.parent_path == pl.resolved_path) {
          pl.parent_path = "@roots";
        }
        const bool windows_sep =
            pl.resolved_path.find('\\') != std::string::npos ||
            (pl.resolved_path.size() >= 2 && std::isalpha(static_cast<unsigned char>(pl.resolved_path[0])) &&
             pl.resolved_path[1] == ':');
        const char sep = windows_sep ? '\\' : '/';
        if (msg.contains("entries") && msg["entries"].is_array()) {
          for (auto entry : msg["entries"]) {
            if (!entry.is_object()) continue;
            const std::string name = entry.value("name", "");
            std::string full_path = entry.value("path", "");
            if (full_path.empty() && !name.empty()) {
              if (pl.resolved_path.empty() || is_roots) {
                full_path = name;
              } else {
                const bool has_trailing_sep =
                    pl.resolved_path.back() == '/' || pl.resolved_path.back() == '\\';
                full_path = has_trailing_sep ? (pl.resolved_path + name)
                                             : (pl.resolved_path + sep + name);
              }
              entry["path"] = full_path;
            }
            const std::string raw_kind = entry.value("kind", "");
            const bool is_dir = entry.value("directory", false) || entry.value("is_dir", false) ||
                                raw_kind == "dir" || raw_kind == "directory" ||
                                raw_kind == "drive" || raw_kind == "root" || is_roots;
            entry["directory"] = is_dir;
            entry["is_dir"] = is_dir;
            if (raw_kind.empty()) {
              entry["kind"] = is_roots ? "drive" : (is_dir ? "dir" : "file");
            }
            pl.entries.push_back(std::move(entry));
          }
        }
        const std::string next_cursor = msg.value("next", "");
        if (!next_cursor.empty() && msg.value("truncated", false) && pl.entries.size() < 4096) {
          pl.active_cursor = next_cursor;
          impl_->RequestNextPageLocked(pl.user_request_id, pl.requested_path, next_cursor);
          return true;
        }
        completed_event = {
            {"event", "list_result"},
            {"requestId", pl.user_request_id},
            {"ok", true},
            {"path", pl.resolved_path},
            {"parent", pl.parent_path},
            {"entries", std::move(pl.entries)},
        };
        impl_->listings.erase(lit);
      }
    }
  }

  if (!completed_event.is_null()) {
    impl_->EmitEvent(completed_event);
  }
  return true;
}

}  // namespace crossdesk::uu
