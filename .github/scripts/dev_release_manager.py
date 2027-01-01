#!/usr/bin/env python3
"""Incremental Dev Pre-release planner, state merger, checksum & notes generator.

Tracks per-platform last-published commit watermarks in `dev-state.json` (stored
as an asset on the rolling `dev` GitHub Pre-release) so every push to `main`
rebuilds ONLY the platforms whose code or dependencies actually changed, while
never losing track of changes from skipped, cancelled, or partially failed runs.
"""

from __future__ import annotations

import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from zoneinfo import ZoneInfo


PLATFORMS = ("macos", "windows", "linux", "android", "ios")

PLATFORM_DISPLAY = {
    "macos": "macOS (arm64 + x64)",
    "windows": "Windows (x64 + x86)",
    "linux": "Linux (amd64 + arm64)",
    "android": "Android (arm64)",
    "ios": "iOS / iPadOS (arm64)",
}

# Fixed canonical asset filenames on the rolling `dev` Pre-release (2A / 4A).
EXPECTED_ASSETS: dict[str, tuple[str, ...]] = {
    "macos": (
        "crossdesk-macos-arm64-dev.pkg",
        "crossdesk-macos-x64-dev.pkg",
    ),
    "windows": (
        "crossdesk-win-x64-dev.exe",
        "crossdesk-win-x64-portable-dev.zip",
        "crossdesk-win-x86-dev.exe",
        "crossdesk-win-x86-portable-dev.zip",
    ),
    "linux": (
        "crossdesk-linux-amd64-dev.deb",
        "crossdesk-linux-arm64-dev.deb",
        "crossdesk-virtual-desktop-xfce-linux-amd64-dev.deb",
        "crossdesk-virtual-desktop-xfce-linux-arm64-dev.deb",
    ),
    "android": (
        "crossdesk-mobile-android-arm64-dev.apk",
    ),
    "ios": (
        "crossdesk-mobile-ios-arm64-unsigned-dev.ipa",
        "crossdesk-mobile-ios-arm64-unsigned-dev.zip",
    ),
}

# Mapping from downloaded Actions artifact relative patterns to canonical `*-dev.*` names.
ARTIFACT_RENAMES: dict[str, list[tuple[str, str]]] = {
    "macos": [
        ("crossdesk-macos-arm64-*.pkg", "crossdesk-macos-arm64-dev.pkg"),
        ("crossdesk-macos-x64-*.pkg", "crossdesk-macos-x64-dev.pkg"),
    ],
    "windows": [
        ("crossdesk-win-x64-portable-*.zip", "crossdesk-win-x64-portable-dev.zip"),
        ("crossdesk-win-x86-portable-*.zip", "crossdesk-win-x86-portable-dev.zip"),
        ("crossdesk-win-x64-*.exe", "crossdesk-win-x64-dev.exe"),
        ("crossdesk-win-x86-*.exe", "crossdesk-win-x86-dev.exe"),
    ],
    "linux": [
        ("crossdesk-virtual-desktop-xfce-linux-amd64-*.deb", "crossdesk-virtual-desktop-xfce-linux-amd64-dev.deb"),
        ("crossdesk-virtual-desktop-xfce-linux-arm64-*.deb", "crossdesk-virtual-desktop-xfce-linux-arm64-dev.deb"),
        ("crossdesk-linux-amd64-*.deb", "crossdesk-linux-amd64-dev.deb"),
        ("crossdesk-linux-arm64-*.deb", "crossdesk-linux-arm64-dev.deb"),
    ],
    "android": [
        ("crossdesk-mobile-android-arm64-*.apk", "crossdesk-mobile-android-arm64-dev.apk"),
    ],
    "ios": [
        ("crossdesk-mobile-ios-arm64-unsigned-*.ipa", "crossdesk-mobile-ios-arm64-unsigned-dev.ipa"),
        ("crossdesk-mobile-ios-arm64-unsigned-*.zip", "crossdesk-mobile-ios-arm64-unsigned-dev.zip"),
    ],
}

DESKTOP_PLATFORMS = ("macos", "windows", "linux")
MOBILE_PLATFORMS = ("android", "ios")


