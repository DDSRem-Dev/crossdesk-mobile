#include "desktop_automation.h"
#include <remote_action.h>

#include <Windows.h>
#include "windows_thread_dpi.h"
#include "service/interactive_desktop.h"
#include <UIAutomation.h>
#include <shellapi.h>
#include <wrl/client.h>
#include <algorithm>
#include <cmath>
#include <deque>
#include <iterator>
#include <memory>
#include <optional>
#include <stdexcept>

namespace crossdesk {
namespace {
using nlohmann::json;
using Microsoft::WRL::ComPtr;
using Bstr = std::unique_ptr<OLECHAR, decltype(&SysFreeString)>;
std::string Utf8(BSTR value) {
  if (!value) return {};
  const int length = std::min<int>(int(SysStringLen(value)), 256);
  const int size = WideCharToMultiByte(CP_UTF8, 0, value, length, nullptr, 0, nullptr, nullptr);
  std::string text(size > 0 ? size : 0, '\0');
  if (size) WideCharToMultiByte(CP_UTF8, 0, value, length, text.data(), size, nullptr, nullptr);
  SysFreeString(value);
  return DesktopText(std::move(text));
}
std::wstring Wide(const std::string& value) {
  const int size = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, value.data(), int(value.size()), nullptr, 0);
  if (!size && !value.empty()) throw std::invalid_argument("INVALID_ARGUMENT");
  std::wstring text(size, L'\0');
  if (size) MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, value.data(), int(value.size()), text.data(), size);
  return text;
}
ComPtr<IUIAutomation> Automation(DWORD apartment_type = COINIT_APARTMENTTHREADED) {
  struct Apartment {
    HRESULT result;
    explicit Apartment(DWORD type) : result(CoInitializeEx(nullptr, type)) {}
    ~Apartment() { if (SUCCEEDED(result)) CoUninitialize(); }
  };
  static thread_local Apartment apartment(apartment_type);
  ComPtr<IUIAutomation> automation;
  if (FAILED(CoCreateInstance(__uuidof(CUIAutomation8), nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&automation))) &&
      FAILED(CoCreateInstance(__uuidof(CUIAutomation), nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&automation))))
    throw std::runtime_error("UI_AUTOMATION_UNAVAILABLE");
  ComPtr<IUIAutomation2> timed;
  if (SUCCEEDED(automation.As(&timed))) {
    timed->put_ConnectionTimeout(200);
    timed->put_TransactionTimeout(200);
  }
  return automation;
}
json Perform(ComPtr<IUIAutomationElement> element, const std::string& operation, const std::string& value) {
  BOOL secure = TRUE;
  if (FAILED(element->get_CurrentIsPassword(&secure))) throw std::runtime_error("STALE_ELEMENT");
  if (secure) throw std::runtime_error("SECURE_ELEMENT");
  HRESULT result = E_NOTIMPL;
  if (operation == "focus" || operation == "activate") result = element->SetFocus();
  else if (operation == "press") {
    ComPtr<IUIAutomationInvokePattern> invoke;
    if (SUCCEEDED(element->GetCurrentPatternAs(UIA_InvokePatternId, IID_PPV_ARGS(&invoke))) && invoke) result = invoke->Invoke();
    else {
      ComPtr<IUIAutomationSelectionItemPattern> select;
      if (SUCCEEDED(element->GetCurrentPatternAs(UIA_SelectionItemPatternId, IID_PPV_ARGS(&select))) && select) result = select->Select();
      else {
        ComPtr<IUIAutomationTogglePattern> toggle;
        if (SUCCEEDED(element->GetCurrentPatternAs(UIA_TogglePatternId, IID_PPV_ARGS(&toggle))) && toggle) result = toggle->Toggle();
      }
    }
  } else if (operation == "set_value") {
    ComPtr<IUIAutomationValuePattern> pattern;
    if (SUCCEEDED(element->GetCurrentPatternAs(UIA_ValuePatternId, IID_PPV_ARGS(&pattern))) && pattern) {
      const auto text = Wide(value);
      Bstr automation_value(
          SysAllocStringLen(text.data(), static_cast<UINT>(text.size())),
          SysFreeString);
      if (!automation_value) throw std::runtime_error("UI_ACTION_FAILED");
      result = pattern->SetValue(automation_value.get());
    }
  }
  if (FAILED(result)) throw std::runtime_error(result == UIA_E_ELEMENTNOTAVAILABLE ? "STALE_ELEMENT" : "UI_ACTION_FAILED");
  return {{"accepted", true}};
}
DesktopSnapshot Tree(ComPtr<IUIAutomationElement> root, int limit, int depth) {
  auto automation = Automation();
  ComPtr<IUIAutomationTreeWalker> walker;
  if (FAILED(automation->get_ControlViewWalker(&walker))) throw std::runtime_error("UI_AUTOMATION_UNAVAILABLE");
  struct Entry { ComPtr<IUIAutomationElement> element; int depth, parent; };
  std::deque<Entry> queue{{root, 0, -1}};
  DesktopSnapshot result;
  const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(1200);
  while (!queue.empty() && int(result.items.size()) < limit && std::chrono::steady_clock::now() < deadline) {
    auto entry = std::move(queue.front()); queue.pop_front();
    auto element = entry.element;
    BOOL secure = TRUE, enabled = FALSE;
    if (FAILED(element->get_CurrentIsPassword(&secure))) continue;
    element->get_CurrentIsEnabled(&enabled);
    BSTR name = nullptr, role = nullptr;
    element->get_CurrentName(&name);
    element->get_CurrentLocalizedControlType(&role);
    RECT bounds{};
    element->get_CurrentBoundingRectangle(&bounds);
    if (secure) { SysFreeString(name); name = nullptr; }
    json data{{"name", Utf8(name)}, {"role", Utf8(role)},
      {"secure", bool(secure)}, {"enabled", bool(enabled)}, {"parent", entry.parent},
      {"bounds", {{"x", bounds.left}, {"y", bounds.top}, {"width", bounds.right - bounds.left}, {"height", bounds.bottom - bounds.top}}}};
    if (!secure) {
      ComPtr<IUIAutomationValuePattern> pattern;
      if (SUCCEEDED(element->GetCurrentPatternAs(UIA_ValuePatternId, IID_PPV_ARGS(&pattern))) && pattern) {
        BSTR value = nullptr;
        if (SUCCEEDED(pattern->get_CurrentValue(&value))) data["value"] = Utf8(value);
      }
    }
    const int parent = int(result.items.size());
    result.items.push_back({data,
      [element](const auto& operation, const auto& value) { return Perform(element, operation, value); },
      [element](int max, int levels) { return Tree(element, max, levels); }});
    ComPtr<IUIAutomationElement> child;
    walker->GetFirstChildElement(element.Get(), &child);
    if (entry.depth >= depth) { result.truncated |= bool(child); continue; }
    while (child && int(queue.size() + result.items.size()) < limit && std::chrono::steady_clock::now() < deadline) {
      queue.push_back({child, entry.depth + 1, parent});
      ComPtr<IUIAutomationElement> next;
      walker->GetNextSiblingElement(child.Get(), &next);
      child = std::move(next);
    }
    result.truncated |= bool(child);
  }
  result.truncated |= !queue.empty();
  return result;
}
DesktopSnapshot WindowTree(HWND window, int limit, int depth) {
  ComPtr<IUIAutomationElement> root;
  if (!IsWindow(window) || FAILED(Automation()->ElementFromHandle(window, &root)) || !root)
    throw std::runtime_error("STALE_ELEMENT");
  return Tree(root, limit, depth);
}
std::string ProcessPathFromPid(DWORD pid) {
  if (!pid) return {};
  HANDLE process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
  if (!process) return {};
  wchar_t path[1024]{};
  DWORD size = DWORD(std::size(path));
  std::string result;
  if (QueryFullProcessImageNameW(process, 0, path, &size) && size > 0) {
    const int utf8_len = WideCharToMultiByte(CP_UTF8, 0, path, int(size), nullptr, 0, nullptr, nullptr);
    if (utf8_len > 0) {
      result.resize(size_t(utf8_len));
      WideCharToMultiByte(CP_UTF8, 0, path, int(size), result.data(), utf8_len, nullptr, nullptr);
    }
  }
  CloseHandle(process);
  return result;
}

