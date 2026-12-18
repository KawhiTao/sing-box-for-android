#!/usr/bin/env python3
"""Decide what the release workflow builds.

The fork patches are the commits on top of upstream in the "fork" branch. They
are built for two channels:

- stable: the newest upstream sing-box release. When upstream moves on, the
  "fork" branch is rebased onto the sing-box-for-android commit that bumped to
  that version, and pushed.
- beta: the newest upstream pre-release, while it is newer than the newest
  release. When the branch "fork-next" exists, it holds the fork patches ported
  by hand to the next sing-box version, for when upstream changes too much for
  the stable patches to apply. Like "fork", it is rebased onto that version's
  commit and pushed. Without it, the stable patches are rebased onto that
  commit and pushed to "fork-beta". That branch is generated on every run:
  never edit it.

When the next version is released, the stable rebase conflicts. Then make
"fork" the "fork-next" branch rebased onto the release, push it, and delete
"fork-next".

Each build gets the next release tag of its version: v<version> for the first
build, v<version>-r<N> for later fork rebuilds. A channel is skipped when its
code is already released.

SFA_CHANNEL=stable turns the beta channel off. CHANNELS (from a manual run)
limits the run to one channel.

Writes to $GITHUB_OUTPUT: builds (a JSON list, one entry per build), any
("true" when there is something to build) and problems (empty when every
channel worked). Uses only the standard library.
"""

import json
import os
import re
import subprocess
import sys
import urllib.request

CODE_DIR = os.environ.get("CODE_DIR", "code")
STABLE_BRANCH = os.environ.get("CODE_BRANCH", "fork")
BETA_BRANCH = os.environ.get("BETA_BRANCH", "fork-beta")
NEXT_BRANCH = os.environ.get("NEXT_BRANCH", "fork-next")
BETA_ENABLED = (os.environ.get("SFA_CHANNEL", "") or "both") != "stable"
CHANNELS = os.environ.get("CHANNELS", "") or "both"
FORCE = os.environ.get("FORCE", "false") == "true"
UPSTREAM_SFA = "https://github.com/SagerNet/sing-box-for-android.git"
UPSTREAM_CORE = "SagerNet/sing-box"
UPSTREAM_BRANCHES = ("dev", "main")

PRERELEASE_RANK = {"alpha": 1, "beta": 2, "rc": 3}
VERSION_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta|rc)\.?(\d+))?$")
NO_VERSION = (0, 0, 0, 0, 0)


def version_key(version):
    """Sort key matching sing-box's badversion: alpha < beta < rc < stable."""
    match = VERSION_RE.match(version or "")
    if not match:
        return None
    major, minor, patch, identifier, number = match.groups()
    if identifier is None:
        return (int(major), int(minor), int(patch), 9, 0)
    return (int(major), int(minor), int(patch), PRERELEASE_RANK[identifier], int(number))


def run(*args):
    return subprocess.run(["git", "-C", CODE_DIR, *args], capture_output=True, text=True)


def git(*args, check=True):
    result = run(*args)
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


def properties(rev):
    return read_properties(git("show", f"{rev}:version.properties"))


def upstream_base(rev):
    """The fork never edits version.properties, so the last commit touching it is the upstream base."""
    return git("log", "-1", "--format=%H", rev, "--", "version.properties")


def fork_subjects(rev):
    return git("log", "--format=%s", f"{upstream_base(rev)}..{rev}")


def api(path):
    request = urllib.request.Request(f"https://api.github.com/{path}")
    request.add_header("Accept", "application/vnd.github+json")
    token = os.environ.get("GH_TOKEN")
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def newest_upstream():
    """The newest upstream sing-box release and the newest pre-release."""
    stable = prerelease = None
    for release in api(f"repos/{UPSTREAM_CORE}/releases?per_page=30"):
        if release.get("draft"):
            continue
        version = release["tag_name"].removeprefix("v")
        key = version_key(version)
        if key is None:
            continue
        if release.get("prerelease"):
            if prerelease is None or key > version_key(prerelease):
                prerelease = version
        elif stable is None or key > version_key(stable):
            stable = version
    return stable, prerelease