def is_ignored_path(path: str) -> bool:
    """Return True for docs/CI-only files that never alter client binaries."""
    p = path.strip().replace("\\", "/")
    if not p:
        return True
    lower = p.lower()
    if lower.endswith(".md") or lower.startswith("docs/"):
        return True
    if p in (
        "LICENSE",
        ".gitignore",
        ".gitattributes",
        ".github/workflows/ci.yml",
        ".github/workflows/release.yml",
    ):
        return True
    if p.startswith(".github/release-notes/"):
        return True
    if p.startswith("apps/desktop/tests/") or p.startswith("libs/uu_session/tests/") or p.startswith("libs/controller/tests/"):
        return True
    return False


def platforms_affected_by_path(path: str) -> set[str]:
    """Classify a single repo-relative file path into the set of affected platforms."""
    p = path.strip().replace("\\", "/")
    if is_ignored_path(p):
        return set()

    # Platform-exclusive mobile trees
    if p.startswith("apps/android/"):
        return {"android"}
    if p.startswith("apps/ios/"):
        return {"ios"}

    # Platform-exclusive desktop OS trees
    if p.startswith("apps/desktop/src/platform/macos/") or p.startswith("apps/desktop/scripts/macos/"):
        return {"macos"}
    if p.startswith("apps/desktop/src/platform/windows/") or p.startswith("apps/desktop/scripts/windows/"):
        return {"windows"}
    if p.startswith("apps/desktop/src/platform/linux/") or p.startswith("apps/desktop/scripts/linux/"):
        return {"linux"}
    if p.startswith(".github/scripts/setup_macos"):
        return {"macos"}

    # Shared desktop application code & resources
    if p.startswith("apps/desktop/"):
        return set(DESKTOP_PLATFORMS)

    # Shared mobile-only C++ session library
    if p.startswith("libs/uu_session/"):
        return set(MOBILE_PLATFORMS)

    # Desktop-only libraries & thirdparty deps
    if p.startswith("libs/host_pty/") or p.startswith("libs/terminal/"):
        return set(DESKTOP_PLATFORMS)
    if any(
        p.startswith(prefix)
        for prefix in (
            "deps/thirdparty/slint/",
            "deps/thirdparty/libsdl3/",
            "deps/thirdparty/cpp-httplib/",
            "deps/thirdparty/miniaudio/",
            "deps/thirdparty/rust/",
        )
    ):
        return set(DESKTOP_PLATFORMS)

    # Shared 5-platform libraries, native deps, and build roots
    if any(
        p.startswith(prefix)
        for prefix in (
            "libs/wire/",
            "libs/controller/",
            "libs/ssh_terminal/",
            "deps/submodules/",
            "deps/thirdparty/libssh2/",
            "deps/thirdparty/libvterm/",
            "deps/thirdparty/openssl/",
            "localization/",
        )
    ):
        return set(PLATFORMS)

    if p in (
        "xmake.lua",
        ".gitmodules",
        "deps/submodules/xmake.lua",
        "deps/thirdparty/xmake.lua",
        "scripts/version.py",
        ".github/workflows/_build-platforms.yml",
    ) or p.startswith(".github/actions/ensure-xmake/"):
        return set(PLATFORMS)

    if p.startswith("scripts/generate_mobile_") or p.startswith("scripts/generate_uu_"):
        return set(MOBILE_PLATFORMS)

    # Unknown top-level / build scripts (e.g. dev_release_manager.py itself) do not force rebuilds.
    return set()


def classify_changed_paths(paths: list[str]) -> dict[str, list[str]]:
    """Return mapping platform -> sorted list of changed paths that triggered it."""
    hits: dict[str, list[str]] = {plat: [] for plat in PLATFORMS}
    for raw in paths:
        p = raw.strip()
        if not p:
            continue
        for plat in platforms_affected_by_path(p):
            hits[plat].append(p)
    return {plat: sorted(set(files)) for plat, files in hits.items()}


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def git_output(repo_root: Path, *args: str, check: bool = True) -> str:
    proc = subprocess.run(
        ["git", *args],
        cwd=repo_root,
        text=True,
        capture_output=True,
        check=False,
    )
    if check and proc.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)} failed: {proc.stderr.strip()}")
    return proc.stdout.strip()


def commit_is_ancestor(repo_root: Path, old_sha: str, head_sha: str) -> bool:
    if not old_sha or not re.fullmatch(r"[0-9a-fA-F]{7,40}", old_sha):
        return False
    proc = subprocess.run(
        ["git", "merge-base", "--is-ancestor", old_sha, head_sha],
        cwd=repo_root,
        capture_output=True,
        check=False,
    )
    return proc.returncode == 0


