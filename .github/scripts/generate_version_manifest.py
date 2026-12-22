#!/usr/bin/env python3
"""Generate version.json (with Ed25519-signed desktop update envelopes) for GitHub Releases."""

import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


ED25519_PKCS8_PREFIX = bytes.fromhex("302e020100300506032b657004220420")
ED25519_SPKI_PREFIX = bytes.fromhex("302a300506032b6570032100")


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sign_ed25519(payload: str, private_key_hex: str) -> str:
    key_hex = private_key_hex.strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", key_hex):
        raise ValueError("Ed25519 private key must be 64 lowercase hex characters")
    priv_der = ED25519_PKCS8_PREFIX + bytes.fromhex(key_hex)
    with tempfile.TemporaryDirectory(prefix="crossdesk-ed25519-") as tmp:
        tmp_path = Path(tmp)
        key_file = tmp_path / "priv.der"
        in_file = tmp_path / "payload.json"
        sig_file = tmp_path / "payload.sig"
        key_file.write_bytes(priv_der)
        os.chmod(key_file, 0o600)
        in_file.write_bytes(payload.encode("utf-8"))
        subprocess.run(
            [
                "openssl",
                "pkeyutl",
                "-sign",
                "-inkey",
                str(key_file),
                "-keyform",
                "DER",
                "-rawin",
                "-in",
                str(in_file),
                "-out",
                str(sig_file),
            ],
            check=True,
            capture_output=True,
        )
        sig = sig_file.read_bytes()
        if len(sig) != 64:
            raise RuntimeError(f"Expected 64-byte Ed25519 signature, got {len(sig)}")
        return sig.hex()


def verify_ed25519(payload: str, signature_hex: str, public_key_hex: str) -> bool:
    pub_hex = public_key_hex.strip().lower()
    sig_hex = signature_hex.strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", pub_hex) or not re.fullmatch(r"[0-9a-f]{128}", sig_hex):
        return False
    pub_der = ED25519_SPKI_PREFIX + bytes.fromhex(pub_hex)
    with tempfile.TemporaryDirectory(prefix="crossdesk-ed25519-verify-") as tmp:
        tmp_path = Path(tmp)
        pub_file = tmp_path / "pub.der"
        in_file = tmp_path / "payload.json"
        sig_file = tmp_path / "payload.sig"
        pub_file.write_bytes(pub_der)
        in_file.write_bytes(payload.encode("utf-8"))
        sig_file.write_bytes(bytes.fromhex(sig_hex))
        result = subprocess.run(
            [
                "openssl",
                "pkeyutl",
                "-verify",
                "-pubin",
                "-inkey",
                str(pub_file),
                "-keyform",
                "DER",
                "-rawin",
                "-in",
                str(in_file),
                "-sigfile",
                str(sig_file),
            ],
            capture_output=True,
        )
        return result.returncode == 0


def parse_release_date(artifact_version: str) -> str:
    m = re.search(r"(\d{4})(\d{2})(\d{2})$", artifact_version)
    if m:
        return f"{m.group(1)}-{m.group(2)}-{m.group(3)}"
    return datetime.date.today().isoformat()


def parse_patch(artifact_version: str, tag: str) -> int:
    body = artifact_version.lstrip("vV")
    m = re.match(r"^[0-9]+\.[0-9]+\.[0-9]+-([0-9]+)-[0-9]{8}$", body)
    if m:
        return int(m.group(1))
    tbody = tag.lstrip("vV")
    tm = re.match(r"^[0-9]+\.[0-9]+\.[0-9]+[-.]([0-9]+)$", tbody)
    if tm:
        return int(tm.group(1))
    return 0


def read_mobile_versions(repo_root: Path) -> dict[str, str | int]:
    """Read synchronized semantic version and mobile build numbers via scripts/version.py."""
    version_script = repo_root / "scripts" / "version.py"
    if not version_script.exists():
        return {}
    raw = subprocess.check_output(
        [sys.executable, str(version_script), "show", "client"], text=True
    ).strip()
    parsed: dict[str, str | int] = {}
    for token in raw.split():
        if "=" not in token:
            continue
        k, v = token.split("=", 1)
        if k in ("android_build", "ios_build") and v.isdigit():
            parsed[k] = int(v)
        else:
            parsed[k] = v
    return parsed