bool IsTerminalWindowClassWin(HWND hwnd) {
  if (!hwnd) return false;
  wchar_t cls[128]{};
  if (GetClassNameW(hwnd, cls, int(std::size(cls))) <= 0) return false;
  return _wcsicmp(cls, L"ConsoleWindowClass") == 0 ||
         _wcsicmp(cls, L"CASCADIA_HOSTING_WINDOW_CLASS") == 0 ||
         _wcsicmp(cls, L"mintty") == 0 ||
         _wcsicmp(cls, L"VirtualConsoleClass") == 0 ||
         _wcsicmp(cls, L"VirtualConsoleClassGhost") == 0 ||
         _wcsicmp(cls, L"PuTTY") == 0 ||
         _wcsicmp(cls, L"KiTTY") == 0;
}

bool IsDialogWindowWin(HWND hwnd) {
  if (!hwnd) return false;
  wchar_t cls[64]{};
  if (GetClassNameW(hwnd, cls, int(std::size(cls))) > 0 && _wcsicmp(cls, L"#32770") == 0) return true;
  return (GetWindowLongW(hwnd, GWL_STYLE) & DS_MODALFRAME) != 0;
}

bool IsNonInputChromeWin(CONTROLTYPEID type) {
  switch (type) {
    case UIA_ButtonControlTypeId:
    case UIA_TabItemControlTypeId:
    case UIA_MenuItemControlTypeId:
    case UIA_MenuBarControlTypeId:
    case UIA_MenuControlTypeId:
    case UIA_TitleBarControlTypeId:
    case UIA_ScrollBarControlTypeId:
    case UIA_ThumbControlTypeId:
    case UIA_CheckBoxControlTypeId:
    case UIA_RadioButtonControlTypeId:
    case UIA_ToolBarControlTypeId:
    case UIA_HyperlinkControlTypeId:
    case UIA_SplitButtonControlTypeId:
    case UIA_SliderControlTypeId:
    case UIA_HeaderItemControlTypeId:
    case UIA_HeaderControlTypeId:
      return true;
    default:
      return false;
  }
}