def load_state(path: Path | None) -> dict:
    if path and path.is_file():
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(data, dict) and isinstance(data.get("platforms"), dict):
                return data
        except (OSError, json.JSONDecodeError):
            pass
    return {"schema": 1, "platforms": {}}


def compute_plan(
    repo_root: Path,
    head_sha: str,
    prev_state: dict,
    existing_assets: set[str],
    forced: dict[str, bool],
    force_all: bool,
    diff_provider=None,
) -> dict[str, dict]:
    """Decide independently for each platform whether a rebuild is required."""
    platforms_state = prev_state.get("platforms", {})
    plan: dict[str, dict] = {}

    for plat in PLATFORMS:
        entry = platforms_state.get(plat) if isinstance(platforms_state.get(plat), dict) else {}
        last_commit = str(entry.get("commit", "") or "")
        expected = EXPECTED_ASSETS[plat]
        missing_assets = [name for name in expected if name not in existing_assets]

        if force_all or forced.get(plat, False):
            plan[plat] = {
                "build": True,
                "reason": "manual force rebuild",
                "last_commit": last_commit,
                "changed_files": [],
            }
            continue

        if not last_commit:
            plan[plat] = {
                "build": True,
                "reason": "initial bootstrap (no prior dev build)",
                "last_commit": "",
                "changed_files": [],
            }
            continue

        if missing_assets:
            plan[plat] = {
                "build": True,
                "reason": f"missing release assets ({', '.join(missing_assets)})",
                "last_commit": last_commit,
                "changed_files": [],
            }
            continue

        if last_commit == head_sha:
            plan[plat] = {
                "build": False,
                "reason": f"up-to-date ({head_sha[:8]})",
                "last_commit": last_commit,
                "changed_files": [],
            }
            continue

        if diff_provider is not None:
            changed = diff_provider(last_commit, head_sha)
            if changed is None:
                plan[plat] = {
                    "build": True,
                    "reason": f"history diverged from {last_commit[:8]}",
                    "last_commit": last_commit,
                    "changed_files": [],
                }
                continue
        else:
            if not commit_is_ancestor(repo_root, last_commit, head_sha):
                plan[plat] = {
                    "build": True,
                    "reason": f"commit {last_commit[:8]} is not an ancestor of HEAD",
                    "last_commit": last_commit,
                    "changed_files": [],
                }
                continue
            raw_diff = git_output(repo_root, "diff", "--name-only", f"{last_commit}..{head_sha}")
            changed = [line for line in raw_diff.splitlines() if line.strip()]

        matched = [p for p in changed if plat in platforms_affected_by_path(p)]
        if matched:
            sample = ", ".join(matched[:3]) + (" ..." if len(matched) > 3 else "")
            plan[plat] = {
                "build": True,
                "reason": f"{len(matched)} file(s) changed since {last_commit[:8]} ({sample})",
                "last_commit": last_commit,
                "changed_files": matched,
            }
        else:
            plan[plat] = {
                "build": False,
                "reason": f"no relevant changes since {last_commit[:8]}",
                "last_commit": last_commit,
                "changed_files": [],
            }

    return plan


def stage_built_artifacts(artifacts_root: Path, staged_dir: Path) -> tuple[list[str], dict[str, dict[str, dict]]]:
    """Locate complete platform outputs under `artifacts_root`, copy to `staged_dir` with canonical `*-dev.*` names."""
    staged_dir.mkdir(parents=True, exist_ok=True)
    all_files = [p for p in artifacts_root.rglob("*") if p.is_file()]
    built_platforms: list[str] = []
    platform_assets: dict[str, dict[str, dict]] = {}

    for plat in PLATFORMS:
        rules = ARTIFACT_RENAMES[plat]
        matched_map: dict[str, Path] = {}
        used_sources: set[Path] = set()
        for pattern, canonical_name in rules:
            candidates = sorted(
                p for p in all_files
                if p not in used_sources and p.match(pattern) and "debug" not in p.name.lower()
            )
            if candidates:
                matched_map[canonical_name] = candidates[0]
                used_sources.add(candidates[0])

        expected = EXPECTED_ASSETS[plat]
        if all(name in matched_map for name in expected):
            built_platforms.append(plat)
            assets_info: dict[str, dict] = {}
            for name in expected:
                src = matched_map[name]
                dst = staged_dir / name
                shutil.copy2(src, dst)
                assets_info[name] = {
                    "sha256": sha256_file(dst),
                    "size": dst.stat().st_size,
                    "source_filename": src.name,
                }
            platform_assets[plat] = assets_info

    return built_platforms, platform_assets