def format_release_notes_for_desktop(raw_markdown: str) -> str:
    """Format CHANGELOG markdown so Slint's release_notes_text renders headings cleanly.

    Desktop's release_notes_text::Parse() strips ATX '#...' heading lines because
    the update dialog already shows the release title. Converting subheadings
    ('### Added', '#### ...') to bold lines ('**Added**') preserves clear section
    headers across both existing and new desktop installs.
    """
    lines: list[str] = []
    for raw_line in raw_markdown.splitlines():
        line = raw_line.rstrip()
        m = re.match(r"^#{2,6}\s+(.*)$", line)
        if m:
            heading = m.group(1).strip()
            if heading:
                if lines and lines[-1] != "":
                    lines.append("")
                lines.append(f"**{heading}**")
            continue
        lines.append(line)
    return "\n".join(lines).strip()


def read_changelog_release_notes(repo_root: Path, tag: str, base_version: str) -> str:
    """Extract release notes for the given tag/version from CHANGELOG.md."""
    changelog_path = repo_root / "CHANGELOG.md"
    if not changelog_path.exists():
        return ""
    text = changelog_path.read_text(encoding="utf-8")
    candidates = []
    exact = tag.lstrip("vV").strip()
    if exact:
        candidates.append(exact)
    if base_version and base_version not in candidates:
        candidates.append(base_version)
    for ver in candidates:
        pattern = re.compile(
            rf"^## \[{re.escape(ver)}\][^\n]*\n(.*?)(?=^## \[|\Z)",
            re.MULTILINE | re.DOTALL,
        )
        match = pattern.search(text)
        if match:
            body = format_release_notes_for_desktop(match.group(1).strip())
            if body:
                return body
    return ""


def build_manifest(
    artifacts_dir: Path,
    tag: str,
    artifact_version: str,
    repo: str,
    private_key_hex: str = "",
    public_key_hex: str = "",
    version_name: str = "",
    android_version_code: int = 0,
    ios_build: int = 0,
    ios_min_os: str = "16.0",
    release_notes: str = "",
) -> dict:
    clean_version = artifact_version.lstrip("vV")
    display_version = tag.lstrip("vV") if tag else clean_version
    release_url = f"https://github.com/{repo}/releases/tag/{tag}"
    download_base = f"https://github.com/{repo}/releases/download/{tag}"

    def make_signed_desktop_entry(platform: str, name: str, url: str, size: int, digest: str) -> dict:
        entry: dict = {
            "version": clean_version,
            "tag": tag,
            "filename": name,
            "url": url,
            "size": size,
            "sha256": digest,
        }
        if private_key_hex:
            payload = json.dumps(
                {
                    "schema": 1,
                    "platform": platform,
                    "version": clean_version,
                    "filename": name,
                    "url": url,
                    "size": size,
                    "sha256": digest,
                },
                separators=(",", ":"),
                sort_keys=True,
            )
            sig = sign_ed25519(payload, private_key_hex)
            if public_key_hex and not verify_ed25519(payload, sig, public_key_hex):
                raise RuntimeError(f"Generated Ed25519 signature failed verification for {platform}")
            entry["update"] = {"payload": payload, "signature": sig}
        return entry

    downloads: dict[str, dict] = {}
    for path in sorted(p for p in artifacts_dir.iterdir() if p.is_file()):
        name = path.name
        lower = name.lower()
        size = path.stat().st_size
        digest = sha256_file(path)
        url = f"{download_base}/{name}"

        if "macos-arm64" in lower and lower.endswith(".pkg"):
            downloads["macos-arm64"] = make_signed_desktop_entry("macos-arm64", name, url, size, digest)
        elif "macos-x64" in lower and lower.endswith(".pkg"):
            downloads["macos-x64"] = make_signed_desktop_entry("macos-x64", name, url, size, digest)
        elif "win-x64-portable" in lower and lower.endswith(".zip"):
            downloads["windows-x64-portable"] = {
                "version": clean_version,
                "tag": tag,
                "filename": name,
                "url": url,
                "size": size,
                "sha256": digest,
            }
        elif "win-x86-portable" in lower and lower.endswith(".zip"):
            downloads["windows-x86-portable"] = {
                "version": clean_version,
                "tag": tag,
                "filename": name,
                "url": url,
                "size": size,
                "sha256": digest,
            }
        elif "win-x64" in lower and lower.endswith(".exe"):
            downloads["windows-x64"] = make_signed_desktop_entry("windows-x64", name, url, size, digest)
        elif "win-x86" in lower and lower.endswith(".exe"):
            downloads["windows-x86"] = make_signed_desktop_entry("windows-x86", name, url, size, digest)
        elif "virtual-desktop-xfce-linux-amd64" in lower and lower.endswith(".deb"):
            downloads["linux-amd64-virtual-desktop-xfce"] = make_signed_desktop_entry(
                "linux-amd64-virtual-desktop-xfce", name, url, size, digest
            )
        elif "virtual-desktop-xfce-linux-arm64" in lower and lower.endswith(".deb"):
            downloads["linux-arm64-virtual-desktop-xfce"] = make_signed_desktop_entry(
                "linux-arm64-virtual-desktop-xfce", name, url, size, digest
            )
        elif "linux-amd64" in lower and lower.endswith(".deb"):
            downloads["linux-amd64"] = make_signed_desktop_entry("linux-amd64", name, url, size, digest)
        elif "linux-arm64" in lower and lower.endswith(".deb"):
            downloads["linux-arm64"] = make_signed_desktop_entry("linux-arm64", name, url, size, digest)
        elif "android" in lower and lower.endswith(".apk") and "debug" not in lower:
            entry = {
                "version": clean_version,
                "display_version": display_version,
                "tag": tag,
                "version_name": version_name or clean_version.split("-", 1)[0],
                "version_code": android_version_code,
                "filename": name,
                "url": url,
                "size": size,
                "sha256": digest,
                "release_url": release_url,
            }
            downloads["android-arm64"] = entry
        elif "ios" in lower and lower.endswith(".ipa"):
            entry = {
                "version": clean_version,
                "display_version": display_version,
                "tag": tag,
                "version_name": version_name or clean_version.split("-", 1)[0],
                "build": ios_build,
                "minimum_os_version": ios_min_os,
                "filename": name,
                "url": url,
                "size": size,
                "sha256": digest,
                "release_url": release_url,
            }
            downloads["ios-arm64"] = entry

    manifest = {
        "schema": 1,
        "latest_version": clean_version,
        "version": clean_version,
        "tag": tag,
        "releaseName": f"CrossDesk Mobile {tag}",
        "releaseDate": parse_release_date(clean_version),
        "patch": parse_patch(clean_version, tag),
        "releaseUrl": release_url,
        "downloads": downloads,
    }
    if release_notes.strip():
        manifest["releaseNotes"] = release_notes.strip()
    return manifest