std::optional<TextFocusState> HitTestGuardWin(IUIAutomation* automation, int x, int y) {
  if (!automation) return std::nullopt;
  ComPtr<IUIAutomationElement> hit;
  if (FAILED(automation->ElementFromPoint(POINT{x, y}, &hit)) || !hit) return std::nullopt;
  BOOL password = FALSE;
  if (SUCCEEDED(hit->get_CurrentIsPassword(&password)) && password) return TextFocusState::secure;
  CONTROLTYPEID type = 0;
  if (SUCCEEDED(hit->get_CurrentControlType(&type)) && IsNonInputChromeWin(type))
    return TextFocusState::not_editable;
  return std::nullopt;
}

bool HasTerminalHintWin(IUIAutomationElement* element) {
  if (!element) return false;
  BSTR name = nullptr, cls = nullptr, auto_id = nullptr;
  const std::string name_s = SUCCEEDED(element->get_CurrentName(&name)) ? Utf8(name) : std::string{};
  const std::string cls_s = SUCCEEDED(element->get_CurrentClassName(&cls)) ? Utf8(cls) : std::string{};
  const std::string id_s = SUCCEEDED(element->get_CurrentAutomationId(&auto_id)) ? Utf8(auto_id) : std::string{};
  return IsEmbeddedTerminalHint(name_s) || IsEmbeddedTerminalHint(cls_s) || IsEmbeddedTerminalHint(id_s);
}