upstream_fetched = False


def find_bump_commit(version):
    """Oldest upstream commit whose version.properties has VERSION_NAME=<version>."""
    global upstream_fetched
    if not upstream_fetched:
        git("remote", "add", "upstream", UPSTREAM_SFA, check=False)
        git("fetch", "--no-tags", "upstream", *UPSTREAM_BRANCHES)
        upstream_fetched = True
    for branch in UPSTREAM_BRANCHES:
        commits = git("log", "--reverse", "--format=%H", f"upstream/{branch}", "--", "version.properties").split()
        for commit in commits:
            if properties(commit).get("VERSION_NAME") == version:
                return commit
    return None


def rebase_onto(target, version):
    """Move HEAD's fork patches onto target. Returns a problem, or None when it worked."""
    base = upstream_base("HEAD")
    result = run("rebase", "--onto", target, base)
    if result.returncode == 0:
        return None
    conflicts = git("diff", "--name-only", "--diff-filter=U", check=False).split()
    git("rebase", "--abort", check=False)
    print(result.stdout + result.stderr)
    return f"Fork patches conflict with upstream {version} in: {', '.join(conflicts) or 'unknown files'}"


def plan_build(channel, head):
    """The build for head, or None when it is already released."""
    version = properties(head)["VERSION_NAME"]
    tag_re = re.compile(rf"^v{re.escape(version)}(?:-r(\d+))?$")
    released = [t for t in git("tag", "--points-at", head).split() if tag_re.match(t)]
    if released and not FORCE:
        print(f"{channel}: {head[:12]} is already released as {released[0]}, nothing to do")
        return None
    revisions = [int(m.group(1) or 0) for m in map(tag_re.match, git("tag", "--list", f"v{version}*").split()) if m]
    revision = max(revisions) + 1 if revisions else 0
    suffix = f"-r{revision}" if revision else ""
    props = properties(head)
    build = {
        "channel": channel,
        "version": version,
        "version_name": version + suffix,
        "version_code": int(props["VERSION_CODE"]) * 100 + revision,
        "revision": revision,
        "tag": f"v{version}{suffix}",
        "commit": head,
        "base": upstream_base(head),
        "core_tag": f"v{version}",
        "go_version": props.get("GO_VERSION", "").removeprefix("go") or "stable",
        "prerelease": "true" if "-" in version else "false",
    }
    print(f"{channel}: build {build['tag']} from {head[:12]}")
    return build


def plan_stable(newest):
    """Keep the fork branch on the newest release. Returns (build, problem)."""
    git("checkout", "--quiet", STABLE_BRANCH)
    current = properties("HEAD")["VERSION_NAME"]
    if newest and version_key(newest) > (version_key(current) or NO_VERSION):
        target = find_bump_commit(newest)
        if target is None:
            print(f"::warning::sing-box {newest} is released, but sing-box-for-android has no commit for it yet. Will retry.")
            return None, None
        old_head = git("rev-parse", "HEAD")
        problem = rebase_onto(target, newest)
        if problem:
            return None, f"stable: {problem}. Rebase branch '{STABLE_BRANCH}' onto {target[:12]} by hand, push it, then run this workflow again."
        git("push", f"--force-with-lease=refs/heads/{STABLE_BRANCH}:{old_head}", "origin", f"HEAD:refs/heads/{STABLE_BRANCH}")
        print(f"stable: rebased fork patches onto {target[:12]} ({newest})")
    return plan_build("stable", git("rev-parse", "HEAD")), None


def fetch_branch(branch):
    """Fetch origin's branch into origin/<branch>. Returns whether it exists."""
    return run("fetch", "--quiet", "origin", f"+refs/heads/{branch}:refs/remotes/origin/{branch}").returncode == 0