def run_self_test() -> None:
    with tempfile.TemporaryDirectory(prefix="crossdesk-manifest-test-") as tmp:
        tmp_path = Path(tmp)
        priv_pem = tmp_path / "priv.pem"
        pub_pem = tmp_path / "pub.pem"
        subprocess.run(
            ["openssl", "genpkey", "-algorithm", "ED25519", "-out", str(priv_pem)],
            check=True,
            capture_output=True,
        )
        subprocess.run(
            ["openssl", "pkey", "-in", str(priv_pem), "-pubout", "-out", str(pub_pem)],
            check=True,
            capture_output=True,
        )

        def read_raw(pem: Path, priv: bool) -> str:
            cmd = ["openssl", "pkey", "-in", str(pem), "-text", "-noout"]
            if not priv:
                cmd.insert(2, "-pubin")
            out = subprocess.check_output(cmd, text=True)
            key_hdr = "priv:" if priv else "pub:"
            grab = False
            chunks = []
            for line in out.splitlines():
                if line.strip() == key_hdr:
                    grab = True
                    continue
                if grab:
                    if not line.startswith("    "):
                        break
                    chunks.extend(b for b in line.strip().split(":") if b)
            return "".join(chunks).lower()

        priv_hex = read_raw(priv_pem, True)
        pub_hex = read_raw(pub_pem, False)

        art_dir = tmp_path / "release"
        art_dir.mkdir()
        (art_dir / "crossdesk-macos-arm64-v1.7.13-2-20261218.pkg").write_bytes(b"macos-arm64-pkg")
        (art_dir / "crossdesk-macos-x64-v1.7.13-2-20261218.pkg").write_bytes(b"macos-x64-pkg")
        (art_dir / "crossdesk-win-x64-v1.7.13-2-20261218.exe").write_bytes(b"win-x64-exe")
        (art_dir / "crossdesk-win-x64-portable-v1.7.13-2-20261218.zip").write_bytes(b"win-x64-zip")
        (art_dir / "crossdesk-win-x86-v1.7.13-2-20261218.exe").write_bytes(b"win-x86-exe")
        (art_dir / "crossdesk-win-x86-portable-v1.7.13-2-20261218.zip").write_bytes(b"win-x86-zip")
        (art_dir / "crossdesk-linux-amd64-v1.7.13-2-20261218.deb").write_bytes(b"linux-amd64-deb")
        (art_dir / "crossdesk-linux-arm64-v1.7.13-2-20261218.deb").write_bytes(b"linux-arm64-deb")
        (art_dir / "crossdesk-virtual-desktop-xfce-linux-amd64-v1.7.13-2-20261218.deb").write_bytes(b"linux-xfce-amd64")
        (art_dir / "crossdesk-virtual-desktop-xfce-linux-arm64-v1.7.13-2-20261218.deb").write_bytes(b"linux-xfce-arm64")
        (art_dir / "crossdesk-mobile-android-arm64-v1.7.13-2-20261218.apk").write_bytes(b"android-apk")
        (art_dir / "crossdesk-mobile-ios-arm64-unsigned-v1.7.13-2-20261218.ipa").write_bytes(b"ios-ipa")

        formatted = format_release_notes_for_desktop("### Added\n- Synced upstream improvements\n- Fixed update dialog layout")
        assert formatted.startswith("**Added**\n- Synced upstream improvements")
        manifest = build_manifest(
            artifacts_dir=art_dir,
            tag="v1.7.13.2",
            artifact_version="v1.7.13-2-20261218",
            repo="DDSRem-Dev/crossdesk-mobile",
            private_key_hex=priv_hex,
            public_key_hex=pub_hex,
            version_name="1.7.13",
            android_version_code=16,
            ios_build=17,
            release_notes=formatted,
        )
        assert manifest["latest_version"] == "1.7.13-2-20261218"
        assert manifest["patch"] == 2
        assert manifest["releaseDate"] == "2026-12-18"
        assert "**Added**" in manifest["releaseNotes"]
        assert "Fixed update dialog layout" in manifest["releaseNotes"]
        assert set(manifest["downloads"].keys()) == {
            "macos-arm64",
            "macos-x64",
            "windows-x64",
            "windows-x64-portable",
            "windows-x86",
            "windows-x86-portable",
            "linux-amd64",
            "linux-arm64",
            "linux-amd64-virtual-desktop-xfce",
            "linux-arm64-virtual-desktop-xfce",
            "android-arm64",
            "ios-arm64",
        }
        for signed_plat in (
            "macos-arm64",
            "macos-x64",
            "windows-x64",
            "windows-x86",
            "linux-amd64",
            "linux-arm64",
            "linux-amd64-virtual-desktop-xfce",
            "linux-arm64-virtual-desktop-xfce",
        ):
            upd = manifest["downloads"][signed_plat]["update"]
            assert verify_ed25519(upd["payload"], upd["signature"], pub_hex)
        assert manifest["downloads"]["android-arm64"]["version_code"] == 16
        assert manifest["downloads"]["ios-arm64"]["build"] == 17
    print("generate_version_manifest.py self-test: PASS")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--artifacts-dir", type=Path)
    parser.add_argument("--tag", default="")
    parser.add_argument("--artifact-version", default="")
    parser.add_argument("--repo", default="DDSRem-Dev/crossdesk-mobile")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--ios-min-os", default="16.0")
    args = parser.parse_args()

    if args.self_test:
        run_self_test()
        return

    if not args.artifacts_dir or not args.tag or not args.artifact_version or not args.output:
        parser.error("--artifacts-dir, --tag, --artifact-version, and --output are required")

    repo_root = Path(__file__).resolve().parents[2]
    versions = read_mobile_versions(repo_root)
    base_version = str(versions.get("version", ""))
    release_notes = read_changelog_release_notes(repo_root, args.tag, base_version)
    manifest = build_manifest(
        artifacts_dir=args.artifacts_dir,
        tag=args.tag,
        artifact_version=args.artifact_version,
        repo=args.repo,
        private_key_hex=os.environ.get("CROSSDESK_UPDATE_PRIVATE_KEY", ""),
        public_key_hex=os.environ.get("CROSSDESK_UPDATE_PUBLIC_KEY", ""),
        version_name=base_version,
        android_version_code=int(versions.get("android_build", 0)),
        ios_build=int(versions.get("ios_build", 0)),
        ios_min_os=args.ios_min_os,
        release_notes=release_notes,
    )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Wrote {args.output} ({len(manifest['downloads'])} platforms)")


if __name__ == "__main__":
    main()
