#!/usr/bin/env python3
# =============================================================================
# Android version code guard (tools/check_version_code.py)
# Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
# GPL-3.0-or-later - see LICENSE
# =============================================================================
"""Fails when an Android app changes its version without raising its versionCode.

Android refuses to update an installed app unless the new versionCode is strictly
greater ("downloaded apk is not newer than the installed application"). This guard
compares the version of the working tree (and, with --apk, of the APK that was built)
with the version of the latest published GitHub release of the repository:

  * the versionName differs from the release and the versionCode is not strictly
    greater: FAIL;
  * the versionCode is lower than the one of the release: FAIL;
  * the APK carries another versionCode or versionName than the source: FAIL;
  * the same versionName with the same versionCode (a commit after a release, or a
    rebuild of the released version) passes.

The version of the release is read from the same source file at the release tag
through the GitHub API, so no secret is needed (a read token is enough). With no
published release there is nothing to compare with and the guard passes.

Usage:
  python tools/check_version_code.py [--root DIR] [--repo OWNER/NAME] [--apk FILE]
                                     [--aapt2 PATH] [--previous NAME:CODE]

The same file is kept byte for byte in every Android repository of the family.
"""
from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import time
from pathlib import Path

RULE_ID = "VERSIONCODE-NOT-NEWER"
# Where each repository keeps the version of its app, the first that has a versionCode wins.
SOURCES = ("app/version.properties", "app/build.gradle.kts", "wear/build.gradle.kts")

Version = tuple[str, int]


def build_threshold(gradle_text: str) -> int | None:
    """From which version the app of this repository carries the fourth component (versionBuild) in its versionName, as its own build.gradle.kts decides.

    None: the gradle file never adds it. 0: always. N: only when major*10000 + minor*100 + patch >= N (HYDRA: 800, i.e. from 0.8.0).
    Without a gradle text (a test, a file that is not next to the properties) the rule of the family is assumed (800).
    """
    if not gradle_text:
        return 800
    if "versionbuild" not in gradle_text.lower():
        return None
    found = re.search(r"\*\s*10000\s*\+[^\n]*?>=\s*(\d+)", gradle_text)
    return int(found.group(1)) if found else 0


def parse_source(text: str, gradle_text: str = "") -> Version | None:
    """The (versionName, versionCode) of a version.properties or a build.gradle.kts text, the name as the APK of this repository carries it."""
    props = {m.group(1): m.group(2) for m in re.finditer(r"(?m)^(version[A-Za-z]+)=(\d+)\s*$", text)}
    if "versionCode" in props and "versionMajor" in props:
        parts = [props.get(k, "0") for k in ("versionMajor", "versionMinor", "versionPatch")]
        threshold = build_threshold(gradle_text)
        number = int(parts[0]) * 10000 + int(parts[1]) * 100 + int(parts[2])
        if "versionBuild" in props and threshold is not None and number >= threshold:
            parts.append(props["versionBuild"])
        return ".".join(parts), int(props["versionCode"])
    code = re.search(r"versionCode\s*=\s*(\d+)", text)
    name = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    if code and name:
        return name.group(1), int(code.group(1))
    return None


def parse_badging(text: str) -> Version | None:
    """The (versionName, versionCode) of the first line of `aapt2 dump badging`."""
    code = re.search(r"versionCode='(\d+)'", text)
    name = re.search(r"versionName='([^']*)'", text)
    if code and name:
        return name.group(1), int(code.group(1))
    return None


def evaluate(previous: Version | None, current: Version, label: str = "the source") -> list[str]:
    """The problems of `current` against the latest release `previous` (empty list = pass)."""
    if previous is None:
        return []
    prev_name, prev_code = previous
    name, code = current
    problems: list[str] = []
    if code < prev_code:
        problems.append(f"{RULE_ID}: {label} has versionCode {code}, lower than {prev_code} of the latest release {prev_name}")
    elif name != prev_name and code <= prev_code:
        problems.append(
            f"{RULE_ID}: {label} is version {name} with versionCode {code}, but the latest release {prev_name} already has "
            f"versionCode {prev_code}: Android refuses an update that is not strictly newer (raise versionCode above {prev_code})"
        )
    return problems


def gradle_text_of(root: Path, rel: str) -> str:
    """The build.gradle.kts of the module that owns the source file (it decides how the versionName is made)."""
    gradle = root / Path(rel).parent / "build.gradle.kts"
    return gradle.read_text(encoding="utf-8") if gradle.is_file() else ""


