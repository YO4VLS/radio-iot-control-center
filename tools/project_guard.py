#!/usr/bin/env python3
"""Offline repository consistency guard. No external services or dependencies."""
import argparse
import hashlib
import json
import re
import subprocess
import sys
import zipfile
from pathlib import Path, PurePosixPath

ROOT = Path(__file__).resolve().parents[1]
SECRET_SUFFIXES = {".jks", ".keystore", ".p12", ".pfx", ".pk8", ".key"}
SECRET_NAMES = {"local.properties", "id_rsa", "id_ed25519"}

def sensitive(name):
    p = PurePosixPath(name)
    return (
        p.suffix.lower() in SECRET_SUFFIXES
        or p.name.lower() in SECRET_NAMES
        or (p.name.startswith(".env") and p.name != ".env.example")
        or "dev-signing" in p.parts
    )

def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()

def one(text, pattern, label):
    values = re.findall(pattern, text)
    if len(values) != 1:
        raise ValueError(f"{label}: expected exactly one literal in app/build.gradle.kts")
    return values[0]

def metadata(root):
    gradle = (root / "app/build.gradle.kts").read_text()
    version = one(gradle, r'\bversionName\s*=\s*"(\d+\.\d+\.\d+)"', "versionName")
    code = int(one(gradle, r'\bversionCode\s*=\s*(\d+)\b', "versionCode"))
    if code <= 0:
        raise ValueError("versionCode must be positive")
    package = one(gradle, r'\bapplicationId\s*=\s*"([A-Za-z0-9_.]+)"', "applicationId")
    suffix = one(gradle, r'\bapplicationIdSuffix\s*=\s*"(\.[A-Za-z0-9_.]+)"', "applicationIdSuffix")
    parts = version.split(".")
    short = ".".join(parts[:2]) if parts[2] == "0" else version
    archive_version = "v" + short
    return {"version": version, "version_code": code, "archive_version": archive_version,
            "package": package, "preview_package": package + suffix,
            "backlog": f"BACKLOG-{archive_version}.md"}

def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], text=True)

def read_manifest(root):
    data = json.loads((root / "versions/manifest.json").read_text())
    if not isinstance(data, list):
        raise ValueError("versions/manifest.json must be a list")
    result = {}
    for item in data:
        if not isinstance(item, dict):
            raise ValueError("invalid archive manifest record")
        path = item["path"]
        p = PurePosixPath(path)
        if p.is_absolute() or len(p.parts) != 3 or p.parts[0] != "versions" or ".." in p.parts:
            raise ValueError(f"unsafe archive path: {path}")
        if path != p.as_posix() or "\\" in path:
            raise ValueError(f"noncanonical path: {path}")
        if p.parts[1] != item["version"] or not re.fullmatch(r"v\d+\.\d+(?:\.\d+)?", item["version"]):
            raise ValueError(f"version mismatch: {path}")
        if p.suffix not in {".apk", ".zip", ".md"} or sensitive(path):
            raise ValueError(f"unexpected archive file: {path}")
        if path in result or type(item["size"]) is not int or item["size"] < 0:
            raise ValueError(f"duplicate or invalid size: {path}")
        if not re.fullmatch(r"[a-f0-9]{64}", item["sha256"]):
            raise ValueError(f"invalid SHA-256: {path}")
        result[path] = item
    return result

def archive_check(root):
    records = read_manifest(root)
    if not records:
        raise ValueError("empty historical archive")
    actual = {p.relative_to(root).as_posix() for p in (root / "versions").rglob("*")
              if p.is_file() and p.relative_to(root / "versions").parts[0].startswith("v")
              }
    if set(records) != actual:
        raise ValueError(f"archive inventory mismatch: missing={sorted(set(records)-actual)}, unlisted={sorted(actual-set(records))}")
    sums = {}
    for line in (root / "versions/SHA256SUMS").read_text().splitlines():
        if not line:
            continue
        match = re.fullmatch(r"([a-f0-9]{64})  (.+)", line)
        if not match:
            raise ValueError("malformed SHA256SUMS")
        sha, name = match.groups()
        path = "versions/" + name
        if path in sums:
            raise ValueError(f"duplicate checksum: {path}")
        sums[path] = sha
    if sums != {p: m["sha256"] for p, m in records.items()}:
        raise ValueError("SHA256SUMS and manifest.json disagree")
    catalog = (root / "versions/README.md").read_text()
    for path, item in records.items():
        file = root / path
        if file.is_symlink() or file.stat().st_size != item["size"] or digest(file) != item["sha256"]:
            raise ValueError(f"integrity mismatch: {path}")
        if f"({path.removeprefix('versions/')})" not in catalog:
            raise ValueError(f"archive file not linked in versions/README.md: {path}")
        if file.suffix in {".apk", ".zip"}:
            with zipfile.ZipFile(file) as z:
                if z.testzip() is not None:
                    raise ValueError(f"ZIP CRC mismatch: {path}")
                if file.suffix == ".zip":
                    for name in z.namelist():
                        p = PurePosixPath(name)
                        if sensitive(name) or p.is_absolute() or ".." in p.parts or "\\" in name:
                            raise ValueError(f"unsafe ZIP entry in {path}: {name}")
    return records

