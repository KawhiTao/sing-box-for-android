#!/usr/bin/env python3
"""Decide what the release workflow builds.

1. Find the newest upstream sing-box release (pre-releases included unless
   SFA_CHANNEL=stable).
2. If it is newer than the version on the code branch, find the upstream
   sing-box-for-android commit that bumped to that version, rebase the fork
   patches onto it and push the code branch.
3. Pick the next release tag: v<version> for the first build of a version,
   v<version>-r<N> for later fork rebuilds of the same version.

Writes step outputs to $GITHUB_OUTPUT. Uses only the standard library.
"""

import json
import os
import re
import subprocess
import sys
import urllib.request

CODE_DIR = os.environ.get("CODE_DIR", "code")
CODE_BRANCH = os.environ.get("CODE_BRANCH", "fork")
CHANNEL = os.environ.get("SFA_CHANNEL", "") or "beta"
FORCE = os.environ.get("FORCE", "false") == "true"
UPSTREAM_SFA = "https://github.com/SagerNet/sing-box-for-android.git"
UPSTREAM_CORE = "SagerNet/sing-box"
UPSTREAM_BRANCHES = ("dev", "main")

PRERELEASE_RANK = {"alpha": 1, "beta": 2, "rc": 3}
VERSION_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta|rc)\.?(\d+))?$")


def version_key(version):
    """Sort key matching sing-box's badversion: alpha < beta < rc < stable."""
    match = VERSION_RE.match(version)
    if not match:
        return None
    major, minor, patch, identifier, number = match.groups()
    if identifier is None:
        return (int(major), int(minor), int(patch), 9, 0)
    return (int(major), int(minor), int(patch), PRERELEASE_RANK[identifier], int(number))


def git(*args, check=True):
    result = subprocess.run(["git", "-C", CODE_DIR, *args], capture_output=True, text=True)
    if check and result.returncode != 0:
        sys.stderr.write(result.stdout + result.stderr)
        raise SystemExit(f"git {' '.join(args)} failed")
    return result.stdout.strip()


def read_properties(text):
    props = {}
    for line in text.splitlines():
        if "=" in line:
            key, value = line.split("=", 1)
            props[key.strip()] = value.strip()
    return props


def api(path):
    request = urllib.request.Request(f"https://api.github.com/{path}")
    request.add_header("Accept", "application/vnd.github+json")
    token = os.environ.get("GH_TOKEN")
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def latest_upstream_release():
    best = None
    for release in api(f"repos/{UPSTREAM_CORE}/releases?per_page=30"):
        if release.get("draft"):
            continue
        if CHANNEL == "stable" and release.get("prerelease"):
            continue
        version = release["tag_name"].removeprefix("v")
        key = version_key(version)
        if key is not None and (best is None or key > best[0]):
            best = (key, version)
    return best[1] if best else None


def find_bump_commit(version):
    """Oldest upstream commit whose version.properties has VERSION_NAME=<version>."""
    for branch in UPSTREAM_BRANCHES:
        commits = git("log", "--reverse", "--format=%H", f"upstream/{branch}", "--", "version.properties").split()
        for commit in commits:
            props = read_properties(git("show", f"{commit}:version.properties"))
            if props.get("VERSION_NAME") == version:
                return commit
    return None


def output(**values):
    with open(os.environ["GITHUB_OUTPUT"], "a") as file:
        for key, value in values.items():
            file.write(f"{key}={value}\n")
    for key, value in values.items():
        print(f"{key}={value}")


def main():
    current = read_properties(open(os.path.join(CODE_DIR, "version.properties")).read())["VERSION_NAME"]
    latest = latest_upstream_release()
    print(f"code branch version: {current}, latest upstream ({CHANNEL}): {latest}")

    if latest and version_key(latest) > (version_key(current) or (0, 0, 0, 0, 0)):
        git("remote", "add", "upstream", UPSTREAM_SFA, check=False)
        git("fetch", "--no-tags", "upstream", *UPSTREAM_BRANCHES)
        target = find_bump_commit(latest)
        if target is None:
            print(f"::warning::sing-box {latest} is released, but sing-box-for-android has no commit for it yet. Will retry.")
            output(build="false")
            return
        # The fork never edits version.properties, so the last commit touching it is the upstream base.
        base = git("log", "-1", "--format=%H", "HEAD", "--", "version.properties")
        old_head = git("rev-parse", "HEAD")
        rebase = subprocess.run(["git", "-C", CODE_DIR, "rebase", "--onto", target, base], capture_output=True, text=True)
        if rebase.returncode != 0:
            conflicts = git("diff", "--name-only", "--diff-filter=U", check=False)
            git("rebase", "--abort", check=False)
            print(rebase.stdout + rebase.stderr)
            print(f"::error::Fork patches conflict with upstream {latest} in: {conflicts or 'unknown files'}. "
                  f"Rebase branch '{CODE_BRANCH}' onto {target[:12]} by hand, push it, then run this workflow again.")
            raise SystemExit(1)
        git("push", f"--force-with-lease=refs/heads/{CODE_BRANCH}:{old_head}", "origin", f"HEAD:refs/heads/{CODE_BRANCH}")
        print(f"rebased fork patches from {base[:12]} onto {target[:12]} ({latest})")
        current = latest

    head = git("rev-parse", "HEAD")
    tag_re = re.compile(rf"^v{re.escape(current)}(?:-r(\d+))?$")
    revisions = []
    for tag in git("tag", "--list", f"v{current}*").split():
        match = tag_re.match(tag)
        if match:
            revisions.append(int(match.group(1) or 0))
    released_at_head = [t for t in git("tag", "--points-at", head).split() if tag_re.match(t)]
    if released_at_head and not FORCE:
        print(f"{head[:12]} is already released as {released_at_head[0]}, nothing to do")
        output(build="false")
        return

    revision = max(revisions) + 1 if revisions else 0
    suffix = f"-r{revision}" if revision else ""
    props = read_properties(open(os.path.join(CODE_DIR, "version.properties")).read())
    output(
        build="true",
        version=current,
        version_name=current + suffix,
        version_code=int(props["VERSION_CODE"]) * 100 + revision,
        revision=revision,
        tag=f"v{current}{suffix}",
        commit=head,
        base=git("log", "-1", "--format=%H", "HEAD", "--", "version.properties"),
        core_tag=f"v{current}",
        go_version=props.get("GO_VERSION", "").removeprefix("go") or "stable",
        prerelease="true" if "-" in current else "false",
    )


if __name__ == "__main__":
    main()