bool IsEmbeddedTerminalTapWin(IUIAutomation* automation, IUIAutomationElement* element, int x, int y) {
  if (!automation || !HasTerminalHintWin(element)) return false;
  if (HitTestGuardWin(automation, x, y).has_value()) return false;
  ComPtr<IUIAutomationTreeWalker> walker;
  if (FAILED(automation->get_ControlViewWalker(&walker)) || !walker) return false;
  ComPtr<IUIAutomationElement> current = element;
  for (int depth = 0; depth < 4; ++depth) {
    ComPtr<IUIAutomationElement> parent;
    if (FAILED(walker->GetParentElement(current.Get(), &parent)) || !parent) break;
    CONTROLTYPEID type = 0;
    if (FAILED(parent->get_CurrentControlType(&type)) || type == UIA_WindowControlTypeId) break;
    if (type == UIA_GroupControlTypeId || type == UIA_PaneControlTypeId ||
        type == UIA_CustomControlTypeId || type == UIA_DocumentControlTypeId) {
      RECT rect{};
      if (SUCCEEDED(parent->get_CurrentBoundingRectangle(&rect)) &&
          (rect.right - rect.left) >= 120 && (rect.bottom - rect.top) >= 60 &&
          PtInRect(&rect, POINT{x, y})) {
        return true;
      }
    }
    current = std::move(parent);
  }
  return false;
}

TextFocusState TerminalAppTextFocusWin(IUIAutomation* automation, HWND fg, int x, int y) {
  ScopedWindowsPhysicalCoordinates physical;
  if (!fg || !IsWindowVisible(fg) || !IsWindowEnabled(fg) || IsIconic(fg) || IsDialogWindowWin(fg))
    return TextFocusState::not_editable;
  HWND under = WindowFromPoint(POINT{x, y});
  if (!under || GetAncestor(under, GA_ROOT) != fg) return TextFocusState::not_editable;
  if (const auto guarded = HitTestGuardWin(automation, x, y)) return *guarded;

  RECT win_rect{};
  if (!GetWindowRect(fg, &win_rect) || IsRectEmpty(&win_rect)) return TextFocusState::unknown;
  const float scale = WindowsDisplayScaleAt({x, y});
  if (!IsPointInTerminalContentRect(x, y, win_rect.left, win_rect.top, win_rect.right, win_rect.bottom, scale))
    return TextFocusState::not_editable;

  RECT client{};
  if (GetClientRect(fg, &client) && !IsRectEmpty(&client)) {
    POINT tl{client.left, client.top};
    POINT br{client.right, client.bottom};
    if (ClientToScreen(fg, &tl) && ClientToScreen(fg, &br)) {
      RECT client_screen{tl.x, tl.y, br.x, br.y};
      if (!PtInRect(&client_screen, POINT{x, y})) return TextFocusState::not_editable;
    }
  }
  return TextFocusState::editable;
}
} // namespace
bool SupportsTextFocus() { return true; }

float TextFocusDisplayScale(int x, int y) {
  return WindowsDisplayScaleAt({x, y});
}