def human_size(num_bytes: int) -> str:
    value = float(num_bytes)
    for unit in ("B", "KiB", "MiB", "GiB"):
        if value < 1024.0 or unit == "GiB":
            return f"{value:.2f} {unit}" if unit != "B" else f"{int(value)} B"
        value /= 1024.0
    return f"{num_bytes} B"


def merge_state(
    prev_state: dict,
    built_assets: dict[str, dict[str, dict]],
    commit_sha: str,
    commit_subject: str,
    artifact_version: str,
    updated_at: str,
    android_signing_mode: str,
    macos_signing_mode: str,
) -> dict:
    """Merge newly succeeded platform builds into existing `dev-state.json`."""
    platforms_out: dict[str, dict] = {}
    prev_platforms = prev_state.get("platforms", {})

    signing_labels = {
        "macos": {
            "developer_id": "Developer ID + Notarized",
            "self_signed": "Persistent Self-Signed (TCC-safe)",
            "adhoc": "Ad-hoc",
        }.get(macos_signing_mode, macos_signing_mode),
        "windows": "NSIS + Portable ZIP",
        "linux": "Debian (.deb)",
        "android": {
            "keystore": "Release Keystore (Stable-compatible)",
            "ephemeral": "CI Self-Signed",
        }.get(android_signing_mode, android_signing_mode),
        "ios": "Unsigned IPA (Sideload)",
    }

    for plat in PLATFORMS:
        if plat in built_assets:
            platforms_out[plat] = {
                "commit": commit_sha,
                "short_sha": commit_sha[:8],
                "commit_subject": commit_subject,
                "artifact_version": artifact_version,
                "updated_at": updated_at,
                "signing": signing_labels[plat],
                "assets": built_assets[plat],
            }
        elif isinstance(prev_platforms.get(plat), dict):
            platforms_out[plat] = prev_platforms[plat]

    return {
        "schema": 1,
        "tag": "dev",
        "last_run_commit": commit_sha,
        "last_run_at": updated_at,
        "platforms": platforms_out,
    }


def render_checksums(state: dict) -> str:
    lines: list[str] = []
    platforms = state.get("platforms", {})
    entries: list[tuple[str, str]] = []
    for plat in PLATFORMS:
        pinfo = platforms.get(plat)
        if not isinstance(pinfo, dict):
            continue
        assets = pinfo.get("assets", {})
        if not isinstance(assets, dict):
            continue
        for filename, meta in assets.items():
            digest = meta.get("sha256", "")
            if digest:
                entries.append((filename, digest))
    for filename, digest in sorted(entries, key=lambda item: item[0]):
        lines.append(f"{digest}  {filename}")
    return ("\n".join(lines) + "\n") if lines else ""


def recent_commits_since_stable(repo_root: Path, head_sha: str, limit: int = 20) -> tuple[str, list[str]]:
    try:
        prev_tag = git_output(repo_root, "describe", "--tags", "--abbrev=0", "--match", "v*", head_sha)
    except RuntimeError:
        prev_tag = ""
    rev_range = f"{prev_tag}..{head_sha}" if prev_tag else f"{head_sha}~{limit}..{head_sha}"
    try:
        raw = git_output(repo_root, "log", f"-n{limit}", "--no-merges", "--pretty=format:- `%h` %s", rev_range)
    except RuntimeError:
        raw = git_output(repo_root, "log", "-n10", "--no-merges", "--pretty=format:- `%h` %s", head_sha, check=False)
    lines = [line for line in raw.splitlines() if line.strip()]
    return prev_tag, lines