def plan_next(target, prerelease):
    """Keep the hand-ported next branch on the newest pre-release. Returns (build, problem)."""
    git("checkout", "--quiet", "-B", NEXT_BRANCH, f"origin/{NEXT_BRANCH}")
    current = properties("HEAD")["VERSION_NAME"]
    if version_key(prerelease) > (version_key(current) or NO_VERSION):
        old_head = git("rev-parse", "HEAD")
        problem = rebase_onto(target, prerelease)
        if problem:
            return None, (f"beta: {problem}. Rebase branch '{NEXT_BRANCH}' onto {target[:12]} by hand, push it, "
                          "then run this workflow again. The stable channel is not affected.")
        git("push", f"--force-with-lease=refs/heads/{NEXT_BRANCH}:{old_head}", "origin", f"HEAD:refs/heads/{NEXT_BRANCH}")
        print(f"beta: rebased {NEXT_BRANCH} onto {target[:12]} ({prerelease})")
    return plan_build("beta", git("rev-parse", "HEAD")), None


def push_beta_branch():
    """Push the generated beta branch, or keep the pushed one when it holds the same code and commits."""
    head = git("rev-parse", "HEAD")
    pushed = None
    if run("fetch", "--quiet", "origin", f"+refs/heads/{BETA_BRANCH}:refs/remotes/origin/{BETA_BRANCH}").returncode == 0:
        pushed = git("rev-parse", f"origin/{BETA_BRANCH}")
        if (git("rev-parse", f"{pushed}^{{tree}}") == git("rev-parse", "HEAD^{tree}")
                and upstream_base(pushed) == upstream_base(head)
                and fork_subjects(pushed) == fork_subjects(head)):
            print(f"beta: {BETA_BRANCH} already holds this code at {pushed[:12]}")
            return pushed
    git("push", f"--force-with-lease=refs/heads/{BETA_BRANCH}:{pushed or ''}", "origin", f"HEAD:refs/heads/{BETA_BRANCH}")
    print(f"beta: pushed {BETA_BRANCH} at {head[:12]}")
    return head


def plan_beta(newest, prerelease):
    """Build the fork patches on the newest pre-release. Returns (build, problem)."""
    if prerelease is None or (newest and version_key(prerelease) < version_key(newest)):
        print(f"beta: no pre-release newer than {newest}, the beta track gets the stable build")
        return None, None
    target = find_bump_commit(prerelease)
    if target is None:
        print(f"::warning::sing-box {prerelease} is released, but sing-box-for-android has no commit for it yet. Will retry.")
        return None, None
    if fetch_branch(NEXT_BRANCH):
        return plan_next(target, prerelease)
    git("checkout", "--quiet", "-B", "beta-build", "HEAD")
    problem = rebase_onto(target, prerelease)
    if problem:
        return None, f"beta: {problem}. The stable channel is not affected."
    return plan_build("beta", push_beta_branch()), None


def output(**values):
    with open(os.environ["GITHUB_OUTPUT"], "a") as file:
        for key, value in values.items():
            file.write(f"{key}={value}\n")
    for key, value in values.items():
        print(f"{key}={value}")


def main():
    newest, prerelease = newest_upstream()
    print(f"upstream: newest release {newest}, newest pre-release {prerelease}")
    builds, problems = [], []
    channels = [CHANNELS] if CHANNELS in ("stable", "beta") else ["stable", "beta"]

    if "stable" in channels:
        build, problem = plan_stable(newest)
        builds += [build] if build else []
        problems += [problem] if problem else []
    if "beta" in channels and BETA_ENABLED:
        build, problem = plan_beta(newest, prerelease)
        builds += [build] if build else []
        problems += [problem] if problem else []

    for problem in problems:
        print(f"::error::{problem}")
    output(
        builds=json.dumps(builds, separators=(",", ":")),
        any="true" if builds else "false",
        problems=" | ".join(problems),
    )


if __name__ == "__main__":
    main()