def change_check(root, base, info, records):
    if not base or base == "0" * 40:
        return
    if not re.fullmatch(r"[a-fA-F0-9]{40,64}", base):
        raise ValueError("base must be a full Git commit SHA")
    git(root, "cat-file", "-e", base + "^{commit}")
    try:
        # Preserve every existing manifest entry and its verified file bytes.
        old = json.loads(git(root, "show", base + ":versions/manifest.json"))
    except subprocess.CalledProcessError:
        raise ValueError("comparison base lacks archive manifest; inspect before proceeding")
    for item in old:
        if records.get(item["path"]) != item:
            raise ValueError(f"historical archive entry modified or deleted: {item['path']}")
    changed = set(git(root, "diff", "--name-only", "--no-renames", base, "HEAD").splitlines())
    # Archive payloads must be append-only even if the manifest was tampered with.
    for item in old:
        if item["path"] in changed:
            raise ValueError(f"historical artifact modified: {item['path']}")
    app_changed = any(
        p.startswith(("app/src/main/", "app/src/preview/", "native/", "propagation/"))
        or p in {"app/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "build-apk-local.sh"}
        for p in changed
    )
    if app_changed:
        for required in ("CHANGELOG.md", info["backlog"]):
            if required not in changed:
                raise ValueError(f"app changed; record actual work in {required}")
    old_gradle = git(root, "show", base + ":app/build.gradle.kts")
    prior = one(old_gradle, r'\bversionName\s*=\s*"(\d+\.\d+\.\d+)"', "prior versionName")
    prior_code = int(one(old_gradle, r'\bversionCode\s*=\s*(\d+)\b', "prior versionCode"))
    if info["version"] != prior:
        if tuple(map(int, info["version"].split("."))) <= tuple(map(int, prior.split("."))) or info["version_code"] <= prior_code:
            raise ValueError("a new release must increase both versionName and versionCode")
        for required in ("README.md", "README.ro.md", "CHANGELOG.md", info["backlog"]):
            if required not in changed:
                raise ValueError(f"release metadata missing update: {required}")
    elif info["version_code"] != prior_code:
        raise ValueError("versionCode changed without a new versionName")

def check(root, base=None):
    info = metadata(root)
    for name in ("AGENTS.md", "CLAUDE.md", "README.md", "README.ro.md", "CHANGELOG.md",
                 "docs/DEVELOPMENT.md", info["backlog"]):
        if not (root / name).is_file() or not (root / name).read_text().strip():
            raise ValueError(f"missing/empty required file: {name}")
    if "@AGENTS.md" not in (root / "CLAUDE.md").read_text():
        raise ValueError("CLAUDE.md must import the shared rules")
    changelog = (root / "CHANGELOG.md").read_text()
    if not re.search(r"^## \[Unreleased\]", changelog, re.M) or not re.search(
            r"^## \[" + re.escape(info["version"]) + r"\]", changelog, re.M):
        raise ValueError("changelog must have Unreleased and current version sections")
    for name in ("README.md", "README.ro.md"):
        if info["version"] not in (root / name).read_text():
            raise ValueError(f"{name} must identify the current version")
    for path in git(root, "ls-files", "-z").split("\0"):
        if path and sensitive(path):
            raise ValueError(f"sensitive filename tracked by Git: {path}")
    certificate = (root / "docs/preview-signing-cert.sha256").read_text().strip()
    legacy_certificate = (root / "docs/legacy-preview-v0.22-cert.sha256").read_text().strip()
    if not re.fullmatch(r"[a-f0-9]{64}", certificate) or not re.fullmatch(r"[a-f0-9]{64}", legacy_certificate):
        raise ValueError("invalid public preview certificate fingerprint")
    if certificate == legacy_certificate:
        raise ValueError("permanent and legacy preview certificates must remain distinct")
    records = archive_check(root)
    change_check(root, base, info, records)
    print(f"PASS: v{info['version']} (build {info['version_code']}), {len(records)} archived files, lists and checksum/inventory checks.")
    return info

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", help="full base commit SHA for history/change checks")
    parser.add_argument("--metadata", action="store_true", help="print build metadata JSON only")
    parser.add_argument("--github-output", type=Path, help="append verified metadata to GITHUB_OUTPUT")
    args = parser.parse_args()
    try:
        info = metadata(ROOT) if args.metadata else check(ROOT, args.base)
        if args.metadata:
            print(json.dumps(info))
        if args.github_output:
            with args.github_output.open("a") as out:
                for k, v in info.items():
                    out.write(f"{k}={v}\n")
    except (OSError, KeyError, ValueError, TypeError, zipfile.BadZipFile, subprocess.CalledProcessError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1
    return 0

if __name__ == "__main__":
    sys.exit(main())
