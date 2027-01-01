#!/usr/bin/env python3
"""Vendored Radio Propagation Lab sources: copy them from a clean checkout, or verify that nothing was edited here."""
import argparse
import hashlib
import io
import json
import re
import shutil
import subprocess
import sys
import tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TARGET = ROOT / "propagation"
URL = "https://github.com/YO4VLS/radio-propagation-lab"
MODULES = ["propagation-api", "propagation-core", "terrain-engine", "propagation-ui", "itm-native", "propagation-runtime"]
PARTS = MODULES + ["maps", "offline", "licenses", "THIRD_PARTY_NOTICES"]
# The same database as the separate files, packed for download; the application does not use it.
SKIP = {"maps/romania-v1.zip"}
RECORDS = {"UPSTREAM.json", "SHA256SUMS", "README.md"}

def digest(data):
    return hashlib.sha256(data).hexdigest()

def verify(target=TARGET):
    upstream = json.loads((target / "UPSTREAM.json").read_text())
    if upstream["url"] != URL or not re.fullmatch(r"[0-9a-f]{40}", upstream["commit"]):
        raise ValueError("invalid upstream record")
    wanted = {}
    for line in (target / "SHA256SUMS").read_text().splitlines():
        sha, name = line.split("  ", 1)
        wanted[name] = sha
    found = {p.relative_to(target).as_posix(): p for p in target.rglob("*") if p.is_file()
             and not {"build", ".cxx"} & set(p.relative_to(target).parts)}
    names = set(found) - RECORDS
    if names != set(wanted):
        raise ValueError(f"file list differs: {sorted(names ^ set(wanted))[:5]}")
    for name, sha in wanted.items():
        if digest(found[name].read_bytes()) != sha:
            raise ValueError(f"edited here instead of upstream: {name}")
    return upstream, len(wanted)

def sync(source):
    def git(*args):
        return subprocess.check_output(["git", "-C", str(source), *args])
    if git("status", "--porcelain").strip():
        raise ValueError("the source checkout has uncommitted changes")
    commit = git("rev-parse", "HEAD").decode().strip()
    version = re.search(r'VERSION = "([^"]+)"', (source / "propagation-runtime/src/main/java/PropagationRuntime.kt").read_text()).group(1)
    if TARGET.exists():
        verify()  # never overwrite an edit that exists only here
        for name in PARTS:
            p = TARGET / name
            shutil.rmtree(p) if p.is_dir() else p.unlink(missing_ok=True)
    TARGET.mkdir(exist_ok=True)
    sums = []
    with tarfile.open(fileobj=io.BytesIO(git("archive", "--format=tar", commit, "--", *PARTS))) as tar:
        for item in tar:
            if item.isdir() or item.name in SKIP:
                continue
            if not item.isfile() or item.name.startswith("/") or ".." in Path(item.name).parts:
                raise ValueError(f"unexpected entry: {item.name}")
            data = tar.extractfile(item).read()
            out = TARGET / item.name
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_bytes(data)
            if item.mode & 0o100:
                out.chmod(0o755)
            sums.append(f"{digest(data)}  {item.name}\n")
    (TARGET / "SHA256SUMS").write_text("".join(sorted(sums, key=lambda s: s[66:])))
    (TARGET / "UPSTREAM.json").write_text(json.dumps({"url": URL, "commit": commit, "version": version}, indent=2) + "\n")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--from", dest="source", type=Path, help="clean checkout of radio-propagation-lab; without it only verifies")
    args = parser.parse_args()
    try:
        if args.source:
            sync(args.source.resolve())
        upstream, count = verify()
    except (OSError, ValueError, KeyError, AttributeError, subprocess.CalledProcessError) as e:
        print(f"FAIL: {e}", file=sys.stderr)
        return 1
    print(f"PASS: Propagation Lab {upstream['version']} at {upstream['commit'][:10]}, {count} files unchanged")
    return 0

if __name__ == "__main__":
    sys.exit(main())
