#!/usr/bin/env python3
"""Audit full-project i18n coverage across Desktop, Android, iOS, and shared C++ libs.

Runs offline using Python standard library only. Suitable for local checks and CI.
"""

from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CATALOG = ROOT / "localization" / "catalog.json"
CATALOG_EXT = ROOT / "localization" / "catalog_ext.json"

CJK_RE = re.compile(r"[\u4e00-\u9fff]")

# Shared C++ uu_session canonical strings translated at the mobile UI layer.
UU_SESSION_CANONICAL_KEYS = [
    "默认方案",
    "通用",
    "栏位已添加",
    "栏位已移除",
    "请先编辑当前按键",
]

IOS_PLIST_KEYS = [
    "NSLocalNetworkUsageDescription",
    "NSMicrophoneUsageDescription",
    "NSMotionUsageDescription",
    "NSCameraUsageDescription",
]

# Upstream catalog.json intentionally uses empty strings for empty key '' and
# CJK-only classifier suffixes (e.g. ' 台') in non-CJK languages.
UPSTREAM_ALLOWED_EMPTY_KEYS = {"", " 台"}


def load_merged_catalog() -> tuple[dict, dict]:
    base = json.loads(CATALOG.read_text(encoding="utf-8"))
    ext = json.loads(CATALOG_EXT.read_text(encoding="utf-8")) if CATALOG_EXT.exists() else {}
    data = json.loads(CATALOG.read_text(encoding="utf-8"))
    for key, values in ext.get("strings", {}).items():
        if key in data["strings"]:
            merged = dict(data["strings"][key])
            merged.update(values)
            data["strings"][key] = merged
        else:
            data["strings"][key] = values
    for platform, keys in ext.get("platforms", {}).items():
        existing = data["platforms"].setdefault(platform, [])
        seen = set(existing)
        for k in keys:
            if k not in seen:
                existing.append(k)
                seen.add(k)
    return data, ext


def strip_c_comments(text: str) -> str:
    """Remove // and /* */ comments while preserving string literals and line count."""
    out: list[str] = []
    i = 0
    n = len(text)
    in_str: str | None = None
    while i < n:
        ch = text[i]
        if in_str:
            out.append(ch)
            if ch == "\\" and i + 1 < n:
                out.append(text[i + 1])
                i += 2
                continue
            if ch == in_str:
                in_str = None
            i += 1
            continue
        if ch == '"':
            in_str = '"'
            out.append(ch)
            i += 1
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "/":
            while i < n and text[i] != "\n":
                i += 1
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "*":
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                if text[i] == "\n":
                    out.append("\n")
                i += 1
            i += 2
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def decode_c_string(raw: str) -> str:
    """Decode a double-quoted C/Java/Swift string literal body."""
    try:
        return json.loads('"' + raw + '"')
    except Exception:
        return raw.replace(r"\n", "\n").replace(r"\t", "\t").replace(r"\"", '"').replace(r"\\", "\\")


def extract_call_first_string_arg(text: str, fn_pattern: str) -> list[tuple[int, str]]:
    """Extract string literal arguments for calls matching fn_pattern.

    Handles both single-arg calls like Tr("...") and context-first calls like
    L10n.tr(context, "..."). Supports C++ adjacent string literal concatenation.
    """
    results: list[tuple[int, str]] = []
    regex = re.compile(
        rf"{fn_pattern}\s*\(\s*(?:(?:[A-Za-z_][A-Za-z0-9_.\(\)]*)\s*,\s*)?"
        r'((?:"(?:[^"\\]|\\.)*"\s*)+)'
    )
    for m in regex.finditer(text):
        line_no = text.count("\n", 0, m.start()) + 1
        parts = re.findall(r'"((?:[^"\\]|\\.)*)"', m.group(1))
        val = "".join(decode_c_string(p) for p in parts)
        if val:
            results.append((line_no, val))
    return results