def render_release_notes(
    state: dict,
    repo: str,
    built_platforms: list[str],
    failed_platforms: list[str],
    prev_stable_tag: str,
    recent_commits: list[str],
) -> str:
    download_base = f"https://github.com/{repo}/releases/download/dev"
    platforms = state.get("platforms", {})
    built_set = set(built_platforms)
    failed_set = set(failed_platforms)

    lines = [
        "# CrossDesk Mobile Dev Builds (Rolling Pre-release)",
        "",
        "> [!NOTE]",
        "> 本发布页为 **开发测试专用滚动渠道**（Pre-release），使用与正式版 **完全一致的签名证书**，支持与正式版之间直接覆盖切换，且 **不会触发正式版客户端的自动更新**。",
        "> 每次 `main` 推送仅增量重编发生代码变更的平台安装包，其余平台自动保留现有产物。",
        "",
        "## 📦 各平台当前测试包状态 / Platform Build Matrix",
        "",
        "| 平台 / Platform | 最新 Commit | 内部版本 / Build Version | 更新时间 (UTC+8) | 签名方式 | 本次状态 | 安装包下载 |",
        "|---|---|---|---|---|---|---|",
    ]

    for plat in PLATFORMS:
        label = PLATFORM_DISPLAY[plat]
        pinfo = platforms.get(plat)
        if not isinstance(pinfo, dict):
            status = "❌ 本次构建失败" if plat in failed_set else "⏳ 尚未构建"
            lines.append(f"| **{label}** | — | — | — | — | {status} | — |")
            continue

        sha = str(pinfo.get("commit", ""))
        short_sha = str(pinfo.get("short_sha", sha[:8]))
        commit_link = f"[`{short_sha}`](https://github.com/{repo}/commit/{sha})" if sha else "—"
        ver = f"`{pinfo.get('artifact_version', '—')}`"
        updated = str(pinfo.get("updated_at", "—"))
        signing = str(pinfo.get("signing", "—"))
        if plat in built_set:
            status = "🆕 本次已更新"
        elif plat in failed_set:
            status = "⚠️ 本次失败（保留旧包）"
        else:
            status = "✅ 无需重编（已是最新）"

        assets = pinfo.get("assets", {})
        dl_links = []
        for fname in EXPECTED_ASSETS[plat]:
            if fname in assets:
                size_str = human_size(int(assets[fname].get("size", 0)))
                dl_links.append(f"[{fname}]({download_base}/{fname}) ({size_str})")
        dl_cell = "<br>".join(dl_links) if dl_links else "—"
        lines.append(f"| **{label}** | {commit_link} | {ver} | {updated} | {signing} | {status} | {dl_cell} |")

    lines.extend([
        "",
        "## 🔄 正式版 ↔ 测试版自由切换说明",
        "",
        "- **Android**：与正式版共享同一签名密钥与 `versionCode`（应用「关于」页显示 `-dev.g<sha>`），支持 **正式版 ↔ Dev 测试版双向免卸载覆盖安装**，保留所有本机配置与历史记录。",
        "- **macOS**：使用与正式版一致的签名身份（保留辅助功能 / 录屏 / 输入监控等 TCC 系统权限），直接安装 `.pkg` 覆盖即可双向切换。",
        "- **Windows / Linux**：安装版 / 便携版 / `.deb` 均可与正式版直接覆盖切换。",
        "- **iOS**：保持相同 Bundle ID (`cn.crossdesk.mobile.ios`)，使用自签工具（AltStore / SideStore / TrollStore / Xcode）签名覆盖安装即可保留数据。",
        "- **校验文件**：所有当前在线产物的最新校验值见 [`SHA256SUMS.txt`]({}/SHA256SUMS.txt)；单平台构建水位线见 [`dev-state.json`]({}/dev-state.json)。".format(download_base, download_base),
    ])

    if recent_commits:
        heading = (
            f"## 📝 自正式版 `{prev_stable_tag}` 以来的提交 / Commits Since `{prev_stable_tag}`"
            if prev_stable_tag
            else "## 📝 最近提交 / Recent Commits"
        )
        lines.extend(["", heading, ""])
        lines.extend(recent_commits)

    return "\n".join(lines) + "\n"


