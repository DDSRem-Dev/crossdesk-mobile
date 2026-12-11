#!/usr/bin/env python3
"""Generate standalone C++17 embedded lookup tables and JSON presets for libs/uu_session."""

import json
from pathlib import Path

RESEARCH = Path("/Users/rem/Documents/Git/uu_163_apk_research")
REPO = Path("/Users/rem/Documents/Git/crossdesk-mobile")
INCLUDE_OUT = REPO / "libs/uu_session/include/uu_session/uu_embedded_data.h"
SRC_OUT = REPO / "libs/uu_session/src/uu_embedded_data.cpp"

# CrossDesk wire protocol uses standard Win32 Virtual-Key codes across all host platforms.
# Override left/right generic modifier VKs where CrossDesk hosts expect generic or standard VKs,
# while preserving full native-keymap WINDOWS VK values for all standard keys.
SPECIAL_LABEL_TO_WIN_VK = {
    "CTRL": 0x11,
    "CTRL_LEFT": 0x11,
    "CTRL_RIGHT": 0x11,
    "SHIFT": 0x10,
    "SHIFT_LEFT": 0x10,
    "SHIFT_RIGHT": 0x10,
    "ALT": 0x12,
    "ALT_LEFT": 0x12,
    "ALT_RIGHT": 0x12,
    "WIN": 0x5B,
    "WINDOW": 0x5B,
    "WINDOW_RIGHT": 0x5C,
    "CMD": 0x5B,
    "OPT": 0x12,
    "SUPER": 0x5B,
}


def cpp_escape(s: str) -> str:
    out = []
    for ch in s:
        code = ord(ch)
        if ch == "\\":
            out.append("\\\\")
        elif ch == '"':
            out.append('\\"')
        elif ch == "\n":
            out.append("\\n")
        elif ch == "\r":
            out.append("\\r")
        elif ch == "\t":
            out.append("\\t")
        elif 32 <= code <= 126:
            out.append(ch)
        else:
            for b in ch.encode("utf-8"):
                out.append(f"\\x{b:02x}")
    return '"' + "".join(out) + '"'