TextFocusState QueryTextFocus(int x, int y) {
  if (!IsCurrentSessionUserDesktopActive()) return TextFocusState::not_editable;
  const auto automation = Automation(COINIT_MULTITHREADED);
  HWND fg = GetForegroundWindow();
  DWORD fg_pid = 0;
  if (fg) GetWindowThreadProcessId(fg, &fg_pid);
  bool is_terminal_app =
      (fg && IsTerminalWindowClassWin(fg)) || IsKnownTerminalApp(ProcessPathFromPid(fg_pid));

  ComPtr<IUIAutomationElement> element;
  if (FAILED(automation->GetFocusedElement(&element)) || !element)
    return is_terminal_app ? TerminalAppTextFocusWin(automation.Get(), fg, x, y) : TextFocusState::unknown;
  int elem_pid = 0;
  if (!is_terminal_app && SUCCEEDED(element->get_CurrentProcessId(&elem_pid)) && elem_pid > 0)
    is_terminal_app = IsKnownTerminalApp(ProcessPathFromPid(DWORD(elem_pid)));

  const auto terminal_fallback = [&](TextFocusState fallback) {
    return is_terminal_app ? TerminalAppTextFocusWin(automation.Get(), fg, x, y) : fallback;
  };

  BOOL password, enabled, focused;
  CONTROLTYPEID type;
  RECT bounds{};
  if (FAILED(element->get_CurrentIsPassword(&password))) return terminal_fallback(TextFocusState::not_editable);
  if (password) return TextFocusState::secure;
  if (FAILED(element->get_CurrentHasKeyboardFocus(&focused)) || !focused ||
      FAILED(element->get_CurrentIsEnabled(&enabled)) || !enabled ||
      FAILED(element->get_CurrentControlType(&type)) ||
      FAILED(element->get_CurrentBoundingRectangle(&bounds)))
    return terminal_fallback(TextFocusState::not_editable);

  const bool inside_bounds = !IsRectEmpty(&bounds) && PtInRect(&bounds, POINT{x, y});
  if (type == UIA_ImageControlTypeId || type == UIA_CustomControlTypeId || type == UIA_PaneControlTypeId) {
    if (is_terminal_app) return TerminalAppTextFocusWin(automation.Get(), fg, x, y);
    return inside_bounds ? TextFocusState::unknown : TextFocusState::not_editable;
  }
  // Chromium exposes contenteditable regions as groups and numeric fields as
  // spinners. A stepper can have a writable value without accepting text.
  const bool require_text = type == UIA_GroupControlTypeId || type == UIA_SpinnerControlTypeId;
  if (type != UIA_EditControlTypeId && type != UIA_DocumentControlTypeId &&
      type != UIA_ComboBoxControlTypeId && !require_text)
    return terminal_fallback(TextFocusState::not_editable);

  auto check_editable = [&]() -> TextFocusState {
    ComPtr<IUIAutomationValuePattern> value;
    BOOL read_only;
    if (SUCCEEDED(element->GetCurrentPatternAs(UIA_ValuePatternId, IID_PPV_ARGS(&value))) && value &&
        SUCCEEDED(value->get_CurrentIsReadOnly(&read_only))) {
      if (read_only) return TextFocusState::not_editable;
      if (!require_text) return TextFocusState::editable;
    }

    // Multiline editors may expose only TextPattern. TextPattern alone also
    // exists on selectable, read-only documents.
    ComPtr<IUIAutomationTextPattern> text;
    ComPtr<IUIAutomationTextRange> range;
    if (SUCCEEDED(element->GetCurrentPatternAs(UIA_TextPatternId, IID_PPV_ARGS(&text))) && text &&
        SUCCEEDED(text->get_DocumentRange(&range)) && range) {
      VARIANT attr{};
      const auto result = range->GetAttributeValue(UIA_IsReadOnlyAttributeId, &attr);
      const bool known = SUCCEEDED(result) && attr.vt == VT_BOOL;
      const bool writable = known && !attr.boolVal;
      VariantClear(&attr);
      if (known) return writable ? TextFocusState::editable : TextFocusState::not_editable;
    }
    return TextFocusState::unknown;
  };

  const auto state = check_editable();
  // Clicking a toolbar can leave the previous editor focused, except for
  // embedded xterm.js helper textareas whose bounds track only the cursor.
  if (!inside_bounds) {
    if ((type == UIA_EditControlTypeId || type == UIA_DocumentControlTypeId) &&
        state != TextFocusState::not_editable &&
        IsEmbeddedTerminalTapWin(automation.Get(), element.Get(), x, y)) {
      return TextFocusState::editable;
    }
    return terminal_fallback(TextFocusState::not_editable);
  }
  if (state == TextFocusState::editable) return TextFocusState::editable;
  return terminal_fallback(state);
}

