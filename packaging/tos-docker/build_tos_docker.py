#!/usr/bin/env python3
"""Build and validate TerraMaster TOS 7 Docker application packages for kapi-sync."""

import argparse
import hashlib
import io
import json
import re
import sys
import tarfile
from pathlib import Path

APP_ID = "kapi-sync"

EXPECTED_LANGS = [
    "zh-cn", "zh-hk", "en-us", "ko-kr", "ja-jp", "de-de", "fr-fr", "it-it",
    "es-es", "hu-hu", "pl-pl", "tr-tr", "ru-ru", "pt-pt", "cs-cz", "da-dk",
    "nl-nl", "nb-no", "sv-se", "el-gr", "ro-ro", "th-th", "vi-vn", "id-id",
    "ar-sa", "he-il",
]

REQUIRED_CONFIG_KEYS = [
    "id", "icon", "publisher", "path", "exec", "open_path", "help",
    "version", "category", "depend", "relation", "platform",
    "application_type", "compose_project", "user",
]


def read_lf_utf8(path: Path) -> bytes:
    raw = path.read_bytes()
    if raw.startswith(b"\xef\xbb\xbf"):
        raise ValueError(f"{path} must not contain UTF-8 BOM")
    if b"\r\n" in raw:
        raise ValueError(f"{path} must use LF line endings, not CRLF")
    raw.decode("utf-8")
    return raw


def validate_lang(raw: bytes) -> None:
    text = raw.decode("utf-8")
    sections = {}
    current = None
    for line in text.splitlines():
        s = line.strip()
        if not s:
            continue
        m = re.match(r"^\[([a-z]{2}-[a-z]{2})\]$", s)
        if m:
            current = m.group(1)
            sections[current] = {}
            continue
        if current and "=" in s:
            k, v = s.split("=", 1)
            sections[current][k.strip()] = v.strip().strip('"')
    missing = [lang for lang in EXPECTED_LANGS if lang not in sections]
    if missing:
        raise ValueError(f"{APP_ID}.lang missing languages: {missing}")
    for lang in EXPECTED_LANGS:
        for req in ("name", "auth", "descript"):
            if not sections[lang].get(req, "").strip():
                raise ValueError(f"{APP_ID}.lang [{lang}] missing non-empty '{req}'")


def validate_compose(raw: bytes) -> None:
    text = raw.decode("utf-8")
    if ":latest" in text:
        raise ValueError("docker-compose.yml must not use :latest tag")
    if "privileged: true" in text:
        raise ValueError("docker-compose.yml must not use privileged: true")
    if "network_mode: host" in text:
        raise ValueError("docker-compose.yml must not use network_mode: host")
    if "/Volume*/" in text:
        raise ValueError("docker-compose.yml must not use /Volume*/ wildcard")
    for req in ('user: "1000:1000"', "restart: unless-stopped", "healthcheck:", "x-app-meta:"):
        if req not in text:
            raise ValueError(f"docker-compose.yml missing required token: {req}")

    # 严格检查 volumes: 与 ports: 序列内不允许出现 '#' 注释行
    lines = text.splitlines()
    in_seq = None
    for idx, line in enumerate(lines, start=1):
        stripped = line.strip()
        if stripped in ("volumes:", "ports:"):
            in_seq = stripped
            continue
        if in_seq:
            if not stripped:
                in_seq = None
                continue
            if stripped.startswith("#"):
                raise ValueError(
                    f"docker-compose.yml line {idx}: comment '#' forbidden inside {in_seq}"
                )
            if not stripped.startswith("-"):
                in_seq = None


def validate_svg(raw: bytes) -> None:
    if len(raw) > 50 * 1024:
        raise ValueError(f"{APP_ID}.svg exceeds 50 KB limit ({len(raw)} bytes)")
    text = raw.decode("utf-8")
    if "<svg" not in text or "viewBox=" not in text:
        raise ValueError(f"{APP_ID}.svg must be valid SVG with viewBox attribute")