def cmd_plan(args: argparse.Namespace) -> None:
    repo_root = args.repo_root.resolve()
    head_sha = git_output(repo_root, "rev-parse", "HEAD")
    short_sha = head_sha[:8]
    prev_state = load_state(args.prev_state)
    existing_assets: set[str] = set()
    if args.existing_assets_json and args.existing_assets_json.is_file():
        try:
            raw = json.loads(args.existing_assets_json.read_text(encoding="utf-8"))
            if isinstance(raw, list):
                existing_assets = {str(item) for item in raw}
        except (OSError, json.JSONDecodeError):
            pass

    forced = {
        "macos": args.force_macos,
        "windows": args.force_windows,
        "linux": args.force_linux,
        "android": args.force_android,
        "ios": args.force_ios,
    }
    plan = compute_plan(
        repo_root=repo_root,
        head_sha=head_sha,
        prev_state=prev_state,
        existing_assets=existing_assets,
        forced=forced,
        force_all=args.force_all,
    )

    base_version = subprocess.check_output(
        [sys.executable, str(repo_root / "scripts" / "version.py"), "show", "desktop", "--field", "version"],
        text=True,
    ).strip()
    build_date = datetime.datetime.now(ZoneInfo("Asia/Shanghai")).strftime("%Y%m%d")
    artifact_version = f"v{base_version}-dev-{build_date}-g{short_sha}"
    android_dev_suffix = f"dev.g{short_sha}"
    any_build = any(plan[p]["build"] for p in PLATFORMS)

    outputs = {
        "head_sha": head_sha,
        "short_sha": short_sha,
        "base_version": base_version,
        "artifact_version": artifact_version,
        "android_dev_suffix": android_dev_suffix,
        "any_build": "true" if any_build else "false",
    }
    for plat in PLATFORMS:
        outputs[f"build_{plat}"] = "true" if plan[plat]["build"] else "false"

    if args.github_output:
        with args.github_output.open("a", encoding="utf-8") as stream:
            for k, v in outputs.items():
                stream.write(f"{k}={v}\n")

    summary_lines = [
        f"### Incremental Dev Build Plan (`{short_sha}` -> `{artifact_version}`)",
        "",
        "| Platform | Action | Reason |",
        "|---|---|---|",
    ]
    for plat in PLATFORMS:
        action = "🔨 **BUILD**" if plan[plat]["build"] else "⏭️ skip"
        summary_lines.append(f"| {PLATFORM_DISPLAY[plat]} | {action} | {plan[plat]['reason']} |")
    summary_text = "\n".join(summary_lines) + "\n"
    print(summary_text)
    if args.summary_output:
        args.summary_output.parent.mkdir(parents=True, exist_ok=True)
        args.summary_output.write_text(summary_text, encoding="utf-8")


