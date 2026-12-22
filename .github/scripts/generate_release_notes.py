#!/usr/bin/env python3
"""Generate GitHub Release notes and SHA256SUMS.txt for CrossDesk Mobile releases."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys


CONVENTIONAL_RE = re.compile(
    r"^(?P<type>feat|fix|perf|refactor|docs|build|ci|chore|style|test)"
    r"(?:\((?P<scope>[^)]+)\))?(?P<breaking>!)?: (?P<subject>.+)$"
)

SECTION_ORDER = [
    ("feat", "✨ 新增功能 / Features"),
    ("fix", "🐛 问题修复 / Bug Fixes"),
    ("perf", "⚡ 性能优化 / Performance"),
    ("refactor", "♻️ 架构与重构 / Refactoring"),
    ("docs", "📚 文档 / Documentation"),
    ("ci", "🚀 构建与发布 / Build & CI"),
    ("other", "🔧 其他变更 / Other Changes"),
]


def normalize_base_version(tag_or_version: str) -> str:
    text = tag_or_version.strip().lstrip("v")
    match = re.match(r"^([0-9]+\.[0-9]+\.[0-9]+)", text)
    return match.group(1) if match else text


def extract_changelog_section(changelog_text: str, base_version: str) -> str:
    """Return the markdown body of `## [<base_version>]` from CHANGELOG.md, if present."""
    pattern = re.compile(
        rf"^## \[{re.escape(base_version)}\][^\n]*\n(.*?)(?=^## \[|\Z)",
        re.MULTILINE | re.DOTALL,
    )
    match = pattern.search(changelog_text)
    if not match:
        return ""
    return match.group(1).strip()


def find_previous_tag(repo_root: Path, current_tag: str) -> str:
    """Find the most recent ancestor version tag before current_tag (excluding aliases/current)."""
    try:
        tags_raw = subprocess.check_output(
            ["git", "-C", str(repo_root), "tag", "--merged", "HEAD", "--sort=-creatordate"],
            text=True,
            stderr=subprocess.DEVNULL,
        )
    except subprocess.CalledProcessError:
        return ""

    for candidate in tags_raw.splitlines():
        candidate = candidate.strip()
        if not candidate or candidate == current_tag or candidate == "latest":
            continue
        if not candidate.startswith("v"):
            continue
        # Ensure candidate is strictly an ancestor of HEAD (not pointing to the same commit)
        try:
            head_sha = subprocess.check_output(
                ["git", "-C", str(repo_root), "rev-parse", "HEAD"], text=True
            ).strip()
            cand_sha = subprocess.check_output(
                ["git", "-C", str(repo_root), "rev-parse", f"{candidate}^{{commit}}"], text=True
            ).strip()
            if cand_sha != head_sha:
                return candidate
        except subprocess.CalledProcessError:
            continue
    return ""


def collect_commits(repo_root: Path, prev_tag: str) -> list[tuple[str, str]]:
    rev_range = f"{prev_tag}..HEAD" if prev_tag else "HEAD"
    try:
        raw = subprocess.check_output(
            ["git", "-C", str(repo_root), "log", "--no-merges", "--format=%h%x1f%s", rev_range],
            text=True,
            stderr=subprocess.DEVNULL,
        )
    except subprocess.CalledProcessError:
        return []
    commits = []
    for line in raw.splitlines():
        if "\x1f" not in line:
            continue
        short_sha, subject = line.split("\x1f", 1)
        commits.append((short_sha.strip(), subject.strip()))
    return commits


def render_commit_changelog(commits: list[tuple[str, str]], repo: str) -> str:
    if not commits:
        return ""
    grouped: dict[str, list[str]] = {key: [] for key, _ in SECTION_ORDER}
    for sha, subject in commits:
        match = CONVENTIONAL_RE.match(subject)
        ref = f"[`{sha}`](https://github.com/{repo}/commit/{sha})" if repo else f"`{sha}`"
        if match:
            ctype = match.group("type")
            scope = match.group("scope")
            body = match.group("subject")
            prefix = f"**{scope}**: " if scope else ""
            if ctype in ("build", "ci"):
                bucket = "ci"
            elif ctype in grouped:
                bucket = ctype
            else:
                bucket = "other"
            grouped[bucket].append(f"- {prefix}{body} ({ref})")
        else:
            grouped["other"].append(f"- {subject} ({ref})")

    lines = []
    for key, title in SECTION_ORDER:
        entries = grouped[key]
        if not entries:
            continue
        lines.append(f"### {title}")
        lines.extend(entries)
        lines.append("")
    return "\n".join(lines).strip()


def render_upstream_notes(release_notes_json: Path, base_version: str) -> str:
    if not release_notes_json.exists():
        return ""
    try:
        data = json.loads(release_notes_json.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return ""
    zh = data.get("zh-CN") or []
    en = data.get("en-US") or []
    if not zh and not en:
        return ""
    header_probe = " ".join(zh[:1] + en[:1])
    if base_version and base_version not in header_probe:
        return ""

    parts = [f"<details>\n<summary>上游 CrossDesk {base_version} 同步摘要 / Upstream Release Notes</summary>\n"]
    if zh:
        parts.append(f"**{zh[0]}**\n")
        for item in zh[1:]:
            parts.append(f"- {item}")
        parts.append("")
    if en:
        parts.append(f"**{en[0]}**\n")
        for item in en[1:]:
            parts.append(f"- {item}")
        parts.append("")
    parts.append("</details>")
    return "\n".join(parts)


def describe_artifact(
    name: str,
    android_signed: bool,
    macos_signed: bool,
    android_signing_mode: str = "",
    macos_signing_mode: str = "",
) -> str:
    lower = name.lower()
    if lower == "sha256sums.txt":
        return "SHA-256 校验文件 / Checksums"
    if lower == "version.json":
        return "五端内置更新清单（含 Ed25519 签名）/ Update Manifest"
    mac_mode = macos_signing_mode.lower()
    if mac_mode == "developer_id" or (not mac_mode and macos_signed):
        mac_sign_label = "Developer ID 已签名公证"
    elif mac_mode == "self_signed":
        mac_sign_label = "持久化自签名证书，升级保留系统权限"
    else:
        mac_sign_label = "Ad-hoc 签名，详见安装说明"
    if "macos-arm64" in lower and lower.endswith(".pkg"):
        return f"macOS 桌面端 — Apple Silicon（{mac_sign_label}）"
    if "macos-x64" in lower and lower.endswith(".pkg"):
        return f"macOS 桌面端 — Intel x64（{mac_sign_label}）"
    if "win-x64-portable" in lower and lower.endswith(".zip"):
        return "Windows 桌面端 (`x64`) — 绿色便携版（解压即用）"
    if "win-x86-portable" in lower and lower.endswith(".zip"):
        return "Windows 桌面端 (`x86`) — 绿色便携版（解压即用）"
    if "win-x64" in lower and lower.endswith(".exe"):
        return "Windows 桌面端 (`x64`) — NSIS 标准安装包（含系统服务与驱动支持）"
    if "win-x86" in lower and lower.endswith(".exe"):
        return "Windows 桌面端 (`x86`) — NSIS 标准安装包"
    if "virtual-desktop-xfce-linux-amd64" in lower and lower.endswith(".deb"):
        return "Linux 桌面端 (`amd64`) — 虚拟桌面增强版 `.deb`（含 Xfce/Xvfb 无头支持）"
    if "virtual-desktop-xfce-linux-arm64" in lower and lower.endswith(".deb"):
        return "Linux 桌面端 (`arm64`) — 虚拟桌面增强版 `.deb`（含 Xfce/Xvfb 无头支持）"
    if "linux-amd64" in lower and lower.endswith(".deb"):
        return "Linux 桌面端 (`amd64`) — 标准 `.deb` 安装包（推荐用于现有桌面环境）"
    if "linux-arm64" in lower and lower.endswith(".deb"):
        return "Linux 桌面端 (`arm64`) — 标准 `.deb` 安装包（推荐用于现有桌面环境）"
    if "android" in lower and "debug" in lower and lower.endswith(".apk"):
        return "Android (`arm64-v8a`) — Debug 测试包（调试签名）"
    if "android" in lower and "unsigned" in lower and lower.endswith(".apk"):
        return "Android (`arm64-v8a`) — Release 未签名包（需自签名后安装）"
    if "android" in lower and lower.endswith(".apk"):
        mode = android_signing_mode.lower()
        if mode == "keystore" or (not mode and android_signed):
            note = "Release 签名包（项目发布密钥签名，可直接安装并覆盖升级）"
        elif mode == "ephemeral":
            note = "Release 签名包（免费自签名，可直接安装）"
        else:
            note = "Release APK"
        return f"Android (`arm64-v8a`) — {note}"
    if "ios" in lower and lower.endswith(".ipa"):
        return "iOS / iPadOS (`arm64`) — 未签名 IPA（需使用个人/团队开发证书自签名安装）"
    if "ios" in lower and lower.endswith(".zip"):
        return "iOS / iPadOS (`arm64`) — 归档包（含 `.app`、dSYM 符号、源码元数据与第三方许可）"
    return "Release 产物 / Artifact"


def format_size(num_bytes: int) -> str:
    if num_bytes >= 1024 * 1024:
        return f"{num_bytes / (1024 * 1024):.1f} MiB"
    if num_bytes >= 1024:
        return f"{num_bytes / 1024:.1f} KiB"
    return f"{num_bytes} B"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def generate_artifacts_table(
    artifacts_dir: Path | None,
    checksums_output: Path | None,
    android_signed: bool,
    macos_signed: bool,
    android_signing_mode: str = "",
    macos_signing_mode: str = "",
) -> str:
    if not artifacts_dir or not artifacts_dir.is_dir():
        return ""
    files = sorted(
        p for p in artifacts_dir.iterdir()
        if p.is_file() and p.name not in ("SHA256SUMS.txt", "version.json")
    )
    if not files:
        return ""

    checksum_lines = []
    table_lines = [
        "## 📦 产物清单 / Release Artifacts",
        "",
        "| 文件 / File | 说明 / Platform & Signing | 大小 / Size | SHA-256 |",
        "| :--- | :--- | ---: | :--- |",
    ]
    for path in files:
        digest = sha256_file(path)
        checksum_lines.append(f"{digest}  {path.name}")
        desc = describe_artifact(
            path.name, android_signed, macos_signed, android_signing_mode, macos_signing_mode
        )
        table_lines.append(
            f"| `{path.name}` | {desc} | {format_size(path.stat().st_size)} | `{digest[:12]}…` |"
        )

    if checksums_output:
        checksums_output.parent.mkdir(parents=True, exist_ok=True)
        checksums_output.write_text("\n".join(checksum_lines) + "\n", encoding="utf-8")

    return "\n".join(table_lines)


def build_release_notes(
    repo_root: Path,
    tag: str,
    artifact_version: str,
    artifacts_dir: Path | None,
    checksums_output: Path | None,
    repo: str,
    sha: str,
    android_signed: bool,
    macos_signed: bool,
    android_signing_mode: str = "",
    macos_signing_mode: str = "",
) -> str:
    base_version = normalize_base_version(tag or artifact_version)
    sections: list[str] = [f"# CrossDesk Mobile {tag or artifact_version}"]

    changelog_path = repo_root / "CHANGELOG.md"
    curated = ""
    if changelog_path.exists():
        changelog_text = changelog_path.read_text(encoding="utf-8")
        exact_version = (tag or artifact_version).strip().lstrip("v")
        if exact_version:
            curated = extract_changelog_section(changelog_text, exact_version)
        if not curated:
            curated = extract_changelog_section(changelog_text, base_version)

    if curated:
        sections.append("## 📝 更新日志 / Changelog\n\n" + curated)

    prev_tag = find_previous_tag(repo_root, tag)
    commits = collect_commits(repo_root, prev_tag)
    commit_md = render_commit_changelog(commits, repo)
    if commit_md:
        range_label = f"`{prev_tag}..{tag}`" if prev_tag and tag else "Commits"
        if curated:
            sections.append(
                f"<details>\n<summary>完整提交记录 / Commit Log ({range_label})</summary>\n\n"
                f"{commit_md}\n\n</details>"
            )
        else:
            sections.append(f"## 📝 变更记录 / Changes ({range_label})\n\n{commit_md}")

    upstream_md = render_upstream_notes(repo_root / "apps/desktop/resources/release-notes.json", base_version)
    if upstream_md:
        sections.append(upstream_md)

    artifacts_md = generate_artifacts_table(
        artifacts_dir,
        checksums_output,
        android_signed,
        macos_signed,
        android_signing_mode,
        macos_signing_mode,
    )
    if artifacts_md:
        sections.append(artifacts_md)

    # Installation & corresponding source notes
    ref = tag or sha or "main"
    repo_link = f"https://github.com/{repo}" if repo else "https://github.com/kunkundi/crossdesk"
    mode = android_signing_mode.lower()
    if mode == "keystore" or (not mode and android_signed):
        android_note = "Release APK 已使用项目发布密钥完成 16 KB 对齐与签名，可直接安装并跨版本覆盖升级。"
    elif mode == "ephemeral":
        android_note = "Release APK 已通过免费自签名证书完成 16 KB 对齐与签名，可直接安装（配置持久化仓库签名 Secrets 后支持跨版本覆盖升级）。"
    else:
        android_note = "Release APK 可直接下载安装或按需重签。"

    mac_mode = macos_signing_mode.lower()
    if mac_mode == "developer_id" or (not mac_mode and macos_signed):
        mac_note = "安装 `.pkg` 后在「系统设置 → 隐私与安全性」中授予「辅助功能」与「录屏与系统录音」权限，后续升级自动保留授权。"
    elif mac_mode == "self_signed":
        mac_note = (
            "安装 `.pkg` 后在「系统设置 → 隐私与安全性」中授予「辅助功能」与「录屏与系统录音」权限。"
            "（已使用项目持久化自签名证书签名，首次安装需在隐私设置中放行并重新授权一次，之后覆盖升级会自动保留权限。）"
        )
    else:
        mac_note = (
            "安装 `.pkg` 后在「系统设置 → 隐私与安全性」中授予「辅助功能」与「录屏与系统录音」权限。"
            "（未配置 Apple Developer ID 证书时，首次打开请在右键菜单选择「打开」或在隐私设置中放行。）"
        )

    source_lines = [
        "## 🔧 安装与源码说明 / Installation & Source",
        "",
        f"- **macOS**：{mac_note}",
        "- **Windows**：提供 `x64` / `x86` 标准版 `.exe`（支持系统服务、无人值守、应用内 Ed25519 自动更新与 ConPTY 免 SSH 远程终端）与便携版 `.zip`（解压即用）。",
        "- **Linux**：`amd64` / `arm64` 均提供标准 `.deb` 与含 Xfce/Xvfb 的虚拟桌面 `.deb`；安装命令 `sudo apt install ./crossdesk-linux-*.deb`。",
        f"- **Android**：{android_note}",
        "- **iOS / iPadOS**：IPA 为未签名包，请使用个人或团队 Apple 证书重签安装，或参考源码自行通过 Xcode 构建。",
        f"- **对应源码**：[{ref}]({repo_link}/tree/{sha or ref})（克隆请附带 `--recurse-submodules`）。",
        f"- **构建指引**：[macOS]({repo_link}/blob/{sha or ref}/apps/desktop/MACOS_MAINTENANCE.md) · "
        f"[Android]({repo_link}/blob/{sha or ref}/apps/android/README.md) · "
        f"[iOS]({repo_link}/blob/{sha or ref}/apps/ios/README.md)",
    ]
    if repo and prev_tag and tag:
        source_lines.append(f"- **完整对比**：[{prev_tag}...{tag}]({repo_link}/compare/{prev_tag}...{tag})")

    sections.append("\n".join(source_lines))
    return "\n\n".join(part for part in sections if part.strip()) + "\n"


def run_self_test() -> None:
    assert normalize_base_version("v1.7.10-20261212") == "1.7.10"
    assert normalize_base_version("v1.7.10-1") == "1.7.10"
    assert normalize_base_version("1.7.10") == "1.7.10"

    sample_cl = (
        "# Changelog\n\n## [1.7.12.1] - 2026-12-16\n\n### Changed\n- Hotfix\n\n"
        "## [1.7.10] - 2026-12-12\n\n### Added\n- Hello\n\n## [1.7.9] - 2026-12-08\n- Old\n"
    )
    assert extract_changelog_section(sample_cl, "1.7.12.1") == "### Changed\n- Hotfix"
    assert extract_changelog_section(sample_cl, "1.7.10") == "### Added\n- Hello"
    assert extract_changelog_section(sample_cl, "9.9.9") == ""

    rendered = render_commit_changelog(
        [("abc1234", "feat(ui): light mode"), ("def5678", "fix(ios): zoom clamp")],
        "owner/repo",
    )
    assert "✨ 新增功能 / Features" in rendered
    assert "🐛 问题修复 / Bug Fixes" in rendered
    assert "**ui**: light mode" in rendered

    assert "项目发布密钥签名" in describe_artifact("crossdesk-mobile-android-arm64-v1.7.12-20261216.apk", True, False, "keystore")
    assert "免费自签名" in describe_artifact("crossdesk-mobile-android-arm64-v1.7.12-20261216.apk", True, False, "ephemeral")
    assert "未签名" not in describe_artifact("crossdesk-mobile-android-arm64-v1.7.12-20261216.apk", True, False, "ephemeral")
    assert "持久化自签名证书" in describe_artifact("crossdesk-macos-arm64-v1.7.13-1-20261218.pkg", True, False, "keystore", "self_signed")
    assert "Developer ID" in describe_artifact("crossdesk-macos-arm64-v1.7.13-1-20261218.pkg", True, True, "keystore", "developer_id")
    assert "NSIS" in describe_artifact("crossdesk-win-x64-v1.7.13-4-20261222.exe", True, False)
    assert "便携版" in describe_artifact("crossdesk-win-x64-portable-v1.7.13-4-20261222.zip", True, False)
    assert "NSIS" in describe_artifact("crossdesk-win-x86-v1.7.13-4-20261222.exe", True, False)
    assert "便携版" in describe_artifact("crossdesk-win-x86-portable-v1.7.13-4-20261222.zip", True, False)
    assert "Linux 桌面端 (`amd64`)" in describe_artifact("crossdesk-linux-amd64-v1.7.13-4-20261222.deb", True, False)
    assert "虚拟桌面增强版" in describe_artifact("crossdesk-virtual-desktop-xfce-linux-arm64-v1.7.13-4-20261222.deb", True, False)
    print("generate_release_notes.py self-test: PASS")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--tag", default="")
    parser.add_argument("--artifact-version", default="")
    parser.add_argument("--artifacts-dir", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--checksums-output", type=Path)
    parser.add_argument("--repo", default="")
    parser.add_argument("--sha", default="")
    parser.add_argument("--android-signed", default="false")
    parser.add_argument("--android-signing-mode", default="")
    parser.add_argument("--macos-signed", default="false")
    parser.add_argument("--macos-signing-mode", default="")
    args = parser.parse_args()

    if args.self_test:
        run_self_test()
        return

    repo_root = Path(__file__).resolve().parents[2]
    notes = build_release_notes(
        repo_root=repo_root,
        tag=args.tag,
        artifact_version=args.artifact_version,
        artifacts_dir=args.artifacts_dir,
        checksums_output=args.checksums_output,
        repo=args.repo,
        sha=args.sha,
        android_signed=args.android_signed.lower() == "true",
        macos_signed=args.macos_signed.lower() == "true",
        android_signing_mode=args.android_signing_mode,
        macos_signing_mode=args.macos_signing_mode,
    )
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(notes, encoding="utf-8")
    else:
        print(notes, end="")


if __name__ == "__main__":
    main()
