#!/usr/bin/env python3
"""Verify a CI preview APK and produce a self-contained, provenance-labelled bundle."""
import argparse
import json
import re
import shutil
import subprocess
from pathlib import Path
from project_guard import ROOT, digest, metadata

def validate_badging(text, info):
    p = re.search(r"^package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'", text, re.M)
    expected = (info["preview_package"], str(info["version_code"]), info["version"])
    if not p or p.groups() != expected:
        raise ValueError(f"APK identity/version mismatch: expected {expected}")
    return expected

def signer(text):
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]{64})\s*$", text, re.M)
    if len(certs) != 1:
        raise ValueError("Expected one APK signer certificate")
    return certs[0].lower()

def command(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True, stderr=subprocess.STDOUT)

def bundle(apk, out, build_tools, kind):
    info = metadata(ROOT)
    if not apk.is_file():
        raise ValueError("APK not found")
    badging = command(str(build_tools / "aapt"), "dump", "badging", str(apk))
    validate_badging(badging, info)
    verification = command(str(build_tools / "apksigner"), "verify", "--verbose", "--print-certs", str(apk))
    cert = signer(verification)
    expected_cert = (ROOT / "docs/preview-signing-cert.sha256").read_text().strip()
    legacy_cert = (ROOT / "docs/legacy-preview-v0.22-cert.sha256").read_text().strip()
    if kind == "signed-preview" and cert != expected_cert:
        raise ValueError("Signer does not match the permanent preview certificate; no signed APK generated")
    commit = command("git", "rev-parse", "HEAD").strip()
    label = f"Radio-IoT-Control-Center-v{info['version']}-build{info['version_code']}-{commit[:10]}"
    out.mkdir(parents=True, exist_ok=False)
    target = out / f"{label}-{kind}.apk"
    shutil.copyfile(apk, target)
    source = out / f"{label}-source.zip"
    # Exact current Git tree excluding the separate historical archive; no untracked signing files.
    roots = [r for r in command("git", "ls-tree", "-z", "--name-only", "HEAD").split("\0")
             if r and r != "versions"]
    subprocess.run(["git", "archive", "--format=zip", "--prefix=radio-iot-control-center/",
                    f"--output={source}", "HEAD", "--", *roots], cwd=ROOT, check=True)
    for name in (info["backlog"], "CHANGELOG.md"):
        shutil.copyfile(ROOT / name, out / name)
    (out / "APK-SIGNATURE.txt").write_text(verification)
    (out / "APK-BADGING.txt").write_text(badging)
    (out / "BUILD-INFO.json").write_text(json.dumps({
        **info, "commit": commit, "build_kind": kind,
        "certificate_sha256": cert, "matches_permanent_preview_certificate": cert == expected_cert,
        "matches_archived_v0_22_certificate": cert == legacy_cert,
        "migration_required_from_legacy_v0_22": kind == "signed-preview" and cert != legacy_cert,
        "apk": target.name, "source": source.name,
        "verification_scope": "signature and package/version validated; see originating CI run for JVM, emulator and hardware limitations"
    }, indent=2) + "\n")
    (out / "SHA256SUMS").write_text("".join(
        f"{digest(f)}  {f.name}\n" for f in sorted(out.iterdir()) if f.is_file()
    ))
    print(f"PASS: {target.name} verified; APK and source bundle ready.")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--kind", choices=("ci-preview", "signed-preview"), required=True)
    args = parser.parse_args()
    bundle(args.apk.resolve(), args.out.resolve(), args.build_tools.resolve(), args.kind)

if __name__ == "__main__":
    main()