def check_generate_py() -> list[str]:
    proc = subprocess.run(
        [sys.executable, str(ROOT / "localization" / "generate.py"), "--check"],
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0:
        msg = (proc.stderr or proc.stdout).strip()
        return [f"localization/generate.py --check failed: {msg}"]
    return []


def check_catalog_quality(data: dict, ext: dict) -> list[str]:
    errors: list[str] = []
    languages = data["languages"]
    ext_strings = ext.get("strings", {})
    for key, values in data["strings"].items():
        if key in UPSTREAM_ALLOWED_EMPTY_KEYS and key not in ext_strings:
            continue
        for lang in languages:
            val = values.get(lang)
            if not isinstance(val, str) or not val.strip():
                errors.append(f"Empty translation in {lang} for key {key!r}")
    # Check iOS InfoPlist.strings keys across all 14 languages + pt.lproj alias
    ios_res = ROOT / "apps" / "ios" / "CrossDeskMobile" / "Resources"
    for lang in list(languages) + ["pt"]:
        plist = ios_res / f"{lang}.lproj" / "InfoPlist.strings"
        if not plist.exists():
            errors.append(f"Missing iOS InfoPlist.strings: {plist.relative_to(ROOT)}")
            continue
        content = plist.read_text(encoding="utf-8")
        for pk in IOS_PLIST_KEYS:
            if f'"{pk}"' not in content:
                errors.append(f"Missing {pk} in {plist.relative_to(ROOT)}")
    return errors


def check_referenced_keys(data: dict) -> list[str]:
    errors: list[str] = []
    all_strings = data["strings"]
    plat_sets = {p: set(keys) for p, keys in data["platforms"].items()}

    def verify_key(plat: str, rel: str, line_no: int, key: str) -> None:
        if key not in all_strings:
            errors.append(f"[{plat}] {rel}:{line_no}: missing translation key {key!r}")
        elif key not in plat_sets.get(plat, set()):
            errors.append(f"[{plat}] {rel}:{line_no}: key {key!r} missing from platforms.{plat}")

    # 1. Shared libs/ssh_terminal -> must exist in desktop, android, ios
    ssh_dir = ROOT / "libs" / "ssh_terminal"
    for path in sorted(ssh_dir.rglob("*")):
        if path.suffix not in {".h", ".hpp", ".cpp"} or "tests" in path.parts:
            continue
        clean = strip_c_comments(path.read_text(encoding="utf-8"))
        rel = str(path.relative_to(ROOT))
        for line_no, key in extract_call_first_string_arg(clean, r"\b(?:TrMsg|FmtMsg)"):
            for plat in ("desktop", "android", "ios"):
                verify_key(plat, rel, line_no, key)

    # 2. Shared libs/uu_session canonical keys -> must exist in android & ios
    for key in UU_SESSION_CANONICAL_KEYS:
        for plat in ("android", "ios"):
            verify_key(plat, "libs/uu_session", 1, key)

    # 3. Desktop C++ / ObjC++ localization calls
    desktop_src = ROOT / "apps" / "desktop" / "src"
    for path in sorted(desktop_src.rglob("*")):
        if path.suffix not in {".h", ".hpp", ".cpp", ".mm"}:
            continue
        if path.name in {"localization_data.h", "localization.h"}:
            continue
        clean = strip_c_comments(path.read_text(encoding="utf-8"))
        rel = str(path.relative_to(ROOT))
        for line_no, key in extract_call_first_string_arg(
            clean,
            r"(?:localization::(?:Literal|LiteralOrKey|Format|Translate)|\b(?:Tr|Fmt|T))",
        ):
            if CJK_RE.search(key) or key in all_strings:
                verify_key("desktop", rel, line_no, key)

    # 4. Android Java localization calls
    android_java = ROOT / "apps" / "android" / "app" / "src" / "main" / "java" / "cn" / "crossdesk" / "mobile"
    for path in sorted(android_java.rglob("*.java")):
        if path.name == "LocalizationKeys.java":
            continue
        clean = strip_c_comments(path.read_text(encoding="utf-8"))
        rel = str(path.relative_to(ROOT))
        for line_no, key in extract_call_first_string_arg(
            clean, r"(?:\bL10n\.(?:tr|format)|\b(?:tr|fmt))"
        ):
            if CJK_RE.search(key) or key in all_strings:
                verify_key("android", rel, line_no, key)

    # 5. iOS Swift localization calls
    ios_src = ROOT / "apps" / "ios" / "CrossDeskMobile"
    for path in sorted(ios_src.rglob("*.swift")):
        clean = strip_c_comments(path.read_text(encoding="utf-8"))
        rel = str(path.relative_to(ROOT))
        for line_no, key in extract_call_first_string_arg(
            clean, r"(?:\bL10n\.(?:tr|format)|\bNSLocalizedString)"
        ):
            if CJK_RE.search(key) or key in all_strings:
                verify_key("ios", rel, line_no, key)

    return errors


def check_unwrapped_cjk(data: dict) -> list[str]:
    """Ensure no stray unwrapped user-facing CJK string literals remain,
    and verify that all allowlisted canonical/SwiftUI CJK literals are present
    in their platform localization resources.
    """
    errors: list[str] = []
    all_strings = data["strings"]
    plat_sets = {p: set(keys) for p, keys in data["platforms"].items()}

    def ensure_registered(plat: str, rel: str, idx: int, lits: list[str]) -> None:
        pset = plat_sets.get(plat, set())
        for lit in lits:
            if lit in {"简体中文", "繁體中文", "日本語", "한국어"}:
                continue
            if lit not in all_strings or lit not in pset:
                errors.append(f"[{plat}] {rel}:{idx}: CJK literal {lit!r} not in platforms.{plat}")

    # 1. Desktop Slint files: all visible UI text must come from globals
    slint_dir = ROOT / "apps" / "desktop" / "src" / "gui" / "slint"
    for path in sorted(slint_dir.glob("*.slint")):
        clean = strip_c_comments(path.read_text(encoding="utf-8"))
        rel = str(path.relative_to(ROOT))
        for idx, line in enumerate(clean.splitlines(), 1):
            for lit in re.findall(r'"((?:[^"\\]|\\.)*)"', line):
                if CJK_RE.search(lit):
                    if any(
                        ok in lit
                        for ok in ("宋体", "黑体", "微软雅黑", "简体中文", "繁體中文", "中文")
                    ):
                        continue
                    errors.append(f"[slint] {rel}:{idx}: hardcoded CJK literal {lit!r}")

    # 2. Android Java files
    android_dir = ROOT / "apps" / "android" / "app" / "src" / "main" / "java" / "cn" / "crossdesk" / "mobile"
    android_skip = {"LocalizationKeys.java", "PrivacyPolicyDocument.java"}
    # Files that define canonical lookup key tables translated via L10n.tr(...) at render time
    android_key_table_files = {
        "RemoteShortcuts.java",
        "RemoteVersionCheck.java",
        "SshHostStore.java",
        "ThemeMode.java",
    }
    android_ok_line = re.compile(
        r"\b(L10n\.(?:tr|format)|tr|fmt|Log\.[deiwv])\s*\("
        r"|ALL_CATEGORIES\b|COMMON_SHORTCUTS\b|QUICK_KEYS\b|BUILTIN_SNIPPETS\b"
        r"|category\.equals\(|equals\(\"|contains\(\"|startsWith\(\"|replace\("
        r"|case\s+\"|default\s*->|@Suppress|native\s+"
        r"|\"简体中文\"|\"繁體中文\"|\"日本語\"|\"한국어\""
    )
    for path in sorted(android_dir.glob("*.java")):
        if path.name in android_skip:
            continue
        clean = strip_c_comments(path.read_text(encoding="utf-8"))
        rel = str(path.relative_to(ROOT))
        lines = clean.splitlines()
        for idx, line in enumerate(lines, 1):
            raw_lits = [decode_c_string(m) for m in re.findall(r'"((?:[^"\\]|\\.)*)"', line)]
            lits = [s for s in raw_lits if CJK_RE.search(s)]
            if not lits:
                continue
            if path.name in android_key_table_files:
                ensure_registered("android", rel, idx, lits)
                continue
            if android_ok_line.search(line):
                continue
            # Check surrounding 6 lines for L10n.tr / L10n::tr / canonical array translated by L10n.tr
            window = "\n".join(lines[max(0, idx - 3) : min(len(lines), idx + 8)])
            if re.search(r"\bL10n::tr\b|\bL10n\.tr\s*\(", window):
                ensure_registered("android", rel, idx, lits)
                continue
            if re.search(r"\bnew\s+(?:SshSnippet|SnippetItem|CategoryTab|PresetDef|VirtualKeyPreset)\s*\(", line):
                ensure_registered("android", rel, idx, lits)
                continue
            if re.search(r"new\s+String\[\]\s*\{", line):
                ensure_registered("android", rel, idx, lits)
                continue
            if all(
                s in {
                    "默认方案", "通用", "办公", "办公效率", "动作魂系", "开放二次元",
                    "开发", "运维", "全部", "其他",
                    "单键", "组合键", "宏按键", "收纳夹", "摇杆", "鼠标", "滚轮",
                    "视角", "系统", "基础", "全部方案", "已置顶", "内置方案",
                    "自定义方案", "自定义", "射击战术", "MMO网游", "MOBA策略",
                    "生存沙盒", "竞速模拟", "联机休闲",
                }
                for s in lits
            ):
                ensure_registered("android", rel, idx, lits)
                continue
            errors.append(f"[android] {rel}:{idx}: potentially unwrapped CJK literal(s) {lits}")

    # 3. iOS Swift files
    ios_dir = ROOT / "apps" / "ios" / "CrossDeskMobile"
    ios_skip = {"PrivacyViews.swift"}
    # Files that define canonical lookup tables translated via NSLocalizedString/L10n.tr at render time
    ios_key_table_files = {"RemoteShortcuts.swift", "RemoteShortcutPanel.swift", "SshModelsAndVault.swift"}
    ios_ok_line = re.compile(
        r"\b(L10n\.(?:tr|format)|NSLocalizedString|Text|Label|Button|Section|NavigationTitle"
        r"|Toggle|Picker|Menu|Alert|ConfirmationDialog|TextField|SecureField"
        r"|LocalizedStringKey|DisclosureGroup|ProgressView)\s*\("
        r"|\.(?:navigationTitle|tabItem|alert|confirmationDialog|accessibilityLabel|help|searchable)\s*\("
        r"|print\(|NSLog\(|os_log\("
        r"|case\s+\"|==\s*\"|!=\s*\"|\.contains\(\"|\.hasPrefix\("
        r"|\"简体中文\"|\"繁體中文\"|\"日本語\"|\"한국어\""
    )
    for path in sorted(ios_dir.rglob("*.swift")):
        if path.name in ios_skip:
            continue
        clean = strip_c_comments(path.read_text(encoding="utf-8"))
        rel = str(path.relative_to(ROOT))
        lines = clean.splitlines()
        for idx, line in enumerate(lines, 1):
            raw_lits = [decode_c_string(m) for m in re.findall(r'"((?:[^"\\]|\\.)*)"', line)]
            lits = [s for s in raw_lits if CJK_RE.search(s)]
            if not lits:
                continue
            if path.name in ios_key_table_files:
                ensure_registered("ios", rel, idx, lits)
                continue
            if ios_ok_line.search(line):
                # Still ensure literals passed to SwiftUI LocalizedStringKey APIs are registered
                if not re.search(r"print\(|NSLog\(|os_log\(|==\s*\"|!=\s*\"|case\s+\"", line):
                    ensure_registered("ios", rel, idx, lits)
                continue
            # Multi-line L10n.tr / Text / LocalizedStringKey / .alert / .confirmationDialog expressions
            prev_window = "\n".join(lines[max(0, idx - 4) : idx])
            if re.search(
                r"\b(?:L10n\.(?:tr|format)|NSLocalizedString|Text|Label|Button|LocalizedStringKey|DisclosureGroup)\s*\("
                r"|\.(?:alert|confirmationDialog|searchable)\s*\("
                r"|:\s*LocalizedStringKey\b",
                prev_window,
            ):
                ensure_registered("ios", rel, idx, lits)
                continue
            # Upstream LocalizedStringKey helper functions in GamePadView / RemoteSessionView / ContentView
            if path.name in {"GamePadView.swift", "RemoteSessionView.swift", "ContentView.swift"}:
                ensure_registered("ios", rel, idx, lits)
                continue
            if re.search(r"\b(?:SshSnippet|SnippetItem|RemoteComputerKeyboardPage)\b|rawValue|case\s+\w+\s*=\s*\"", line):
                ensure_registered("ios", rel, idx, lits)
                continue
            if all(
                s in {
                    "默认方案", "通用", "办公", "办公效率", "动作魂系", "开放二次元",
                    "开发", "运维", "全部", "其他",
                    "单键", "组合键", "宏按键", "收纳夹", "摇杆", "鼠标", "滚轮",
                    "视角", "系统", "基础", "全部方案", "已置顶", "内置方案",
                    "自定义方案", "自定义", "射击战术", "MMO网游", "MOBA策略",
                    "生存沙盒", "竞速模拟", "联机休闲",
                }
                for s in lits
            ):
                ensure_registered("ios", rel, idx, lits)
                continue
            errors.append(f"[ios] {rel}:{idx}: potentially unwrapped CJK literal(s) {lits}")

    # 4. Shared libs/ssh_terminal: ensure every CJK string is wrapped in TrMsg/FmtMsg
    ssh_dir = ROOT / "libs" / "ssh_terminal"
    for path in sorted(ssh_dir.rglob("*")):
        if path.suffix not in {".h", ".hpp", ".cpp"} or "tests" in path.parts:
            continue
        clean = strip_c_comments(path.read_text(encoding="utf-8"))
        rel = str(path.relative_to(ROOT))
        lines = clean.splitlines()
        for idx, line in enumerate(lines, 1):
            lits = [decode_c_string(m) for m in re.findall(r'"((?:[^"\\]|\\.)*)"', line) if CJK_RE.search(m)]
            if not lits:
                continue
            if re.search(r"\b(?:TrMsg|FmtMsg|LOG_)\s*\(", line):
                continue
            prev = lines[idx - 2] if idx >= 2 else ""
            if re.search(r"\b(?:TrMsg|FmtMsg)\s*\(\s*$", prev):
                continue
            errors.append(f"[ssh_terminal] {rel}:{idx}: unwrapped CJK literal(s) {lits}")

    return errors


def main() -> int:
    errors: list[str] = []
    errors.extend(check_generate_py())
    data, ext = load_merged_catalog()
    errors.extend(check_catalog_quality(data, ext))
    errors.extend(check_referenced_keys(data))
    errors.extend(check_unwrapped_cjk(data))

    if errors:
        print(f"i18n audit FAILED with {len(errors)} issue(s):", file=sys.stderr)
        for err in errors[:100]:
            print(f"  - {err}", file=sys.stderr)
        if len(errors) > 100:
            print(f"  ... and {len(errors) - 100} more", file=sys.stderr)
        return 1

    print(
        f"i18n audit PASSED: {len(data['strings'])} strings × {len(data['languages'])} languages "
        f"(desktop={len(data['platforms']['desktop'])}, "
        f"android={len(data['platforms']['android'])}, "
        f"ios={len(data['platforms']['ios'])}); 0 missing keys, 0 stray CJK literals."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