def cmd_finalize(args: argparse.Namespace) -> None:
    repo_root = args.repo_root.resolve()
    head_sha = args.commit or git_output(repo_root, "rev-parse", "HEAD")
    commit_subject = git_output(repo_root, "log", "-1", "--pretty=format:%s", head_sha, check=False)
    updated_at = datetime.datetime.now(ZoneInfo("Asia/Shanghai")).strftime("%Y-%m-%d %H:%M CST")

    prev_state = load_state(args.prev_state)
    built_platforms, built_assets = stage_built_artifacts(args.artifacts_dir, args.staged_dir)

    requested_platforms = [p.strip() for p in args.requested_platforms.split(",") if p.strip() in PLATFORMS]
    failed_platforms = [p for p in requested_platforms if p not in built_platforms]

    new_state = merge_state(
        prev_state=prev_state,
        built_assets=built_assets,
        commit_sha=head_sha,
        commit_subject=commit_subject,
        artifact_version=args.artifact_version,
        updated_at=updated_at,
        android_signing_mode=args.android_signing_mode,
        macos_signing_mode=args.macos_signing_mode,
    )

    state_file = args.staged_dir / "dev-state.json"
    state_file.write_text(json.dumps(new_state, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    checksums_file = args.staged_dir / "SHA256SUMS.txt"
    checksums_file.write_text(render_checksums(new_state), encoding="utf-8")

    prev_stable_tag, recent_commits = recent_commits_since_stable(repo_root, head_sha)
    notes_text = render_release_notes(
        state=new_state,
        repo=args.repo,
        built_platforms=built_platforms,
        failed_platforms=failed_platforms,
        prev_stable_tag=prev_stable_tag,
        recent_commits=recent_commits,
    )
    args.notes_output.parent.mkdir(parents=True, exist_ok=True)
    args.notes_output.write_text(notes_text, encoding="utf-8")

    if args.github_output:
        with args.github_output.open("a", encoding="utf-8") as stream:
            stream.write(f"built_platforms={','.join(built_platforms)}\n")
            stream.write(f"failed_platforms={','.join(failed_platforms)}\n")
            stream.write(f"built_count={len(built_platforms)}\n")
            stream.write(f"failed_count={len(failed_platforms)}\n")

    print(f"Staged {len(built_platforms)} platform(s): {', '.join(built_platforms) or '(none)'}")
    if failed_platforms:
        print(f"Failed/missing requested platform(s): {', '.join(failed_platforms)}")


def run_self_test() -> None:
    # 1. Path classification precision tests
    assert platforms_affected_by_path("apps/android/app/src/main/java/cn/crossdesk/mobile/MainActivity.java") == {"android"}
    assert platforms_affected_by_path("apps/ios/CrossDeskMobile/ContentView.swift") == {"ios"}
    assert platforms_affected_by_path("apps/desktop/src/platform/macos/gui/mac_window.mm") == {"macos"}
    assert platforms_affected_by_path("apps/desktop/src/platform/windows/gui/stream_titlebar.cpp") == {"windows"}
    assert platforms_affected_by_path("apps/desktop/src/platform/linux/x11_session.cpp") == {"linux"}
    assert platforms_affected_by_path("apps/desktop/src/gui/ui/stream_window.slint") == {"macos", "windows", "linux"}
    assert platforms_affected_by_path("libs/host_pty/src/pty_host.cpp") == {"macos", "windows", "linux"}
    assert platforms_affected_by_path("libs/uu_session/src/uu_viewport.cpp") == {"android", "ios"}
    assert platforms_affected_by_path("libs/ssh_terminal/src/vt_engine.cpp") == set(PLATFORMS)
    assert platforms_affected_by_path("libs/wire/src/remote_action.cpp") == set(PLATFORMS)
    assert platforms_affected_by_path("deps/submodules/minirtc/src/api/minirtc.h") == set(PLATFORMS)
    assert platforms_affected_by_path("deps/thirdparty/slint/xmake.lua") == {"macos", "windows", "linux"}
    assert platforms_affected_by_path("README.md") == set()
    assert platforms_affected_by_path("CHANGELOG.md") == set()
    assert platforms_affected_by_path("docs/guide.md") == set()
    assert platforms_affected_by_path("apps/desktop/tests/slint_stream_render_test.cpp") == set()
    assert platforms_affected_by_path(".github/workflows/ci.yml") == set()

    # 2. Watermark incremental plan + partial-failure catch-up test
    all_existing = {name for names in EXPECTED_ASSETS.values() for name in names}
    prev_state = {
        "schema": 1,
        "platforms": {
            "macos": {"commit": "aaaa1111"},
            "windows": {"commit": "aaaa1111"},
            "linux": {"commit": "aaaa1111"},
            "android": {"commit": "bbbb2222"},
            "ios": {"commit": "aaaa1111"},  # lagged behind bbbb2222!
        },
    }
    diff_map = {
        ("aaaa1111", "cccc3333"): ["apps/ios/CrossDeskMobile/ContentView.swift", "README.md"],
        ("bbbb2222", "cccc3333"): ["README.md"],
    }
    plan = compute_plan(
        repo_root=Path("."),
        head_sha="cccc3333",
        prev_state=prev_state,
        existing_assets=all_existing,
        forced={},
        force_all=False,
        diff_provider=lambda old, new: diff_map.get((old, new), []),
    )
    assert plan["ios"]["build"] is True
    assert plan["android"]["build"] is False
    assert plan["macos"]["build"] is False
    assert plan["windows"]["build"] is False
    assert plan["linux"]["build"] is False

    # Missing asset forces rebuild even when commit matches HEAD
    partial_existing = set(all_existing) - {"crossdesk-macos-x64-dev.pkg"}
    plan2 = compute_plan(
        repo_root=Path("."),
        head_sha="aaaa1111",
        prev_state=prev_state,
        existing_assets=partial_existing,
        forced={},
        force_all=False,
        diff_provider=lambda old, new: [],
    )
    assert plan2["macos"]["build"] is True
    assert "missing release assets" in plan2["macos"]["reason"]
    assert plan2["windows"]["build"] is False

    # 3. Staging + state merge + SHA256SUMS + release notes test
    with tempfile.TemporaryDirectory(prefix="crossdesk-dev-rel-test-") as tmp:
        tmp_path = Path(tmp)
        dl_dir = tmp_path / "downloads"
        (dl_dir / "android").mkdir(parents=True)
        (dl_dir / "android" / "crossdesk-mobile-android-arm64-v1.7.14-dev-20270101-g415fad26.apk").write_bytes(b"apk-data")
        (dl_dir / "android" / "crossdesk-mobile-android-arm64-debug-v1.7.14-dev.apk").write_bytes(b"debug-skip")

        staged = tmp_path / "staged"
        built, assets = stage_built_artifacts(dl_dir, staged)
        assert built == ["android"]
        assert (staged / "crossdesk-mobile-android-arm64-dev.apk").is_file()
        assert not (staged / "crossdesk-mobile-android-arm64-debug-v1.7.14-dev.apk").exists()

        existing_state = {
            "schema": 1,
            "platforms": {
                "macos": {
                    "commit": "7bce9fa91111",
                    "short_sha": "7bce9fa9",
                    "artifact_version": "v1.7.14-dev-20270101-g7bce9fa9",
                    "updated_at": "2027-01-01 10:00 CST",
                    "signing": "Persistent Self-Signed (TCC-safe)",
                    "assets": {
                        "crossdesk-macos-arm64-dev.pkg": {"sha256": "11" * 32, "size": 1000},
                        "crossdesk-macos-x64-dev.pkg": {"sha256": "22" * 32, "size": 2000},
                    },
                }
            },
        }
        merged = merge_state(
            prev_state=existing_state,
            built_assets=assets,
            commit_sha="415fad262222",
            commit_subject="fix(android): test commit",
            artifact_version="v1.7.14-dev-20270101-g415fad26",
            updated_at="2027-01-01 20:45 CST",
            android_signing_mode="keystore",
            macos_signing_mode="self_signed",
        )
        assert merged["platforms"]["android"]["short_sha"] == "415fad26"
        assert merged["platforms"]["macos"]["short_sha"] == "7bce9fa9"
        sums = render_checksums(merged)
        assert "crossdesk-mobile-android-arm64-dev.apk" in sums
        assert "crossdesk-macos-arm64-dev.pkg" in sums
        notes = render_release_notes(
            state=merged,
            repo="DDSRem-Dev/crossdesk-mobile",
            built_platforms=["android"],
            failed_platforms=["ios"],
            prev_stable_tag="v1.7.14.1",
            recent_commits=["- `415fad26` fix(android): test commit"],
        )
        assert "🆕 本次已更新" in notes
        assert "✅ 无需重编" in notes
        assert "crossdesk-mobile-android-arm64-dev.apk" in notes
    print("dev_release_manager.py self-test: PASS")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    sub = parser.add_subparsers(dest="command")

    p_plan = sub.add_parser("plan", help="Compute incremental per-platform build plan")
    p_plan.add_argument("--repo-root", type=Path, default=Path("."))
    p_plan.add_argument("--prev-state", type=Path, default=None)
    p_plan.add_argument("--existing-assets-json", type=Path, default=None)
    p_plan.add_argument("--force-all", action="store_true")
    p_plan.add_argument("--force-macos", action="store_true")
    p_plan.add_argument("--force-windows", action="store_true")
    p_plan.add_argument("--force-linux", action="store_true")
    p_plan.add_argument("--force-android", action="store_true")
    p_plan.add_argument("--force-ios", action="store_true")
    p_plan.add_argument("--github-output", type=Path, default=None)
    p_plan.add_argument("--summary-output", type=Path, default=None)

    p_fin = sub.add_parser("finalize", help="Stage built artifacts, merge dev-state.json, generate SHA256SUMS & notes")
    p_fin.add_argument("--repo-root", type=Path, default=Path("."))
    p_fin.add_argument("--prev-state", type=Path, default=None)
    p_fin.add_argument("--artifacts-dir", type=Path, required=True)
    p_fin.add_argument("--staged-dir", type=Path, required=True)
    p_fin.add_argument("--requested-platforms", default="")
    p_fin.add_argument("--commit", default="")
    p_fin.add_argument("--repo", default="DDSRem-Dev/crossdesk-mobile")
    p_fin.add_argument("--artifact-version", required=True)
    p_fin.add_argument("--android-signing-mode", default="ephemeral")
    p_fin.add_argument("--macos-signing-mode", default="adhoc")
    p_fin.add_argument("--notes-output", type=Path, required=True)
    p_fin.add_argument("--github-output", type=Path, default=None)

    args = parser.parse_args()
    if args.self_test:
        run_self_test()
        return
    if args.command == "plan":
        cmd_plan(args)
    elif args.command == "finalize":
        cmd_finalize(args)
    else:
        parser.error("Specify --self-test, plan, or finalize")


if __name__ == "__main__":
    main()