def main() -> None:
    key_codes = json.loads((RESEARCH / "analysis/unpacked/assets/key_codes.json").read_text(encoding="utf-8"))
    native_km = json.loads((RESEARCH / "analysis/native-keymap.json").read_text(encoding="utf-8"))
    kb_beh = json.loads((RESEARCH / "analysis/keyboard-behavior.json").read_text(encoding="utf-8"))
    vk_plans = json.loads((RESEARCH / "analysis/unpacked/assets/vkplan/default_vk_plan.json").read_text(encoding="utf-8"))

    win_rows = {r["label"]: r["code"] for r in native_km["tables"]["WINDOWS"]["key_rows"] if r["code"] > 0}
    adr_rows = {r["code"]: r["label"] for r in native_km["tables"]["ANDROID"]["key_rows"] if r["code"] > 0}
    ios_rows = {r["code"]: r["label"] for r in native_km["tables"]["IOS"]["key_rows"] if r["code"] > 0}

    # Resolve every UI key_codes.json entry (name -> android_code -> native_label -> win_vk)
    ui_entries = []
    for item in key_codes:
        ui_name = item["name"]
        adr_code = int(item["code"])
        nat_label = adr_rows.get(adr_code, ui_name)
        win_vk = SPECIAL_LABEL_TO_WIN_VK.get(ui_name) or SPECIAL_LABEL_TO_WIN_VK.get(nat_label) or win_rows.get(nat_label, 0)
        # Fallback for punctuation/special Android keycodes if native table differed
        fallback_adr_to_vk = {
            67: 0x08,   # DEL (Backspace)
            112: 0x2E,  # FORWARD_DEL
            66: 0x0D,   # ENTER
            61: 0x09,   # TAB
            111: 0x1B,  # ESCAPE
            62: 0x20,   # SPACE
            115: 0x14,  # CAPS_LOCK
            120: 0x2C,  # SYSRQ / PrtScr
            116: 0x91,  # SCROLL_LOCK
            121: 0x13,  # BREAK / Pause
            124: 0x2D,  # INSERT
            122: 0x24,  # MOVE_HOME
            123: 0x23,  # MOVE_END
            92: 0x21,   # PAGE_UP
            93: 0x22,   # PAGE_DOWN
            19: 0x26,   # DPAD_UP
            20: 0x28,   # DPAD_DOWN
            21: 0x25,   # DPAD_LEFT
            22: 0x27,   # DPAD_RIGHT
            68: 0xC0,   # GRAVE (` ~)
            69: 0xBD,   # MINUS (- _)
            70: 0xBB,   # EQUALS (= +)
            71: 0xDB,   # LEFT_BRACKET ([ {)
            72: 0xDD,   # RIGHT_BRACKET (] })
            73: 0xDC,   # BACKSLASH (\ |)
            74: 0xBA,   # SEMICOLON (; :)
            75: 0xDE,   # APOSTROPHE (' ")
            55: 0xBC,   # COMMA (, <)
            56: 0xBE,   # PERIOD (. >)
            76: 0xBF,   # SLASH (/ ?)
            143: 0x90,  # NUM_LOCK
        }
        if win_vk <= 0:
            win_vk = fallback_adr_to_vk.get(adr_code, 0)
        ui_entries.append((ui_name, adr_code, nat_label, win_vk))

    # Build native label -> win_vk table
    label_to_vk = {}
    for label, code in win_rows.items():
        if label != "UNKNOWN" and code > 0:
            label_to_vk[label] = SPECIAL_LABEL_TO_WIN_VK.get(label, code)
    for k, v in SPECIAL_LABEL_TO_WIN_VK.items():
        label_to_vk[k] = v
    for ui_name, adr_code, nat_label, win_vk in ui_entries:
        if win_vk > 0:
            label_to_vk.setdefault(nat_label, win_vk)
            label_to_vk.setdefault(ui_name, win_vk)

    # Android keyCode -> (native_label, win_vk)
    adr_table = []
    for adr_code, nat_label in sorted(adr_rows.items()):
        if nat_label == "UNKNOWN":
            continue
        vk = label_to_vk.get(nat_label, 0)
        if vk > 0:
            adr_table.append((adr_code, nat_label, vk))

    # iOS HID usage -> (native_label, win_vk)
    ios_table = []
    # Also ensure standard USB HID modifier & common keys are complete
    extra_ios_hid = {
        224: ("CTRL_LEFT", 0x11),
        225: ("SHIFT_LEFT", 0x10),
        226: ("ALT_LEFT", 0x12),
        227: ("WINDOW", 0x5B),
        228: ("CTRL_RIGHT", 0x11),
        229: ("SHIFT_RIGHT", 0x10),
        230: ("ALT_RIGHT", 0x12),
        231: ("WINDOW_RIGHT", 0x5C),
    }
    seen_ios = set()
    for hid_code, nat_label in sorted(ios_rows.items()):
        if nat_label == "UNKNOWN":
            continue
        vk = label_to_vk.get(nat_label, 0)
        if vk > 0:
            ios_table.append((hid_code, nat_label, vk))
            seen_ios.add(hid_code)
    for hid_code, (nat_label, vk) in sorted(extra_ios_hid.items()):
        if hid_code not in seen_ios:
            ios_table.append((hid_code, nat_label, vk))

    # Default shortcuts (14 Win + 14 Mac)
    win_shortcuts = kb_beh["shortcuts"]["defaults"]["windows_or_non_mac"]
    mac_shortcuts = kb_beh["shortcuts"]["defaults"]["macos"]

    # Floating keyboards JSONs (for D5 floating resizable keyboard option)
    kb_dir = RESEARCH / "analysis/unpacked/assets/keyboard"
    floating_layouts = {}
    for name in [
        "remote_keyboard_main_win",
        "remote_keyboard_main_mac",
        "remote_keyboard_symbol_win",
        "remote_keyboard_symbol_mac",
        "remote_keyboard_fn",
        "remote_keyboard_landscape_win",
        "remote_keyboard_landscape_mac",
    ]:
        p = kb_dir / f"{name}.json"
        if p.exists():
            floating_layouts[name] = json.dumps(json.loads(p.read_text(encoding="utf-8")), ensure_ascii=False, separators=(",", ":"))

    default_plan = vk_plans[0]
    next_wid = 1
    for widget in default_plan.get("virtual_keys", []):
        if not isinstance(widget.get("id"), int) or widget.get("id", 0) <= 0:
            widget["id"] = next_wid
        next_wid = max(next_wid + 1, int(widget["id"]) + 1)
    default_vk_json = json.dumps(default_plan, ensure_ascii=False, separators=(",", ":"))

    INCLUDE_OUT.parent.mkdir(parents=True, exist_ok=True)
    SRC_OUT.parent.mkdir(parents=True, exist_ok=True)

    header = """#pragma once

#include <cstddef>
#include <cstdint>
#include <string_view>

namespace crossdesk::uu::data {

struct UiKeyDictEntry {
  const char* ui_name;
  int32_t android_code;
  const char* native_label;
  int32_t windows_vk;
};

struct PlatformCodeEntry {
  int32_t platform_code;
  const char* native_label;
  int32_t windows_vk;
};

struct LabelVkEntry {
  const char* label;
  int32_t windows_vk;
};

struct DefaultShortcutSeed {
  int32_t order;
  const char* key_name;
  const char* key_alias;
  int32_t level;
};

struct NamedJsonAsset {
  const char* name;
  const char* json;
};

const UiKeyDictEntry* GetUiKeyDictionary(std::size_t* out_count);
const PlatformCodeEntry* GetAndroidKeyTable(std::size_t* out_count);
const PlatformCodeEntry* GetIosHidKeyTable(std::size_t* out_count);
const LabelVkEntry* GetLabelVkTable(std::size_t* out_count);

const DefaultShortcutSeed* GetWindowsDefaultShortcuts(std::size_t* out_count);
const DefaultShortcutSeed* GetMacDefaultShortcuts(std::size_t* out_count);

const char* const* GetLegacyKeyboardLetters(std::size_t* out_count);
const char* const* GetLegacyKeyboardFunctional(std::size_t* out_count);
const char* const* GetLegacyKeyboardPunctuation(std::size_t* out_count);

std::string_view GetDefaultVkPlanJson();
std::string_view GetFloatingKeyboardLayoutJson(std::string_view layout_name);

}  // namespace crossdesk::uu::data
"""
    INCLUDE_OUT.write_text(header, encoding="utf-8")

    lines = [
        '#include "uu_session/uu_embedded_data.h"',
        "",
        "namespace crossdesk::uu::data {",
        "namespace {",
        "",
        "constexpr UiKeyDictEntry kUiKeyDict[] = {",
    ]
    for ui_name, adr_code, nat_label, win_vk in ui_entries:
        lines.append(f"    {{{cpp_escape(ui_name)}, {adr_code}, {cpp_escape(nat_label)}, {win_vk}}},")
    lines.append("};")
    lines.append("")

    lines.append("constexpr PlatformCodeEntry kAndroidKeys[] = {")
    for code, label, vk in adr_table:
        lines.append(f"    {{{code}, {cpp_escape(label)}, {vk}}},")
    lines.append("};")
    lines.append("")

    lines.append("constexpr PlatformCodeEntry kIosHidKeys[] = {")
    for code, label, vk in ios_table:
        lines.append(f"    {{{code}, {cpp_escape(label)}, {vk}}},")
    lines.append("};")
    lines.append("")

    lines.append("constexpr LabelVkEntry kLabelVks[] = {")
    for label, vk in sorted(label_to_vk.items()):
        lines.append(f"    {{{cpp_escape(label)}, {vk}}},")
    lines.append("};")
    lines.append("")

    lines.append("constexpr DefaultShortcutSeed kWinShortcuts[] = {")
    for s in win_shortcuts:
        lines.append(f"    {{{int(s['order'])}, {cpp_escape(s['keyName'])}, {cpp_escape(s['keyAlias'])}, {int(s['level'])}}},")
    lines.append("};")
    lines.append("")

    lines.append("constexpr DefaultShortcutSeed kMacShortcuts[] = {")
    for s in mac_shortcuts:
        lines.append(f"    {{{int(s['order'])}, {cpp_escape(s['keyName'])}, {cpp_escape(s['keyAlias'])}, {int(s['level'])}}},")
    lines.append("};")
    lines.append("")

    kg = kb_beh["legacy"]["combined_keyboard"]["key_groups"]
    for arr_name, group_key in [
        ("kLegacyLetters", "letters"),
        ("kLegacyFunctional", "functional"),
        ("kLegacyPunctuation", "punctuation"),
    ]:
        lines.append(f"constexpr const char* {arr_name}[] = {{")
        for item in kg[group_key]:
            lines.append(f"    {cpp_escape(item)},")
        lines.append("};")
        lines.append("")

    lines.append(f"constexpr const char* kDefaultVkPlanJson = {cpp_escape(default_vk_json)};")
    lines.append("")

    lines.append("constexpr NamedJsonAsset kFloatingKeyboards[] = {")
    for name, j in sorted(floating_layouts.items()):
        lines.append(f"    {{{cpp_escape(name)}, {cpp_escape(j)}}},")
    lines.append("};")
    lines.append("")
    lines.append("}  // namespace")
    lines.append("")

    lines.extend([
        "const UiKeyDictEntry* GetUiKeyDictionary(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kUiKeyDict) / sizeof(kUiKeyDict[0]);",
        "  return kUiKeyDict;",
        "}",
        "const PlatformCodeEntry* GetAndroidKeyTable(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kAndroidKeys) / sizeof(kAndroidKeys[0]);",
        "  return kAndroidKeys;",
        "}",
        "const PlatformCodeEntry* GetIosHidKeyTable(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kIosHidKeys) / sizeof(kIosHidKeys[0]);",
        "  return kIosHidKeys;",
        "}",
        "const LabelVkEntry* GetLabelVkTable(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kLabelVks) / sizeof(kLabelVks[0]);",
        "  return kLabelVks;",
        "}",
        "const DefaultShortcutSeed* GetWindowsDefaultShortcuts(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kWinShortcuts) / sizeof(kWinShortcuts[0]);",
        "  return kWinShortcuts;",
        "}",
        "const DefaultShortcutSeed* GetMacDefaultShortcuts(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kMacShortcuts) / sizeof(kMacShortcuts[0]);",
        "  return kMacShortcuts;",
        "}",
        "const char* const* GetLegacyKeyboardLetters(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kLegacyLetters) / sizeof(kLegacyLetters[0]);",
        "  return kLegacyLetters;",
        "}",
        "const char* const* GetLegacyKeyboardFunctional(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kLegacyFunctional) / sizeof(kLegacyFunctional[0]);",
        "  return kLegacyFunctional;",
        "}",
        "const char* const* GetLegacyKeyboardPunctuation(std::size_t* out_count) {",
        "  if (out_count) *out_count = sizeof(kLegacyPunctuation) / sizeof(kLegacyPunctuation[0]);",
        "  return kLegacyPunctuation;",
        "}",
        "std::string_view GetDefaultVkPlanJson() {",
        "  return kDefaultVkPlanJson;",
        "}",
        "std::string_view GetFloatingKeyboardLayoutJson(std::string_view layout_name) {",
        "  for (const auto& item : kFloatingKeyboards) {",
        "    if (layout_name == item.name) return item.json;",
        "  }",
        "  return {};",
        "}",
        "",
        "}  // namespace crossdesk::uu::data",
        "",
    ])
    SRC_OUT.write_text("\n".join(lines), encoding="utf-8")
    print(f"Generated {INCLUDE_OUT.name} and {SRC_OUT.name}: "
          f"{len(ui_entries)} UI keys, {len(adr_table)} Android keys, "
          f"{len(ios_table)} iOS HID keys, {len(label_to_vk)} labels, "
          f"{len(floating_layouts)} floating layouts.")


if __name__ == "__main__":
    main()