nlohmann::json DesktopCapabilities() {
  return {{"available", true}, {"backend", "windows-uia"}, {"windows", true}, {"tree", true}, {"launch", true}, {"open_url", true}};
}
DesktopSnapshot DesktopWindows() {
  DesktopSnapshot result;
  EnumWindows([](HWND window, LPARAM context) -> BOOL {
    auto& result = *reinterpret_cast<DesktopSnapshot*>(context);
    if (!IsWindowVisible(window) || GetWindow(window, GW_OWNER)) return TRUE;
    wchar_t title[257]{};
    GetWindowTextW(window, title, 257);
    DWORD pid = 0;
    GetWindowThreadProcessId(window, &pid);
    const auto valid = [window, pid] {
      DWORD current = 0;
      GetWindowThreadProcessId(window, &current);
      if (!IsWindow(window) || current != pid) throw std::runtime_error("STALE_ELEMENT");
    };
    RECT bounds{}; GetWindowRect(window, &bounds);
    result.items.push_back({{{"name", Utf8(SysAllocString(title))}, {"role", "window"}, {"pid", pid},
        {"foreground", window == GetForegroundWindow()},
        {"bounds", {{"x", bounds.left}, {"y", bounds.top}, {"width", bounds.right - bounds.left}, {"height", bounds.bottom - bounds.top}}}},
      [window, valid](const std::string& operation, const std::string&) -> json {
        valid();
        if (operation != "activate" && operation != "focus") throw std::runtime_error("UNSUPPORTED_OPERATION");
        if (IsIconic(window)) ShowWindowAsync(window, SW_RESTORE);
        if (!SetForegroundWindow(window)) throw std::runtime_error("UI_ACTION_FAILED");
        return {{"accepted", true}};
      }, [window, valid](int limit, int depth) { valid(); return WindowTree(window, limit, depth); }});
    result.truncated = result.items.size() >= 128;
    return result.truncated ? FALSE : TRUE;
  }, reinterpret_cast<LPARAM>(&result));
  return result;
}
DesktopSnapshot DesktopTree(int pid, int limit, int depth) {
  HWND window = GetForegroundWindow();
  if (pid) {
    struct Search { DWORD pid; HWND window = nullptr; } search{DWORD(pid)};
    EnumWindows([](HWND candidate, LPARAM context) -> BOOL {
      auto& search = *reinterpret_cast<Search*>(context);
      DWORD current = 0; GetWindowThreadProcessId(candidate, &current);
      if (current == search.pid && IsWindowVisible(candidate) && !GetWindow(candidate, GW_OWNER)) {
        search.window = candidate; return FALSE;
      }
      return TRUE;
    }, reinterpret_cast<LPARAM>(&search));
    window = search.window;
  }
  return WindowTree(window, limit, depth);
}
nlohmann::json DesktopLaunch(const std::string& application) {
  const auto path = Wide(application);
  if (path.size() < 7 || path[1] != L':' || (path[2] != L'\\' && path[2] != L'/') ||
      _wcsicmp(path.c_str() + path.size() - 4, L".exe") != 0 || GetFileAttributesW(path.c_str()) == INVALID_FILE_ATTRIBUTES)
    throw std::invalid_argument("APPLICATION_UNAVAILABLE");
  if (reinterpret_cast<INT_PTR>(ShellExecuteW(nullptr, L"open", path.c_str(), nullptr, nullptr, SW_SHOWNORMAL)) <= 32)
    throw std::runtime_error("UI_ACTION_FAILED");
  return {{"accepted", true}};
}
nlohmann::json DesktopOpenUrl(const std::string& url) {
  if (reinterpret_cast<INT_PTR>(ShellExecuteW(nullptr, L"open", Wide(url).c_str(), nullptr, nullptr, SW_SHOWNORMAL)) <= 32)
    throw std::runtime_error("UI_ACTION_FAILED");
  return {{"accepted", true}};
}
} // namespace crossdesk
