#include "desktop_automation.h"
#include <remote_action.h>

#import <AppKit/AppKit.h>
#include <ApplicationServices/ApplicationServices.h>
#include <unistd.h>
#include <cmath>
#include <deque>
#include <future>
#include <memory>
#include <optional>
#include <stdexcept>

#ifndef kAXEditableAncestorAttribute
#define kAXEditableAncestorAttribute CFSTR("AXEditableAncestor")
#endif
#ifndef kAXDOMClassListAttribute
#define kAXDOMClassListAttribute CFSTR("AXDOMClassList")
#endif

namespace crossdesk {
namespace {
using nlohmann::json;
using Element = std::shared_ptr<const __AXUIElement>;
Element Own(AXUIElementRef element) { return Element(element, [](auto value) { if (value) CFRelease(value); }); }
CFTypeRef Attribute(AXUIElementRef element, CFStringRef name) {
  CFTypeRef value = nullptr;
  AXUIElementCopyAttributeValue(element, name, &value);
  return value;
}
std::string String(CFTypeRef value) {
  if (!value || CFGetTypeID(value) != CFStringGetTypeID()) return {};
  char bytes[2048]{};
  CFIndex used = 0;
  const auto count = CFStringGetBytes(static_cast<CFStringRef>(value),
      CFRangeMake(0, std::min<CFIndex>(CFStringGetLength(static_cast<CFStringRef>(value)), 256)),
      kCFStringEncodingUTF8, 0, false, reinterpret_cast<UInt8*>(bytes), sizeof(bytes) - 1, &used);
  (void)count;
  return DesktopText(std::string(bytes, size_t(used)));
}
std::string Text(AXUIElementRef element, CFStringRef name) {
  const auto value = Attribute(element, name);
  auto result = String(value);
  if (value) CFRelease(value);
  return result;
}
void Accessible() { if (!AXIsProcessTrusted()) throw std::runtime_error("ACCESSIBILITY_PERMISSION_REQUIRED"); }
json Perform(Element element, const std::string& operation, const std::string& value) {
  Accessible();
  if (Text(element.get(), kAXSubroleAttribute) == "AXSecureTextField") throw std::runtime_error("SECURE_ELEMENT");
  AXError error = kAXErrorActionUnsupported;
  if (operation == "press") error = AXUIElementPerformAction(element.get(), kAXPressAction);
  else if (operation == "activate") {
    pid_t pid = 0;
    AXUIElementGetPid(element.get(), &pid);
    [[NSRunningApplication runningApplicationWithProcessIdentifier:pid] activateWithOptions:0];
    error = AXUIElementPerformAction(element.get(), kAXRaiseAction);
  } else if (operation == "focus") error = AXUIElementSetAttributeValue(element.get(), kAXFocusedAttribute, kCFBooleanTrue);
  else if (operation == "set_value") {
    const auto text = CFStringCreateWithBytes(nullptr, reinterpret_cast<const UInt8*>(value.data()), value.size(), kCFStringEncodingUTF8, false);
    if (!text) throw std::invalid_argument("INVALID_ARGUMENT");
    error = AXUIElementSetAttributeValue(element.get(), kAXValueAttribute, text);
    CFRelease(text);
  }
  if (error != kAXErrorSuccess) throw std::runtime_error(error == kAXErrorInvalidUIElement ? "STALE_ELEMENT" : "UI_ACTION_FAILED");
  return {{"accepted", true}};
}
DesktopSnapshot Tree(Element root, int limit, int depth) {
  Accessible();
  struct Entry { Element element; int depth, parent; };
  std::deque<Entry> queue{{root, 0, -1}};
  DesktopSnapshot result;
  const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(1200);
  while (!queue.empty() && int(result.items.size()) < limit && std::chrono::steady_clock::now() < deadline) {
    auto entry = std::move(queue.front()); queue.pop_front();
    const auto element = entry.element.get();
    AXUIElementSetMessagingTimeout(element, .1f);
    const auto role = Text(element, kAXRoleAttribute);
    if (role.empty()) continue;
    const bool secure = Text(element, kAXSubroleAttribute) == "AXSecureTextField";
    json data{{"role", role}, {"name", Text(element, kAXTitleAttribute)}, {"parent", entry.parent}, {"secure", secure}};
    if (!secure) data["value"] = Text(element, kAXValueAttribute);
    CGPoint point{}; CGSize size{};
    auto position = Attribute(element, kAXPositionAttribute), extent = Attribute(element, kAXSizeAttribute);
    if (position && extent && CFGetTypeID(position) == AXValueGetTypeID() && CFGetTypeID(extent) == AXValueGetTypeID() &&
        AXValueGetValue(static_cast<AXValueRef>(position), kAXValueTypeCGPoint, &point) &&
        AXValueGetValue(static_cast<AXValueRef>(extent), kAXValueTypeCGSize, &size))
      data["bounds"] = {{"x", point.x}, {"y", point.y}, {"width", size.width}, {"height", size.height}};
    if (position) CFRelease(position);
    if (extent) CFRelease(extent);
    const int index = int(result.items.size());
    result.items.push_back({data,
      [element = entry.element](const auto& operation, const auto& value) { return Perform(element, operation, value); },
      [element = entry.element](int max, int levels) { return Tree(element, max, levels); }});
    CFIndex count = 0;
    if (AXUIElementGetAttributeValueCount(element, kAXChildrenAttribute, &count) != kAXErrorSuccess || count <= 0) continue;
    if (entry.depth >= depth) { result.truncated = true; continue; }
    const auto available = std::max(0, limit - int(result.items.size()) - int(queue.size()));
    if (count > available) result.truncated = true;
    CFArrayRef children = nullptr;
    if (available && AXUIElementCopyAttributeValues(element, kAXChildrenAttribute, 0, std::min<CFIndex>(count, available), &children) == kAXErrorSuccess) {
      for (CFIndex index = 0; index < CFArrayGetCount(children); ++index) {
        const auto child = static_cast<AXUIElementRef>(CFArrayGetValueAtIndex(children, index));
        if (CFGetTypeID(child) == AXUIElementGetTypeID()) {
          CFRetain(child); queue.push_back({Own(child), entry.depth + 1, int(result.items.size()) - 1});
        }
      }
      CFRelease(children);
    }
  }
  result.truncated |= !queue.empty();
  return result;
}

bool GetElementRectMac(AXUIElementRef element, CGRect& out, bool allow_empty = false) {
  if (!element) return false;
  CGPoint point{};
  CGSize size{};
  auto origin = Attribute(element, kAXPositionAttribute);
  auto extent = Attribute(element, kAXSizeAttribute);
  const bool valid = origin && extent && CFGetTypeID(origin) == AXValueGetTypeID() &&
      CFGetTypeID(extent) == AXValueGetTypeID() &&
      AXValueGetValue(static_cast<AXValueRef>(origin), kAXValueTypeCGPoint, &point) &&
      AXValueGetValue(static_cast<AXValueRef>(extent), kAXValueTypeCGSize, &size);
  if (origin) CFRelease(origin);
  if (extent) CFRelease(extent);
  if (!valid) return false;
  if (!allow_empty && (size.width <= 0 || size.height <= 0)) return false;
  out = CGRect{point, size};
  return true;
}

bool IsNonInputChromeMac(AXUIElementRef element) {
  if (!element) return false;
  const auto role = Text(element, kAXRoleAttribute);
  const auto subrole = Text(element, kAXSubroleAttribute);
  if (subrole == "AXCloseButton" || subrole == "AXMinimizeButton" ||
      subrole == "AXZoomButton" || subrole == "AXFullScreenButton" ||
      subrole == "AXToolbarButton" || subrole == "AXTabButton" ||
      subrole == "AXSortButton") {
    return true;
  }
  return role == "AXButton" || role == "AXCheckBox" || role == "AXRadioButton" ||
         role == "AXPopUpButton" || role == "AXMenuButton" || role == "AXMenu" ||
         role == "AXMenuItem" || role == "AXMenuBar" || role == "AXMenuBarItem" ||
         role == "AXTab" || role == "AXToolbar" || role == "AXScrollBar" ||
         role == "AXValueIndicator" || role == "AXSplitter" ||
         role == "AXDisclosureTriangle" || role == "AXLink" ||
         role == "AXSlider" || role == "AXColorWell" ||
         role == "AXBusyIndicator" || role == "AXProgressIndicator" ||
         role == "AXRelevanceIndicator";
}

std::optional<TextFocusState> HitTestGuardMac(AXUIElementRef app, int x, int y) {
  AXUIElementRef hit_raw = nullptr;
  if (AXUIElementCopyElementAtPosition(app, float(x), float(y), &hit_raw) != kAXErrorSuccess || !hit_raw)
    return std::nullopt;
  auto hit = Own(hit_raw);
  AXUIElementSetMessagingTimeout(hit.get(), .08f);
  if (Text(hit.get(), kAXSubroleAttribute) == "AXSecureTextField") return TextFocusState::secure;
  if (IsNonInputChromeMac(hit.get())) return TextFocusState::not_editable;
  return std::nullopt;
}

bool HasTerminalHintMac(AXUIElementRef element) {
  if (!element) return false;
  if (IsEmbeddedTerminalHint(Text(element, kAXDescriptionAttribute)) ||
      IsEmbeddedTerminalHint(Text(element, kAXTitleAttribute)) ||
      IsEmbeddedTerminalHint(Text(element, kAXRoleDescriptionAttribute))) {
    return true;
  }
  auto classes = Attribute(element, kAXDOMClassListAttribute);
  if (!classes) return false;
  bool matched = false;
  if (CFGetTypeID(classes) == CFArrayGetTypeID()) {
    const auto array = static_cast<CFArrayRef>(classes);
    const CFIndex count = std::min<CFIndex>(CFArrayGetCount(array), 16);
    for (CFIndex i = 0; i < count; ++i) {
      if (IsEmbeddedTerminalHint(String(CFArrayGetValueAtIndex(array, i)))) {
        matched = true;
        break;
      }
    }
  } else if (CFGetTypeID(classes) == CFStringGetTypeID()) {
    matched = IsEmbeddedTerminalHint(String(classes));
  }
  CFRelease(classes);
  return matched;
}

bool IsEmbeddedTerminalTapMac(AXUIElementRef app, AXUIElementRef focus, int x, int y) {
  if (!HasTerminalHintMac(focus)) return false;
  if (HitTestGuardMac(app, x, y).has_value()) return false;
  Element current;
  auto parent = Own(static_cast<AXUIElementRef>(Attribute(focus, kAXParentAttribute)));
  for (int depth = 0; depth < 4 && parent; ++depth) {
    AXUIElementSetMessagingTimeout(parent.get(), .08f);
    const auto role = Text(parent.get(), kAXRoleAttribute);
    if (role == "AXWindow" || role == "AXApplication" || role == "AXWebArea" ||
        role == "AXSplitGroup" || role == "AXMenuBar") {
      break;
    }
    CGRect rect{};
    if (GetElementRectMac(parent.get(), rect) && rect.size.width >= 120 && rect.size.height >= 60 &&
        CGRectContainsPoint(rect, CGPointMake(x, y))) {
      return true;
    }
    current = std::move(parent);
    parent = Own(static_cast<AXUIElementRef>(Attribute(current.get(), kAXParentAttribute)));
  }
  return false;
}

TextFocusState TerminalAppTextFocusMac(AXUIElementRef app, AXUIElementRef focus, int x, int y) {
  if (const auto guarded = HitTestGuardMac(app, x, y)) return *guarded;
  auto window = Own(static_cast<AXUIElementRef>(Attribute(app, kAXFocusedWindowAttribute)));
  if (!window) window = Own(static_cast<AXUIElementRef>(Attribute(app, kAXMainWindowAttribute)));
  if (!window && focus) window = Own(static_cast<AXUIElementRef>(Attribute(focus, kAXWindowAttribute)));
  if (!window) return TextFocusState::unknown;
  AXUIElementSetMessagingTimeout(window.get(), .08f);
  const auto subrole = Text(window.get(), kAXSubroleAttribute);
  if (subrole == "AXDialog" || subrole == "AXSystemDialog" || subrole == "AXFloatingWindow")
    return TextFocusState::not_editable;
  CGRect rect{};
  if (!GetElementRectMac(window.get(), rect)) return TextFocusState::unknown;
  const int left = int(std::floor(rect.origin.x));
  const int top = int(std::floor(rect.origin.y));
  const int right = int(std::ceil(rect.origin.x + rect.size.width));
  const int bottom = int(std::ceil(rect.origin.y + rect.size.height));
  return IsPointInTerminalContentRect(x, y, left, top, right, bottom, 1.0f)
             ? TextFocusState::editable
             : TextFocusState::not_editable;
}

TextFocusState ApplicationTextFocus(pid_t pid, int x, int y) {
  NSRunningApplication* running = [NSRunningApplication runningApplicationWithProcessIdentifier:pid];
  const std::string bundle_id = running && running.bundleIdentifier ? running.bundleIdentifier.UTF8String : "";
  const std::string exec_name =
      running && running.executableURL && running.executableURL.lastPathComponent
          ? running.executableURL.lastPathComponent.UTF8String
          : "";
  const bool is_terminal_app = IsKnownTerminalApp(bundle_id) || IsKnownTerminalApp(exec_name);

  auto app = Own(AXUIElementCreateApplication(pid));
  if (!app) return TextFocusState::unknown;
  AXUIElementSetMessagingTimeout(app.get(), .08f);
  // Chromium starts exposing its accessibility tree when the application
  // role is queried. The worker retries if focus is still unavailable.
  if (auto app_role = Attribute(app.get(), kAXRoleAttribute)) CFRelease(app_role);
  auto focus = Own(static_cast<AXUIElementRef>(Attribute(app.get(), kAXFocusedUIElementAttribute)));
  if (!focus) return is_terminal_app ? TerminalAppTextFocusMac(app.get(), nullptr, x, y) : TextFocusState::unknown;
  AXUIElementSetMessagingTimeout(focus.get(), .08f);
  const auto role = Text(focus.get(), kAXRoleAttribute);
  if (role.empty())
    return is_terminal_app ? TerminalAppTextFocusMac(app.get(), focus.get(), x, y) : TextFocusState::unknown;
  if (Text(focus.get(), kAXSubroleAttribute) == "AXSecureTextField") return TextFocusState::secure;
  // Canvas and custom views may take keyboard focus without a text role.
  const bool custom = role == "AXImage" || role == "AXGroup" || role == "AXWebArea" || role == "AXUnknown";
  const bool standard_text = role == "AXTextField" || role == "AXTextArea" ||
                             role == "AXComboBox" || role == "AXSearchField";
  if (role == "AXIncrementor") {
    // Numeric text fields and standalone steppers share this role.
    auto editor = Own(static_cast<AXUIElementRef>(Attribute(focus.get(), kAXEditableAncestorAttribute)));
    if (!editor || !CFEqual(editor.get(), focus.get()))
      return is_terminal_app ? TerminalAppTextFocusMac(app.get(), focus.get(), x, y) : TextFocusState::not_editable;
  } else if (!standard_text && !custom) {
    return is_terminal_app ? TerminalAppTextFocusMac(app.get(), focus.get(), x, y) : TextFocusState::not_editable;
  }

  CGRect focus_rect{};
  const bool valid = GetElementRectMac(focus.get(), focus_rect, true);
  if (!valid)
    return is_terminal_app ? TerminalAppTextFocusMac(app.get(), focus.get(), x, y) : TextFocusState::unknown;
  if (auto enabled = Attribute(focus.get(), kAXEnabledAttribute)) {
    const bool disabled = CFEqual(enabled, kCFBooleanFalse);
    CFRelease(enabled);
    if (disabled)
      return is_terminal_app ? TerminalAppTextFocusMac(app.get(), focus.get(), x, y) : TextFocusState::not_editable;
  }
  const bool inside_focus = CGRectContainsPoint(focus_rect, CGPointMake(x, y));
  if (custom) {
    if (is_terminal_app) return TerminalAppTextFocusMac(app.get(), focus.get(), x, y);
    return inside_focus ? TextFocusState::unknown : TextFocusState::not_editable;
  }

  Boolean writable = false;
  const bool writable_known =
      AXUIElementIsAttributeSettable(focus.get(), kAXValueAttribute, &writable) == kAXErrorSuccess;
  if (!inside_focus) {
    if (standard_text && (!writable_known || writable) && IsEmbeddedTerminalTapMac(app.get(), focus.get(), x, y))
      return TextFocusState::editable;
    return is_terminal_app ? TerminalAppTextFocusMac(app.get(), focus.get(), x, y) : TextFocusState::not_editable;
  }
  if (!writable_known)
    return is_terminal_app ? TerminalAppTextFocusMac(app.get(), focus.get(), x, y) : TextFocusState::unknown;
  if (writable) return TextFocusState::editable;
  return is_terminal_app ? TerminalAppTextFocusMac(app.get(), focus.get(), x, y) : TextFocusState::not_editable;
}
} // namespace

bool SupportsTextFocus() { return AXIsProcessTrusted(); }

float TextFocusDisplayScale(int, int) {
  // CGDisplayBounds already uses points. Frame size accounts for Retina.
  return 1.0f;
}

TextFocusState QueryTextFocus(int x, int y) {
  @autoreleasepool {
    if (!AXIsProcessTrusted()) return TextFocusState::unknown;
    // Even asking system-wide AX for the focused app can synchronously enter
    // our own Slint accessibility tree on the caller's thread. Pin the PID first.
    const pid_t pid = NSWorkspace.sharedWorkspace.frontmostApplication.processIdentifier;
    if (pid <= 0) return TextFocusState::unknown;
    if (pid != getpid() || NSThread.isMainThread) return ApplicationTextFocus(pid, x, y);

    // The main thread joins the focus worker at shutdown. Bound the wait and
    // let a delayed block expire without touching the window or worker state.
    using Clock = std::chrono::steady_clock;
    const auto deadline = Clock::now() + std::chrono::milliseconds(80);
    auto task = std::make_shared<std::packaged_task<TextFocusState()>>([=] {
      if (Clock::now() >= deadline || NSWorkspace.sharedWorkspace.frontmostApplication.processIdentifier != pid)
        return TextFocusState::unknown;
      return ApplicationTextFocus(pid, x, y);
    });
    auto result = task->get_future();
    dispatch_async(dispatch_get_main_queue(), ^{ (*task)(); });
    if (result.wait_until(deadline) != std::future_status::ready) return TextFocusState::unknown;
    return result.get();
  }
}

nlohmann::json DesktopCapabilities() {
  return {{"available", true}, {"backend", "macos-ax"}, {"accessibility_permission", bool(AXIsProcessTrusted())},
    {"windows", bool(AXIsProcessTrusted())}, {"tree", bool(AXIsProcessTrusted())}, {"launch", true}, {"open_url", true}};
}
DesktopSnapshot DesktopTree(int pid, int limit, int depth) {
  @autoreleasepool {
    if (!pid) pid = NSWorkspace.sharedWorkspace.frontmostApplication.processIdentifier;
    if (pid <= 0) throw std::runtime_error("APPLICATION_UNAVAILABLE");
    return Tree(Own(AXUIElementCreateApplication(pid)), limit, depth);
  }
}
DesktopSnapshot DesktopWindows() {
  @autoreleasepool {
    DesktopSnapshot result;
    const auto front = NSWorkspace.sharedWorkspace.frontmostApplication.processIdentifier;
    // AX window references provide exact activation targets when permission is present.
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(1200);
    Accessible();
    for (NSRunningApplication* app in NSWorkspace.sharedWorkspace.runningApplications) {
      if (std::chrono::steady_clock::now() >= deadline) { result.truncated = true; break; }
      if (app.activationPolicy != NSApplicationActivationPolicyRegular) continue;
      auto application = Own(AXUIElementCreateApplication(app.processIdentifier));
      AXUIElementSetMessagingTimeout(application.get(), .1f);
      const auto raw = Attribute(application.get(), kAXWindowsAttribute);
      if (raw && CFGetTypeID(raw) == CFArrayGetTypeID()) {
        const auto windows = static_cast<CFArrayRef>(raw);
        for (CFIndex index = 0; index < CFArrayGetCount(windows) && result.items.size() < 128; ++index) {
          if (std::chrono::steady_clock::now() >= deadline) { result.truncated = true; break; }
          const auto window = static_cast<AXUIElementRef>(CFArrayGetValueAtIndex(windows, index));
          if (CFGetTypeID(window) != AXUIElementGetTypeID()) continue;
          CFRetain(window); const auto element = Own(window);
          const auto main = Attribute(window, kAXMainAttribute);
          const bool foreground = app.processIdentifier == front && main == kCFBooleanTrue;
          if (main) CFRelease(main);
          result.items.push_back({{{"role", "window"}, {"name", Text(window, kAXTitleAttribute)},
              {"application", DesktopText(app.localizedName.UTF8String ?: "")}, {"pid", app.processIdentifier}, {"foreground", foreground}, {"foreground_application", app.processIdentifier == front}},
            [element](const auto& operation, const auto& value) { return Perform(element, operation, value); },
            [element](int max, int levels) { return Tree(element, max, levels); }});
        }
      }
      if (raw) CFRelease(raw);
      if (result.items.size() >= 128) { result.truncated = true; break; }
    }
    if (!AXIsProcessTrusted()) throw std::runtime_error("ACCESSIBILITY_PERMISSION_REQUIRED");
    return result;
  }
}
nlohmann::json DesktopLaunch(const std::string& application) {
  @autoreleasepool {
    NSString* value = [NSString stringWithUTF8String:application.c_str()];
    NSURL* url = [value hasPrefix:@"/"] ? [NSURL fileURLWithPath:value] :
        [NSWorkspace.sharedWorkspace URLForApplicationWithBundleIdentifier:value];
    if (!url || ![url.path.pathExtension.lowercaseString isEqualToString:@"app"])
      throw std::runtime_error("APPLICATION_UNAVAILABLE");
    [NSWorkspace.sharedWorkspace openApplicationAtURL:url configuration:NSWorkspaceOpenConfiguration.configuration completionHandler:nil];
    return {{"accepted", true}, {"state", "requested"}};
  }
}
nlohmann::json DesktopOpenUrl(const std::string& value) {
  @autoreleasepool {
    NSURL* url = [NSURL URLWithString:[NSString stringWithUTF8String:value.c_str()]];
    if (!url || ![NSWorkspace.sharedWorkspace openURL:url]) throw std::runtime_error("UI_ACTION_FAILED");
    return {{"accepted", true}};
  }
}
} // namespace crossdesk