def validate_config(cfg: dict, platform: str) -> None:
    for key in REQUIRED_CONFIG_KEYS:
        if key not in cfg:
            raise ValueError(f"config.ini missing key '{key}'")
    if "type" in cfg:
        raise ValueError("config.ini must not contain 'type' when 'open_path' is used")
    if cfg["id"] != APP_ID:
        raise ValueError(f"config.ini id must be '{APP_ID}'")
    if cfg["application_type"] != "docker":
        raise ValueError("config.ini application_type must be 'docker'")
    if cfg["open_path"] is not True or cfg["exec"] is not True:
        raise ValueError("config.ini open_path and exec must be boolean true")
    if "${ip}" not in cfg["path"]:
        raise ValueError("config.ini path must use ${ip} placeholder")
    if "github.com/" in cfg["help"] and ("/tree/" in cfg["help"] or "/blob/" in cfg["help"]):
        raise ValueError("config.ini help must not point to a GitHub source tree")
    if "DockerEngine" not in cfg["depend"]:
        raise ValueError("config.ini depend must include DockerEngine")
    if "docker" not in cfg["relation"] or "DockerEngine" not in cfg["relation"]:
        raise ValueError("config.ini relation must include docker and DockerEngine")
    if cfg["platform"] != platform:
        raise ValueError(f"config.ini platform mismatch: {cfg['platform']} != {platform}")
    if cfg["user"] != "1000:1000":
        raise ValueError("config.ini user must be 1000:1000")
    if cfg["icon"] != f"/images/icons/{APP_ID}.svg":
        raise ValueError("config.ini icon path mismatch")


def add_tar_bytes(tf: tarfile.TarFile, name: str, data: bytes) -> None:
    info = tarfile.TarInfo(name=name)
    info.size = len(data)
    info.mode = 0o644
    info.uid = 0
    info.gid = 0
    info.uname = "root"
    info.gname = "root"
    info.mtime = 1735516800
    tf.addfile(info, io.BytesIO(data))


def build_package(src_dir: Path, out_path: Path, platform: str) -> str:
    cfg = json.loads(read_lf_utf8(src_dir / "config.ini").decode("utf-8"))
    cfg["platform"] = platform
    validate_config(cfg, platform)

    cfg_bytes = (json.dumps(cfg, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    lang_bytes = read_lf_utf8(src_dir / f"{APP_ID}.lang")
    validate_lang(lang_bytes)
    svg_bytes = read_lf_utf8(src_dir / f"{APP_ID}.svg")
    validate_svg(svg_bytes)
    compose_bytes = read_lf_utf8(src_dir / "docker-compose.yml")
    validate_compose(compose_bytes)

    entries = [
        ("config.ini", cfg_bytes),
        (f"{APP_ID}.lang", lang_bytes),
        (f"{APP_ID}.svg", svg_bytes),
        ("docker-compose.yml", compose_bytes),
    ]

    out_path.parent.mkdir(parents=True, exist_ok=True)
    with tarfile.open(out_path, mode="w:gz", format=tarfile.USTAR_FORMAT) as tf:
        for name, data in entries:
            add_tar_bytes(tf, name, data)

    with tarfile.open(out_path, mode="r:gz") as tf:
        names = tf.getnames()
    expected_names = [n for n, _ in entries]
    if names != expected_names:
        raise ValueError(f"{out_path} archive entries mismatch: {names} != {expected_names}")

    digest = hashlib.sha256(out_path.read_bytes()).hexdigest()
    print(f"[ok] built {out_path} ({out_path.stat().st_size} bytes) sha256={digest}")
    return digest


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--src-dir", default="packaging/tos-docker")
    parser.add_argument("--out-dir", default="dist/tos-docker")
    parser.add_argument("--platforms", nargs="+", default=["x86_64", "aarch64"])
    args = parser.parse_args()

    src_dir = Path(args.src_dir)
    out_dir = Path(args.out_dir)
    checksum_lines = []
    for platform in args.platforms:
        if platform not in ("x86_64", "aarch64"):
            raise ValueError(f"unsupported platform: {platform}")
        out_path = out_dir / f"{APP_ID}_{platform}.tar.gz"
        digest = build_package(src_dir, out_path, platform)
        checksum_lines.append(f"{digest}  {out_path.name}")

    sums_path = out_dir / "SHA256SUMS"
    sums_path.write_text("\n".join(checksum_lines) + "\n", encoding="utf-8", newline="\n")
    print(f"[ok] wrote {sums_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