def read_source(root: Path) -> tuple[str, Version] | None:
    for rel in SOURCES:
        path = root / rel
        if path.is_file():
            found = parse_source(path.read_text(encoding="utf-8"), gradle_text_of(root, rel))
            if found is not None:
                return rel, found
    return None


def same_name(source: str, built: str) -> bool:
    """The name of the APK is the one of the source, or has the same first three components (a fourth one is only a build counter)."""
    return source == built or source.split(".")[:3] == built.split(".")[:3]


def gh(args: list[str]) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["gh", *args], capture_output=True, text=True, check=False, encoding="utf-8", timeout=120)


def latest_release_version(repo: str, rel: str, gradle_text: str = "") -> tuple[str, Version] | None:
    """(tag, version) of the latest published release, or None when there is none to compare with."""
    out = None
    for attempt in range(3):
        out = gh(["release", "view", "--repo", repo, "--json", "tagName", "--jq", ".tagName"])
        if out.returncode == 0 or "release not found" in out.stderr.lower():
            break
        time.sleep(5 * (attempt + 1))
    assert out is not None
    if out.returncode != 0:
        if "release not found" in out.stderr.lower():
            return None
        raise RuntimeError(f"could not read the latest release of {repo}: {out.stderr.strip()}")
    tag = out.stdout.strip()
    if not tag:
        return None
    for source in dict.fromkeys((rel, *SOURCES)):
        got = gh(["api", "-H", "Accept: application/vnd.github.raw", f"repos/{repo}/contents/{source}?ref={tag}"])
        if got.returncode == 0:
            version = parse_source(got.stdout, gradle_text)
            if version is not None:
                return tag, version
        elif "http 404" not in got.stderr.lower():
            raise RuntimeError(f"could not read {source} of release {tag} of {repo}: {got.stderr.strip()}")
    raise RuntimeError(f"release {tag} of {repo} has no version that can be read, so there is nothing to compare with")


def apk_version(apk: Path, aapt2: str) -> Version:
    out = subprocess.run([aapt2, "dump", "badging", str(apk)], capture_output=True, text=True, check=False, encoding="utf-8", timeout=120)
    version = parse_badging(out.stdout) if out.returncode == 0 else None
    if version is None:
        raise RuntimeError(f"aapt2 could not read the version of {apk}: {out.stderr.strip()}")
    return version


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Fail when the version changes without a strictly higher Android versionCode.")
    ap.add_argument("--root", default=".", help="the repository (default: the current folder)")
    ap.add_argument("--repo", help="OWNER/NAME of the repository on GitHub (default: GITHUB_REPOSITORY)")
    ap.add_argument("--apk", help="also check the version inside this built APK")
    ap.add_argument("--aapt2", default="aapt2", help="the aapt2 of the Android SDK build tools")
    ap.add_argument("--previous", help="NAME:CODE of the latest release, instead of asking GitHub (tests)")
    args = ap.parse_args(argv)

    root = Path(args.root)
    found = read_source(root)
    if found is None:
        print(f"VERSIONCODE=FAIL no versionCode found in {', '.join(SOURCES)} under {root}")
        return 2
    rel, current = found
    try:
        if args.previous:
            prev_name, _, prev_code = args.previous.rpartition(":")
            previous: Version | None = (prev_name, int(prev_code))
            tag = "given"
        else:
            repo = args.repo or os.environ.get("GITHUB_REPOSITORY", "")
            if not repo:
                print("VERSIONCODE=FAIL give --repo OWNER/NAME or set GITHUB_REPOSITORY")
                return 2
            release = latest_release_version(repo, rel, gradle_text_of(root, rel))
            tag, previous = release if release else ("none", None)
        problems = evaluate(previous, current)
        if args.apk:
            built = apk_version(Path(args.apk), args.aapt2)
            if built[1] != current[1] or not same_name(current[0], built[0]):
                problems.append(f"{RULE_ID}: the APK says {built[0]} / versionCode {built[1]} but {rel} says {current[0]} / versionCode {current[1]}")
            problems += evaluate(previous, built, "the APK")
    except (RuntimeError, subprocess.TimeoutExpired) as exc:
        print(f"VERSIONCODE=FAIL {exc}")
        return 2
    seen = f"{current[0]} (versionCode {current[1]}) against release {tag}" + (f" {previous[0]} (versionCode {previous[1]})" if previous else " (nothing to compare)")
    if problems:
        for problem in problems:
            print(f"::error::{problem}")
        print(f"VERSIONCODE=FAIL {seen}")
        return 1
    print(f"VERSIONCODE=PASS {seen}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
